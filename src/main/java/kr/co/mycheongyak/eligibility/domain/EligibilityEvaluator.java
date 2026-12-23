package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import tools.jackson.databind.node.JsonNodeFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

import java.time.LocalDate;
import java.util.List;

/** 공고일과 검증된 규칙을 기준으로 조건별 결과를 계산합니다. */
@Component
public class EligibilityEvaluator {
    private final RuleSetCatalog catalog;

    public EligibilityEvaluator(RuleSetCatalog catalog) {
        this.catalog = catalog;
    }

    public Evaluation evaluate(EligibilitySource source, GuestAnswers answers, RuleSetCatalog.Selection rules) {
        return evaluate(source, answers.json(), rules, false);
    }

    /** 회원 답변에서 기존 평가기가 읽는 항목만 추출한다. 미입력 필드는 키를 만들지 않는다. */
    public Evaluation evaluateMember(EligibilitySource source, ApplicantRole.Personal answers,
                                     RuleSetCatalog.Selection rules) {
        var input = JsonNodeFactory.instance.objectNode();
        if (answers.birthDate() != null) {
            input.put("birthDate", answers.birthDate().toString());
        }
        var residence = answers.residence();
        if (residence != null) {
            var area = input.putObject("residence");
            if (residence.currentSidoCode() != null) {
                area.putObject("current").put("sidoCode", residence.currentSidoCode());
            }
            if (residence.overseasStayExceeded() != null) {
                area.put("overseasStayExceeded", residence.overseasStayExceeded().name());
            }
            if (residence.continuousSidoCode() != null && residence.continuousSidoSince() != null) {
                area.putArray("continuousSince").addObject().put("level", "SIDO")
                        .put("regionCode", residence.continuousSidoCode())
                        .put("since", residence.continuousSidoSince().toString());
            }
        }
        var account = answers.subscription();
        if (account != null && Boolean.TRUE.equals(account.accountHasAccount())) {
            var node = input.putObject("subscriptionAccount");
            if (account.accountType() != null) {
                node.put("type", account.accountType().name());
            }
            if (account.accountQualifyingJoinedOn() != null) {
                node.put("qualifyingJoinedOn", account.accountQualifyingJoinedOn().toString());
            }
            if (account.accountDepositWon() != null) {
                node.put("recognizedAmountWon", account.accountDepositWon().longValue());
            }
        }
        return evaluate(source, input, rules, true);
    }

    private Evaluation evaluate(EligibilitySource source, JsonNode input, RuleSetCatalog.Selection rules,
                                boolean member) {
        var family = member ? FamilySupply.from(source.supplyType()) : null;
        if (family == null && !RuleSetCatalog.supports(source)) {
            return held("UNSUPPORTED_SUPPLY");
        }
        if (!RuleSetCatalog.hasNoticeEvidence(source)) {
            return held("MISSING_NOTICE_EVIDENCE");
        }
        boolean missingModelArea = source.model() != null && source.model().exclusiveAreaM2() == null;
        RuleSetCatalog.LawRules law = RuleSetCatalog.lawRules(source, rules);
        if (family == null && law == null) {
            return held(missingModelArea ? "MISSING_NOTICE_EVIDENCE" : "RULE_NOT_VERIFIED");
        }

        LocalDate date = source.noticeDate();
        String url = source.officialUrl();
        var checks = new java.util.ArrayList<ConditionCheck>();
        if (family == null || catalog.memberNotice(source, rules) != null) {
            JsonNode birthDate = input.path("birthDate");
            Outcome age = unanswered(birthDate);
            if (age == null) {
                age = onOrBefore(birthDate, date.minusYears(family == null ? law.adultAge() : catalog.familyAdultAge())) ? Outcome.MET : Outcome.UNVERIFIED;
            }
            checks.add(check("MINIMUM_ADULT_AGE", "성년", "APPLICATION", age, url));
        }
        var notice = member ? catalog.memberNotice(source, rules) : catalog.noticeRules(source, rules);
        if (notice == null) {
            return family == null ? new Evaluation(checks, reason(missingModelArea, checks), "UNKNOWN")
                    : held("RULE_NOT_VERIFIED");
        }

        JsonNode residence = input.path("residence");
        JsonNode sido = residence.path("current").path("sidoCode");
        Outcome application = residenceAtNotice(residence, sido, date, member);
        Outcome priority = application;
        String priorityGroup = "UNKNOWN";
        if (application == Outcome.MET && "11".equals(sido.asString())) {
            boolean local = onOrBefore(sidoStart(residence, sido), date.minusYears(notice.localYears()));
            priority = Outcome.from(local);
            priorityGroup = local ? "LOCAL" : "METROPOLITAN_OTHER";
        } else if (application == Outcome.MET) {
            priority = Outcome.NOT_MET;
            priorityGroup = "METROPOLITAN_OTHER";
        }

        AccountEvaluation account = evaluateAccount(source.model(), notice, input.path("subscriptionAccount"),
                application, sido, date, family, member);

        checks.add(check("APPLICATION_RESIDENCE", "신청 대상 지역", "APPLICATION", application, url));
        if (family == null) {
            checks.add(check("REGIONAL_RESIDENCE_PRIORITY", "해당지역 우선", "REGIONAL_PRIORITY", priority, url));
        }
        checks.addAll(List.of(
                check("SUBSCRIPTION_ACCOUNT_TYPE", "청약통장 종류", "SUBSCRIPTION_ACCOUNT", account.type(), url),
                check("SUBSCRIPTION_ACCOUNT_PERIOD", "청약통장 가입기간", "SUBSCRIPTION_ACCOUNT", account.period(), url),
                check("SUBSCRIPTION_ACCOUNT_AMOUNT", "청약통장 예치금", "SUBSCRIPTION_ACCOUNT", account.amount(), url)));
        return new Evaluation(checks, reason(missingModelArea, checks), family == null ? priorityGroup : "UNKNOWN");
    }

    private static String reason(boolean missingModelArea, List<ConditionCheck> checks) {
        if (missingModelArea) {
            return "MISSING_NOTICE_EVIDENCE";
        }
        return checks.stream().anyMatch(EligibilityEvaluator::needsInput) ? "MORE_INPUT_REQUIRED" : "PARTIAL_RULES";
    }

    private static Evaluation held(String reason) {
        return new Evaluation(List.of(), reason, "UNKNOWN");
    }

    private static Outcome residenceAtNotice(JsonNode residence, JsonNode sido, LocalDate date, boolean member) {
        Outcome missing = unanswered(residence);
        if (missing != null) {
            return missing;
        }
        missing = unanswered(residence.path("current"));
        if (missing != null) {
            return missing;
        }
        missing = unanswered(sido);
        if (missing != null) {
            return missing;
        }

        JsonNode overseas = residence.path("overseasStayExceeded");
        missing = unanswered(overseas);
        if (missing != null) {
            return missing;
        }
        if (!"NO".equals(overseas.asString())) {
            return Outcome.UNVERIFIED;
        }
        if (!List.of("11", "41").contains(sido.asString()) && !(member && "28".equals(sido.asString()))) {
            return Outcome.OUTSIDE_SCOPE;
        }
        missing = unanswered(residence.path("continuousSince"));
        if (missing != null) {
            return missing;
        }
        JsonNode start = sidoStart(residence, sido);
        missing = unanswered(start);
        if (missing != null) {
            return missing;
        }
        return onOrBefore(start, date) ? Outcome.MET : Outcome.OUTSIDE_SCOPE;
    }

    private static JsonNode sidoStart(JsonNode residence, JsonNode sido) {
        JsonNode periods = residence.path("continuousSince");
        for (JsonNode period : periods) {
            if ("SIDO".equals(period.path("level").asString())
                    && sido.asString().equals(period.path("regionCode").asString())) {
                return period.path("since");
            }
        }
        return MissingNode.getInstance();
    }

    private static AccountEvaluation evaluateAccount(EligibilitySource.Model model, RuleSetCatalog.NoticeRules notice,
                                                     JsonNode account, Outcome residence, JsonNode sido, LocalDate date,
                                                     FamilySupply family, boolean member) {
        if (model == null) {
            return new AccountEvaluation(Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED);
        }

        JsonNode type = account.path("type");
        Outcome accountType = accountInput(account, type);
        if (accountType == null) {
            accountType = notice.accountPeriod().appliesTo(type.asString()) ? Outcome.MET : Outcome.UNVERIFIED;
        }
        JsonNode joined = account.path("qualifyingJoinedOn");
        Outcome period = accountInput(account, joined);
        if (period == null) {
            var latest = family == FamilySupply.MULTI_CHILD || family == FamilySupply.NEWLYWED
                    ? date.minusMonths(6) : notice.accountPeriod().latestJoinDate(date);
            period = accountType == Outcome.MET ? Outcome.from(onOrBefore(joined, latest)) : accountType;
        }
        return new AccountEvaluation(accountType, period,
                deposit(model, notice.deposit(), account, residence, sido, accountType, member));
    }

    private static Outcome deposit(EligibilitySource.Model model, RuleSetCatalog.DepositRule rule,
                                   JsonNode account, Outcome residence, JsonNode sido, Outcome accountType, boolean member) {
        if (model.exclusiveAreaM2() == null) {
            return Outcome.SOURCE_MISSING;
        }
        JsonNode amount = account.path("recognizedAmountWon");
        Outcome missing = accountInput(account, amount);
        if (missing != null) {
            return missing;
        }
        if (accountType != Outcome.MET) {
            return accountType;
        }
        if (residence != Outcome.MET) {
            return residence;
        }
        // 문래 공고 별표 2. 회원은 신청 명의자의 공고일 거주지별 예치금을 적용한다.
        if (member && model.exclusiveAreaM2().compareTo(rule.maxAreaInclusive()) <= 0) {
            if ("41".equals(sido.asString())) {
                return Outcome.from(amount.longValue() >= 2_000_000L);
            }
            if ("28".equals(sido.asString())) {
                return Outcome.from(amount.longValue() >= 2_500_000L);
            }
        }
        if (!rule.appliesTo(sido.asString(), model.exclusiveAreaM2())) {
            return Outcome.UNVERIFIED;
        }
        return Outcome.from(rule.isSatisfiedBy(amount.longValue()));
    }

    private record AccountEvaluation(Outcome type, Outcome period, Outcome amount) { }

    private static Outcome accountInput(JsonNode account, JsonNode field) {
        Outcome missing = unanswered(account);
        return missing == null ? unanswered(field) : missing;
    }

    private static Outcome unanswered(JsonNode field) {
        if (field.isMissingNode()) {
            return Outcome.NOT_ANSWERED;
        }
        return field.isNull() ? Outcome.USER_UNSURE : null;
    }

    private static boolean onOrBefore(JsonNode input, LocalDate boundary) {
        return !LocalDate.parse(input.asString()).isAfter(boundary);
    }

    private static boolean needsInput(ConditionCheck check) {
        return "NOT_ANSWERED".equals(check.status()) || "USER_UNSURE".equals(check.unknownCause());
    }

    private static ConditionCheck check(String code, String label, String scope, Outcome outcome, String evidenceUrl) {
        return new ConditionCheck(code, label, scope, outcome.status, outcome.reason, evidenceUrl, outcome.cause);
    }

    private enum Outcome {
        MET("MET", "검증된 조건을 충족합니다.", null),
        NOT_MET("NOT_MET", "검증된 조건을 충족하지 않습니다.", null),
        NOT_ANSWERED("NOT_ANSWERED", "판정에 필요한 답변이 없습니다.", null),
        USER_UNSURE("UNKNOWN", "답변에서 확인할 수 없습니다.", "USER_UNSURE"),
        SOURCE_MISSING("UNKNOWN", "공고 근거가 부족합니다.", "SOURCE_MISSING"),
        UNVERIFIED("UNKNOWN", "적용할 기준이나 예외가 검증되지 않았습니다.", "RULE_NOT_VERIFIED"),
        OUTSIDE_SCOPE("UNKNOWN", "지원하는 입력 범위에서 확인할 수 없습니다.", "OUT_OF_INPUT_SCOPE");

        private final String status;
        private final String reason;
        private final String cause;

        Outcome(String status, String reason, String cause) {
            this.status = status;
            this.reason = reason;
            this.cause = cause;
        }

        static Outcome from(boolean met) {
            return met ? MET : NOT_MET;
        }
    }

    /** 평가 결과. 검증된 지역 우선 그룹이 없으면 UNKNOWN입니다. */
    public record Evaluation(List<ConditionCheck> checks, String reason, String priorityGroup) {
        public Evaluation {
            checks = List.copyOf(checks);
        }
    }
}
