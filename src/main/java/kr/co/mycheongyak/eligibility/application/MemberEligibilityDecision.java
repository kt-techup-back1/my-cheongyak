package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.PostRewinning;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 회원 신청 자격만 집계한다. 순위·가점·지역 우선 결과는 별도로 유지한다. */
record MemberEligibilityDecision(String status, String reason, List<DeferralCause> causes) {
    static MemberEligibilityDecision decide(FamilySupply family, List<ConditionCheck> checks,
                                             String basis, boolean missingProfile, boolean future) {
        return decide(family, checks, basis, missingProfile, future, RegulationStatus.UNKNOWN);
    }

    static MemberEligibilityDecision decide(FamilySupply family, List<ConditionCheck> checks,
                                             String basis, boolean missingProfile, boolean future,
                                             RegulationStatus regulation) {
        var required = requiredCodes(family, regulation == RegulationStatus.NOT_REGULATED);
        return aggregate(required, checks, basis, missingProfile, future, false);
    }

    static MemberEligibilityDecision remainingPost(List<ConditionCheck> checks, String basis,
                                                    boolean missingProfile, boolean future, PostRewinning rewinning) {
        var required = new HashSet<>(List.of("MINIMUM_ADULT_AGE", "DOMESTIC_RESIDENCE", "HOUSEHOLD_HOMELESS",
                "APPLICATION_RESIDENCE", "SUPPLY_ORDER_RESTRICTION", "DISQUALIFIED_WIN"));
        if (rewinning != PostRewinning.NOT_APPLICABLE) {
            required.add("REWINNING_RESTRICTION");
        }
        // 동일 주택의 기존 당첨·추가입주자 선정 여부 등은 현재 답변으로 확인할 수 없다.
        return aggregate(required, checks, basis, missingProfile, future, true);
    }

    static MemberEligibilityDecision optionalSupply(List<ConditionCheck> checks, String basis,
                                                     boolean missingProfile, boolean future) {
        var required = new HashSet<>(List.of("MINIMUM_ADULT_AGE", "DOMESTIC_RESIDENCE", "SUPPLY_ORDER_RESTRICTION"));
        return aggregate(required, checks, basis, missingProfile, future, false);
    }

    static MemberEligibilityDecision illegalResupply(List<ConditionCheck> checks, String basis,
                                                      boolean missingProfile, boolean future) {
        var required = new HashSet<>(List.of("MINIMUM_ADULT_AGE", "APPLICATION_RESIDENCE", "HOUSEHOLDER",
                "HOUSEHOLD_HOMELESS", "REWINNING_RESTRICTION", "SUPPLY_ORDER_RESTRICTION", "DISQUALIFIED_WIN"));
        return aggregate(required, checks, basis, missingProfile, future, false);
    }

    private static MemberEligibilityDecision aggregate(Set<String> remaining, List<ConditionCheck> checks,
                                                        String basis, boolean missingProfile, boolean future,
                                                        boolean partial) {
        var causes = EnumSet.noneOf(DeferralCause.class);
        if (missingProfile) {
            causes.add(DeferralCause.USER_INPUT_MISSING);
        }
        if (future) {
            causes.add(DeferralCause.FUTURE_REFERENCE_DATE);
        }
        if ("UNSUPPORTED_SUPPLY".equals(basis)) {
            causes.add(DeferralCause.UNSUPPORTED_SUPPLY);
        }
        if ("NOTICE_CANCELED".equals(basis) || "UNSUPPORTED_SUPPLY".equals(basis)) {
            return review(basis, causes);
        }
        if ("MISSING_NOTICE_EVIDENCE".equals(basis)) {
            causes.add(DeferralCause.NOTICE_DATA_MISSING);
        }
        if ("RULE_NOT_VERIFIED".equals(basis)) {
            causes.add(DeferralCause.RULE_UNVERIFIED);
        }

        boolean homeReview = checks.stream().anyMatch(c -> "CHILDBIRTH_HOME_REVIEW".equals(c.conditionCode())
                && !"MET".equals(c.status()));
        boolean failed = false;
        for (var check : checks) {
            String code = check.conditionCode();
            if (!remaining.remove(code) && !"APPLICATION".equals(check.scope())) {
                continue;
            }
            if ("MET".equals(check.status())) {
                continue;
            }
            if ("NOT_MET".equals(check.status())) {
                // 제55조의3 기존 주택 특례는 다른 필수 조건의 실패를 무효화하지 않는다.
                if (homeReview && ("HOUSEHOLD_HOMELESS".equals(code) || SpecialIncomePolicy.CODE.equals(code))) {
                    partial = true;
                } else {
                    failed = true;
                }
                continue;
            }
            if ("NOT_ANSWERED".equals(check.status()) || "USER_UNSURE".equals(check.unknownCause())
                    || "CHANGED_AFTER_REFERENCE_DATE".equals(check.unknownCause())) {
                causes.add(DeferralCause.USER_INPUT_MISSING);
            } else if ("SOURCE_MISSING".equals(check.unknownCause())) {
                causes.add(DeferralCause.NOTICE_DATA_MISSING);
            } else if ("RULE_NOT_VERIFIED".equals(check.unknownCause())) {
                causes.add(DeferralCause.RULE_UNVERIFIED);
            } else {
                partial = true;
            }
        }
        if (failed && !future) {
            return new MemberEligibilityDecision("NOT_MET", "REQUIRED_CONDITION_NOT_MET", List.of());
        }
        if (causes.contains(DeferralCause.NOTICE_DATA_MISSING)) {
            return review("MISSING_NOTICE_EVIDENCE", causes);
        }
        if (causes.contains(DeferralCause.RULE_UNVERIFIED)) {
            return review("RULE_NOT_VERIFIED", causes);
        }
        if (causes.contains(DeferralCause.USER_INPUT_MISSING)) {
            return review("MORE_INPUT_REQUIRED", causes);
        }
        if (partial || !remaining.isEmpty()) {
            return review("PARTIAL_RULES", causes);
        }
        if (future) {
            return review("FUTURE_REFERENCE_DATE", causes);
        }
        return new MemberEligibilityDecision("MET", "ALL_REQUIRED_CONDITIONS_MET", List.of());
    }

    MemberEligibilityDecision withMissingNoticeEvidence() {
        var all = EnumSet.of(DeferralCause.NOTICE_DATA_MISSING);
        all.addAll(causes);
        return review(reason, all);
    }

    private static MemberEligibilityDecision review(String reason, Set<DeferralCause> causes) {
        return new MemberEligibilityDecision("NEEDS_REVIEW", reason, List.copyOf(causes));
    }

    // 반환된 조건만 allMatch 하면 비어 있거나 누락된 필수 조건까지 통과하게 된다.
    private static Set<String> requiredCodes(FamilySupply family, boolean unregulated) {
        var required = new HashSet<>(List.of("MINIMUM_ADULT_AGE", "APPLICATION_RESIDENCE",
                "SUBSCRIPTION_ACCOUNT_TYPE", "SUBSCRIPTION_ACCOUNT_AVAILABLE",
                "REWINNING_RESTRICTION", "DISQUALIFIED_WIN"));
        if (family != null) {
            required.addAll(List.of(family.code(), "HOUSEHOLD_HOMELESS", "SPECIAL_SUPPLY_ONCE",
                    "SUBSCRIPTION_ACCOUNT_PERIOD", "SUBSCRIPTION_ACCOUNT_AMOUNT"));
            if (family.requiresHead(unregulated)) {
                required.add("HOUSEHOLDER");
            }
            if (family.requiresRecentWinCheck(unregulated)) {
                required.add("NO_RECENT_WIN");
            }
            if (SpecialIncomePolicy.appliesTo(family)) {
                required.add(SpecialIncomePolicy.CODE);
            }
            if (family == FamilySupply.FIRST_TIME_BUYER) {
                required.add("FIRST_SINGLE_AREA");
                required.add("FIRST_INCOME_TAX");
            }
        }
        return required;
    }
}
