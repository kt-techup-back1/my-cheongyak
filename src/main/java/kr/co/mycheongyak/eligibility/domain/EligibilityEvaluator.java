package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

import java.time.LocalDate;
import java.util.List;

/** 공고일과 검증된 규칙을 기준으로 조건별 결과를 계산합니다. */
@Component
public class EligibilityEvaluator {
    public Evaluation evaluate(EligibilitySource source, GuestAnswers answers, RuleSetCatalog.Selection rules) {
        if (!RuleSetCatalog.supports(source)) {
            return held("UNSUPPORTED_SUPPLY");
        }
        if (!RuleSetCatalog.hasNoticeEvidence(source)) {
            return held("MISSING_NOTICE_EVIDENCE");
        }
        boolean missingModelArea = source.model() != null && source.model().exclusiveAreaM2() == null;
        RuleSetCatalog.LawRules law = RuleSetCatalog.lawRules(source, rules);
        if (law == null) {
            return held(missingModelArea ? "MISSING_NOTICE_EVIDENCE" : "RULE_NOT_VERIFIED");
        }

        LocalDate date = source.noticeDate();
        JsonNode input = answers.json();
        JsonNode birthDate = input.path("birthDate");
        Outcome age = unanswered(birthDate);
        if (age == null) {
            age = onOrBefore(birthDate, date.minusYears(law.adultAge()))
                    ? Outcome.MET : Outcome.UNVERIFIED;
        }
        String url = source.officialUrl();
        ConditionCheck adult = check("MINIMUM_ADULT_AGE", "성년", "APPLICATION", age, url);
        JsonNode residence = input.path("residence");
        JsonNode sido = residence.path("current").path("sidoCode");
        Outcome application = residenceAtNotice(residence, sido, date);

        RuleSetCatalog.NoticeRules notice = RuleSetCatalog.noticeRules(source, rules);
        if (notice == null) {
            CommonAccountEvaluation commonAccount = evaluateCommonAccount(
                    source.model(), law, input.path("subscriptionAccount"), application, sido);
            List<ConditionCheck> commonChecks = List.of(
                    adult,
                    check("APPLICATION_RESIDENCE", "신청 대상 지역", "APPLICATION", application, url),
                    check("SUBSCRIPTION_ACCOUNT_TYPE", "청약통장 종류", "SUBSCRIPTION_ACCOUNT",
                            commonAccount.type(), url),
                    check("SUBSCRIPTION_ACCOUNT_AMOUNT", "청약통장 예치금", "SUBSCRIPTION_ACCOUNT",
                            commonAccount.amount(), url));
            return new Evaluation(commonChecks, reason(missingModelArea, commonChecks), "UNKNOWN");
        }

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
                application, sido, date);

        List<ConditionCheck> checks = List.of(
                adult,
                check("APPLICATION_RESIDENCE", "신청 대상 지역", "APPLICATION", application, url),
                check("REGIONAL_RESIDENCE_PRIORITY", "해당지역 우선", "REGIONAL_PRIORITY", priority, url),
                check("SUBSCRIPTION_ACCOUNT_TYPE", "청약통장 종류", "SUBSCRIPTION_ACCOUNT", account.type(), url),
                check("SUBSCRIPTION_ACCOUNT_PERIOD", "청약통장 가입기간", "SUBSCRIPTION_ACCOUNT", account.period(), url),
                check("SUBSCRIPTION_ACCOUNT_AMOUNT", "청약통장 예치금", "SUBSCRIPTION_ACCOUNT", account.amount(), url));
        return new Evaluation(checks, reason(missingModelArea, checks), priorityGroup);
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

    private static Outcome residenceAtNotice(JsonNode residence, JsonNode sido, LocalDate date) {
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
        if (!List.of("11", "41").contains(sido.asString())) {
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
                                                     JsonNode account, Outcome residence, JsonNode sido, LocalDate date) {
        if (model == null) {
            return new AccountEvaluation(Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED);
        }

        JsonNode type = account.path("type");
        Outcome accountType = accountInput(account, type);
        if (accountType == null) {
            accountType = notice.accountType().equals(type.asString()) ? Outcome.MET : Outcome.UNVERIFIED;
        }
        JsonNode joined = account.path("qualifyingJoinedOn");
        Outcome period = accountInput(account, joined);
        if (period == null) {
            period = accountType == Outcome.MET
                    ? Outcome.from(onOrBefore(joined, date.minusMonths(notice.accountMonths()))) : accountType;
        }
        return new AccountEvaluation(accountType, period, deposit(model, notice, account, residence, sido, accountType));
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
        if (!"11".equals(sido.asString()) || model.exclusiveAreaM2().compareTo(notice.depositAreaLimit()) > 0) {
            return Outcome.UNVERIFIED;
        }
        return Outcome.from(amount.longValue() >= notice.seoulDeposit());
    }

    private static CommonAccountEvaluation evaluateCommonAccount(EligibilitySource.Model model,
                                                                 RuleSetCatalog.LawRules law,
                                                                 JsonNode account, Outcome residence, JsonNode sido) {
        if (model == null) {
            return new CommonAccountEvaluation(Outcome.NOT_ANSWERED, Outcome.NOT_ANSWERED);
        }
        JsonNode type = account.path("type");
        Outcome accountType = accountInput(account, type);
        if (accountType == null) {
            accountType = law.accountType().equals(type.asString()) ? Outcome.MET : Outcome.UNVERIFIED;
        }
        return new CommonAccountEvaluation(accountType,
                commonDeposit(model, law, account, residence, sido, accountType));
    }

    private static Outcome commonDeposit(EligibilitySource.Model model, RuleSetCatalog.LawRules law,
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
        Long required = law.requiredDeposit(sido.asString(), model.exclusiveAreaM2());
        if (required == null) {
            return Outcome.UNVERIFIED;
        }
        return Outcome.from(amount.longValue() >= required);
    }

    private record CommonAccountEvaluation(Outcome type, Outcome amount) { }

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
