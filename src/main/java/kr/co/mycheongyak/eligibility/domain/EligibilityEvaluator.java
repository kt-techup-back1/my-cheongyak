package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ResidenceCodes;
import tools.jackson.databind.node.JsonNodeFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** 공고일과 검증된 규칙을 기준으로 조건별 결과를 계산합니다. */
@Component
public class EligibilityEvaluator {
    private static final RuleSetCatalog.ResidenceRules CAPITAL_AREA =
            new RuleSetCatalog.ResidenceRules(null, Set.of("11", "28", "41"));
    private final RuleSetCatalog catalog;

    public EligibilityEvaluator(RuleSetCatalog catalog) {
        this.catalog = catalog;
    }

    /** 회원·비회원 공통 답변에서 평가기가 읽는 항목만 추출한다. 미입력 필드는 키를 만들지 않는다. */
    public Evaluation evaluate(EligibilitySource source, ApplicantRole.Personal answers,
                               RuleSetCatalog.Selection rules) {
        var input = JsonNodeFactory.instance.objectNode();
        if (answers.birthDate() != null) {
            input.put("birthDate", answers.birthDate().toString());
        }
        var residence = answers.residence();
        if (residence != null) {
            var area = input.putObject("residence");
            if (residence.currentSidoCode() != null) {
                var current = area.putObject("current").put("sidoCode", residence.currentSidoCode());
                if (residence.currentSigunguCode() != null) {
                    current.put("sigunguCode", residence.currentSigunguCode());
                }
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
        return evaluateInput(source, input, rules);
    }

    private Evaluation evaluateInput(EligibilitySource source, JsonNode input, RuleSetCatalog.Selection rules) {
        var family = FamilySupply.from(source.supplyType());
        if (family == null && !RuleSetCatalog.supports(source)) {
            return held("UNSUPPORTED_SUPPLY");
        }
        if (!RuleSetCatalog.hasNoticeEvidence(source)) {
            return held("MISSING_NOTICE_EVIDENCE");
        }
        boolean missingModelArea = source.model() != null && source.model().exclusiveAreaM2() == null;
        RuleSetCatalog.LawRules law = catalog.lawRules(source, rules);
        if (law == null) {
            return held(family == null && missingModelArea ? "MISSING_NOTICE_EVIDENCE" : "RULE_NOT_VERIFIED");
        }

        LocalDate date = source.noticeDate();
        String url = source.officialUrl();
        var checks = new java.util.ArrayList<ConditionCheck>();
        JsonNode birthDate = input.path("birthDate");
        Outcome age = unanswered(birthDate);
        if (age == null) {
            age = onOrBefore(birthDate, date.minusYears(law.adultAge())) ? Outcome.MET : Outcome.UNVERIFIED;
        }
        checks.add(check("MINIMUM_ADULT_AGE", "성년", "APPLICATION", age, url));
        var notice = catalog.verifiedNotice(source, rules);
        var regulation = rules.commonGeneralRegulation();
        if (notice == null && (family != null || regulation == null || regulation == RegulationStatus.UNKNOWN
                || !rules.equals(catalog.select(source)))) {
            return family == null ? new Evaluation(checks, reason(missingModelArea, checks), "UNKNOWN")
                    : held("RULE_NOT_VERIFIED");
        }

        JsonNode residence = input.path("residence");
        JsonNode sido = residence.path("current").path("sidoCode");
        Outcome application = residenceAtNotice(residence, sido, date, notice == null ? CAPITAL_AREA : notice.residence());
        Outcome priority = application;
        String priorityGroup = "UNKNOWN";
        if (application == Outcome.MET && notice == null) {
            priority = commonPriority(source, sido.asString(), residence.path("current").path("sigunguCode"));
            if (priority == Outcome.NOT_MET) {
                priorityGroup = "METROPOLITAN_OTHER";
            }
        } else if (application == Outcome.MET && notice.isLocalSido(sido.asString())) {
            boolean local = onOrBefore(sidoStart(residence, sido), date.minusYears(notice.localYears()));
            priority = Outcome.from(local);
            priorityGroup = local ? "LOCAL" : "METROPOLITAN_OTHER";
        } else if (application == Outcome.MET) {
            priority = Outcome.NOT_MET;
            priorityGroup = "METROPOLITAN_OTHER";
        }

        AccountEvaluation account = evaluateAccount(source.model(), notice, input.path("subscriptionAccount"),
                application, sido, date, family, regulation);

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

    private static Outcome commonPriority(EligibilitySource source, String sido, JsonNode district) {
        if ("SEOUL".equals(source.region())) {
            return "11".equals(sido) ? Outcome.LOCAL_PERIOD_UNKNOWN : Outcome.NOT_MET;
        }
        if (!"41".equals(sido)) {
            return Outcome.NOT_MET;
        }
        var areas = source.housingAreaCodes();
        if (areas == null || areas.isEmpty()) {
            return Outcome.SOURCE_MISSING;
        }
        if (district.isMissingNode()) {
            return Outcome.NOT_ANSWERED;
        }
        String city = ResidenceCodes.housingArea(district.asString());
        if (city == null || !city.startsWith("41") || city.length() != 5) {
            return Outcome.UNVERIFIED;
        }
        for (String area : areas) {
            if (area.length() != 5 || !area.startsWith("41") || ResidenceCodes.housingArea(area) == null) {
                return Outcome.SOURCE_MISSING;
            }
            if (city.equals(ResidenceCodes.housingArea(area))) {
                return Outcome.LOCAL_PERIOD_UNKNOWN;
            }
        }
        return Outcome.NOT_MET;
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

    private static Outcome residenceAtNotice(JsonNode residence, JsonNode sido, LocalDate date,
                                             RuleSetCatalog.ResidenceRules regions) {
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
        if (!regions.supports(sido.asString())) {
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
                                                     FamilySupply family, RegulationStatus regulation) {
        if (model == null) {
            return new AccountEvaluation(Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED);
        }

        var periodRule = notice == null ? RuleSetCatalog.GENERAL_ACCOUNT : notice.accountPeriod();
        JsonNode type = account.path("type");
        Outcome accountType = accountInput(account, type);
        if (accountType == null) {
            accountType = periodRule.appliesTo(type.asString()) ? Outcome.MET : Outcome.UNVERIFIED;
        }
        JsonNode joined = account.path("qualifyingJoinedOn");
        Outcome period = accountInput(account, joined);
        if (period == null) {
            var latest = family == FamilySupply.MULTI_CHILD || family == FamilySupply.NEWLYWED
                    ? date.minusMonths(6) : periodRule.latestJoinDate(date);
            period = accountType == Outcome.MET ? Outcome.from(onOrBefore(joined, latest)) : accountType;
            if (notice == null && regulation == RegulationStatus.NOT_REGULATED
                    && period == Outcome.NOT_MET && onOrBefore(joined, date.minusMonths(12))) {
                period = Outcome.EXTENSION_UNKNOWN;
            }
        }
        return new AccountEvaluation(accountType, period,
                deposit(model, notice, account, residence, sido, accountType));
    }

    private static Outcome deposit(EligibilitySource.Model model, RuleSetCatalog.NoticeRules notice,
                                   JsonNode account, Outcome residence, JsonNode sido, Outcome accountType) {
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
        Long minimum = notice == null ? RuleSetCatalog.commonDepositMinimum(sido.asString(), model.exclusiveAreaM2())
                : notice.deposit().minimumFor(sido.asString(), model.exclusiveAreaM2());
        return minimum == null ? Outcome.UNVERIFIED : Outcome.from(amount.longValue() >= minimum);
    }

    private record AccountEvaluation(Outcome type, Outcome period, Outcome amount) { }

    private static Outcome accountInput(JsonNode account, JsonNode field) {
        Outcome missing = unanswered(account);
        return missing == null ? unanswered(field) : missing;
    }

    private static Outcome unanswered(JsonNode field) {
        return field.isMissingNode() ? Outcome.NOT_ANSWERED : null;
    }

    private static boolean onOrBefore(JsonNode input, LocalDate boundary) {
        return !LocalDate.parse(input.asString()).isAfter(boundary);
    }

    private static boolean needsInput(ConditionCheck check) {
        return "NOT_ANSWERED".equals(check.status());
    }

    private static ConditionCheck check(String code, String label, String scope, Outcome outcome, String evidenceUrl) {
        return new ConditionCheck(code, label, scope, outcome.status, outcome.reason, evidenceUrl, outcome.cause);
    }

    private enum Outcome {
        MET("MET", "검증된 조건을 충족합니다.", null),
        LOCAL_PERIOD_UNKNOWN("UNKNOWN", "공고 원문에서 해당지역 우선 거주기간을 확인해야 합니다.", "RULE_NOT_VERIFIED"),
        EXTENSION_UNKNOWN("UNKNOWN", "공고 원문에서 1순위 가입기간 연장 여부를 확인해야 합니다.", "RULE_NOT_VERIFIED"),
        NOT_MET("NOT_MET", "검증된 조건을 충족하지 않습니다.", null),
        NOT_ANSWERED("NOT_ANSWERED", "판정에 필요한 답변이 없습니다.", null),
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
