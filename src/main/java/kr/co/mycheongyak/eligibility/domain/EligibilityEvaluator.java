package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ResidenceCodes;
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

    /** 회원·비회원 공통 답변에서 평가기가 읽는 항목만 추출한다. 미입력 필드는 키를 만들지 않는다. */
    public Evaluation evaluate(EligibilitySource source, ApplicantRole.Personal answers,
                               RuleSetCatalog.Selection rules, boolean member) {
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
        return evaluateInput(source, input, rules, member, residence);
    }

    private Evaluation evaluateInput(EligibilitySource source, JsonNode input, RuleSetCatalog.Selection rules,
                                     boolean member, Residence address) {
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
            age = adultAge(LocalDate.parse(birthDate.asString()), date, law.adultAge());
        }
        checks.add(check("MINIMUM_ADULT_AGE", "성년", "APPLICATION", age, url));
        var notice = catalog.verifiedNotice(source, rules);
        var regulation = rules.commonGeneralRegulation();
        // 특별공급의 유형·규제 일치는 lawRules에서 검증하며 공통 특별공급은 회원만 평가한다.
        if (notice == null && family != null && !member) {
            return held("RULE_NOT_VERIFIED");
        }
        if (notice == null && family == null && (regulation == null || regulation == RegulationStatus.UNKNOWN
                || !rules.equals(catalog.select(source)))) {
            return new Evaluation(checks, reason(missingModelArea, checks), "UNKNOWN");
        }

        JsonNode residence = input.path("residence");
        JsonNode sido = residence.path("current").path("sidoCode");
        var regions = notice == null ? RuleSetCatalog.commonResidenceRules(source.region()) : notice.residence();
        var residenceEvaluation = residenceAtNotice(residence, sido, date, regions, member);
        Outcome application = residenceEvaluation.outcome();
        Outcome priority = application;
        String priorityGroup = "UNKNOWN";
        if (family == null && application == Outcome.MET) {
            if (notice == null) {
                priority = commonPriority(source, address);
                if (priority == Outcome.NOT_MET) {
                    priorityGroup = "METROPOLITAN_OTHER";
                }
            } else if (notice.isLocalSido(sido.asString())) {
                boolean local = onOrBefore(sidoStart(residence, sido), date.minusYears(notice.localYears()));
                priority = Outcome.from(local);
                priorityGroup = local ? "LOCAL" : "METROPOLITAN_OTHER";
            } else {
                priority = Outcome.NOT_MET;
                priorityGroup = "METROPOLITAN_OTHER";
            }
        }

        AccountEvaluation account = evaluateAccount(source.model(), notice, input.path("subscriptionAccount"),
                application, sido, date, family, regulation);

        checks.add(residenceEvaluation.residenceCheck("APPLICATION_RESIDENCE", "신청 대상 지역", "APPLICATION",
                application, url, "현재 인천 거주 정보를 기준으로 공고일에도 신청 대상 지역에 거주한 것으로 추정합니다."));
        if (family == null) {
            checks.add(residenceEvaluation.residenceCheck("REGIONAL_RESIDENCE_PRIORITY", "해당지역 우선",
                    "REGIONAL_PRIORITY", priority, url,
                    "현재 인천 거주 정보를 기준으로 공고일에도 수도권 기타지역에 해당한 것으로 추정합니다."));
        }
        checks.addAll(List.of(
                check("SUBSCRIPTION_ACCOUNT_TYPE", "청약통장 종류", "SUBSCRIPTION_ACCOUNT", account.type(), url),
                check("SUBSCRIPTION_ACCOUNT_PERIOD", "청약통장 가입기간", "SUBSCRIPTION_ACCOUNT", account.period(), url),
                check("SUBSCRIPTION_ACCOUNT_AMOUNT", "청약통장 예치금", "SUBSCRIPTION_ACCOUNT", account.amount(), url)));
        return new Evaluation(checks, reason(missingModelArea, checks), priorityGroup);
    }

    private static Outcome commonPriority(EligibilitySource source, Residence address) {
        String sido = address.currentSidoCode();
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
        // 경기도 내 이사는 시도 계속거주 기간만으로 공고일 당시의 시를 확인할 수 없다.
        String city = address.continuousHousingAreaCode();
        LocalDate since = address.continuousHousingAreaSince();
        if (address.currentSigunguCode() == null || city == null || since == null) {
            return Outcome.NOT_ANSWERED;
        }
        if (!city.startsWith("41") || city.length() != 5
                || !city.equals(ResidenceCodes.housingArea(address.currentSigunguCode()))) {
            return Outcome.UNVERIFIED;
        }
        if (since.isAfter(source.noticeDate())) {
            return Outcome.CITY_CHANGED;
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

    public static ConditionCheck remainingAge(EligibilitySource source, LocalDate birthDate,
                                               RuleSetCatalog.RemainingRules rules) {
        return check("MINIMUM_ADULT_AGE", "성년", "APPLICATION",
                adultAge(birthDate, source.noticeDate(), rules.adultAge()), source.officialUrl());
    }

    private static Outcome adultAge(LocalDate birthDate, LocalDate date, int years) {
        if (birthDate == null) {
            return Outcome.NOT_ANSWERED;
        }
        return birthDate.isAfter(date.minusYears(years)) ? Outcome.UNVERIFIED : Outcome.MET;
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

    private record ResidenceEvaluation(Outcome outcome, boolean assumedCurrentState) {
        ConditionCheck residenceCheck(String code, String label, String scope, Outcome result, String url,
                                      String assumedReason) {
            if (!assumedCurrentState) {
                return check(code, label, scope, result, url);
            }
            return new ConditionCheck(code, label, scope, result.status, assumedReason, url, result.cause, true);
        }
    }

    private static ResidenceEvaluation residenceAtNotice(JsonNode residence, JsonNode sido, LocalDate date,
                                                         RuleSetCatalog.ResidenceRules regions, boolean member) {
        Outcome missing = unanswered(residence);
        if (missing != null) {
            return new ResidenceEvaluation(missing, false);
        }
        missing = unanswered(residence.path("current"));
        if (missing != null) {
            return new ResidenceEvaluation(missing, false);
        }
        missing = unanswered(sido);
        if (missing != null) {
            return new ResidenceEvaluation(missing, false);
        }

        JsonNode overseas = residence.path("overseasStayExceeded");
        missing = unanswered(overseas);
        if (missing != null) {
            return new ResidenceEvaluation(missing, false);
        }
        if (!"NO".equals(overseas.asString())) {
            return new ResidenceEvaluation(Outcome.UNVERIFIED, false);
        }
        if (!regions.supports(sido.asString())) {
            return new ResidenceEvaluation(Outcome.OUTSIDE_SCOPE, false);
        }
        JsonNode start = sidoStart(residence, sido);
        if (start.isMissingNode()) {
            // 인천은 거주 시작일을 입력받지 않으므로 서울·경기 공고에서 회원의 현재 거주지를 사용한다.
            if (member && "28".equals(sido.asString())
                    && ("11".equals(regions.localSido()) || "41".equals(regions.localSido()))) {
                return new ResidenceEvaluation(Outcome.MET, true);
            }
            return new ResidenceEvaluation(Outcome.NOT_ANSWERED, false);
        }
        return new ResidenceEvaluation(onOrBefore(start, date) ? Outcome.MET : Outcome.OUTSIDE_SCOPE, false);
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
            boolean firstRank = family == null || family.requiresFirstRank();
            var latest = firstRank ? periodRule.latestJoinDate(date) : date.minusMonths(6);
            period = accountType == Outcome.MET ? Outcome.from(onOrBefore(joined, latest)) : accountType;
            // 수도권 비규제 1순위는 12개월부터 24개월 미만까지 연장 공고 확인이 필요하다.
            if (firstRank && notice == null && regulation == RegulationStatus.NOT_REGULATED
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
        CITY_CHANGED("UNKNOWN", "공고일 이후 거주지가 변경되어 공고일 당시 거주 시·군을 확인해야 합니다.",
                "CHANGED_AFTER_REFERENCE_DATE"),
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
