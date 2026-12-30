package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 수기 정답의 모든 증빙 확인 전제를 집계 입력에만 적용한다. 실제 API의 미수집 조건은 인수 테스트에서 확인한다. */
class MemberEligibilityDecisionTest {
    @Test
    void generalApplicationIgnoresRankPriorityAndScoreWhenEvidenceIsComplete() {
        var checks = common();
        checks.add(check("HOUSEHOLD_HOMELESS", "RANK", "NOT_MET", null));
        checks.add(check("REGIONAL_RESIDENCE_PRIORITY", "REGIONAL_PRIORITY", "NOT_MET", null));
        checks.add(check("SUBSCRIPTION_ACCOUNT_AMOUNT", "SUBSCRIPTION_ACCOUNT", "NOT_MET", null));
        checks.add(check("APPLICANT_HOMELESS", "SCORE", "UNKNOWN", "CHANGED_AFTER_REFERENCE_DATE"));
        assertMet(decide(null, checks));
    }

    @ParameterizedTest
    @CsvSource({
            "FIRST_TIME_BUYER, SP-FIRST FIRST_SINGLE_AREA FIRST_INCOME_TAX HOUSEHOLDER NO_RECENT_WIN INCOME_OR_REAL_ESTATE",
            "NEWLYWED, SP-MARRY INCOME_OR_REAL_ESTATE",
            "MULTI_CHILD, SP-MULTI",
            "ELDERLY_PARENT_SUPPORT, SP-ELDER HOUSEHOLDER NO_RECENT_WIN",
            "NEWBORN, SP-NEW HOUSEHOLDER NO_RECENT_WIN INCOME_OR_REAL_ESTATE"
    })
    void eachSupplyRequiresEveryGateBeforeMet(FamilySupply family, String codes) {
        var checks = common();
        checks.add(check("SUBSCRIPTION_ACCOUNT_PERIOD", "SUBSCRIPTION_ACCOUNT", "MET", null));
        checks.add(check("SUBSCRIPTION_ACCOUNT_AMOUNT", "SUBSCRIPTION_ACCOUNT", "MET", null));
        checks.add(check("HOUSEHOLD_HOMELESS", "APPLICATION", "MET", null));
        checks.add(check("SPECIAL_SUPPLY_ONCE", "APPLICATION", "MET", null));
        for (String code : codes.split(" ")) {
            checks.add(check(code, "APPLICATION", "MET", null));
        }
        assertMet(decide(family, checks));
        for (var gate : checks) {
            var without = new ArrayList<>(checks);
            without.remove(gate);
            var result = decide(family, without);
            assertThat(result.status()).as(gate.conditionCode()).isEqualTo("NEEDS_REVIEW");
            assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "FIRST_TIME_BUYER, FIRST_SINGLE_AREA FIRST_INCOME_TAX INCOME_OR_REAL_ESTATE",
            "NEWBORN, INCOME_OR_REAL_ESTATE",
            "ELDERLY_PARENT_SUPPORT, HOUSEHOLDER"
    })
    void unregulatedFirstRankRequiresHeadOnlyForElderSupport(FamilySupply family, String extra) {
        var checks = common();
        checks.add(check("SUBSCRIPTION_ACCOUNT_PERIOD", "SUBSCRIPTION_ACCOUNT", "MET", null));
        checks.add(check("SUBSCRIPTION_ACCOUNT_AMOUNT", "SUBSCRIPTION_ACCOUNT", "MET", null));
        checks.add(check("HOUSEHOLD_HOMELESS", "APPLICATION", "MET", null));
        checks.add(check("SPECIAL_SUPPLY_ONCE", "APPLICATION", "MET", null));
        checks.add(check(family.code(), "APPLICATION", "MET", null));
        for (String code : extra.split(" ")) {
            checks.add(check(code, "APPLICATION", "MET", null));
        }
        var status = RegulationStatus.NOT_REGULATED;
        assertMet(MemberEligibilityDecision.decide(family, checks, "PARTIAL_RULES", false, false, status));
        if (family == FamilySupply.ELDERLY_PARENT_SUPPORT) {
            checks.removeIf(c -> "HOUSEHOLDER".equals(c.conditionCode()));
            assertThat(MemberEligibilityDecision.decide(family, checks, "PARTIAL_RULES", false, false, status)
                    .status()).isEqualTo("NEEDS_REVIEW");
        }
    }

    @Test
    void emptyOrUnverifiedRulesCannotPass() {
        assertThat(decide(null, List.of()).reason()).isEqualTo("PARTIAL_RULES");
        var result = MemberEligibilityDecision.decide(null, common(), "RULE_NOT_VERIFIED", false, false);
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void assumptionMarkerDoesNotChangeDecisionAndFailureOverridesMissingInput() {
        var checks = common();
        checks.set(0, new ConditionCheck("MINIMUM_ADULT_AGE", "성년", "APPLICATION", "MET", "", "", null, true));
        assertMet(decide(null, checks));
        checks.add(check("SP-MARRY", "APPLICATION", "NOT_ANSWERED", null));
        checks.add(new ConditionCheck("HOUSEHOLD_HOMELESS", "세대 무주택", "APPLICATION",
                "NOT_MET", "", "", null, true));
        var result = decide(FamilySupply.NEWLYWED, checks);
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
        assertThat(result.causes()).isEmpty();
    }

    @Test
    void childbirthReviewOnlySuspendsHomeAndAssetFailures() {
        var checks = common();
        checks.add(check("CHILDBIRTH_HOME_REVIEW", "APPLICATION", "UNKNOWN", "RULE_NOT_VERIFIED"));
        checks.add(check("HOUSEHOLD_HOMELESS", "APPLICATION", "NOT_MET", null));
        checks.add(check("INCOME_OR_REAL_ESTATE", "APPLICATION", "NOT_MET", null));
        assertThat(decide(FamilySupply.NEWLYWED, checks).reason()).isEqualTo("RULE_NOT_VERIFIED");
        checks.add(check("SP-MARRY", "APPLICATION", "NOT_MET", null));
        assertThat(decide(FamilySupply.NEWLYWED, checks).status()).isEqualTo("NOT_MET");
    }

    @Test
    void futureAlwaysDefersAndKeepsConcurrentCausesInPriorityOrder() {
        var checks = common();
        var future = MemberEligibilityDecision.decide(null, checks, "PARTIAL_RULES", false, true);
        assertThat(future.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(future.reason()).isEqualTo("FUTURE_REFERENCE_DATE");
        checks.add(check("SP-MARRY", "APPLICATION", "NOT_MET", null));
        checks.add(check("HOUSEHOLD_HOMELESS", "APPLICATION", "UNKNOWN", "CHANGED_AFTER_REFERENCE_DATE"));
        checks.add(check("SPECIAL_SUPPLY_ONCE", "APPLICATION", "UNKNOWN", "RULE_NOT_VERIFIED"));
        checks.add(check("INCOME_OR_REAL_ESTATE", "APPLICATION", "UNKNOWN", "SOURCE_MISSING"));
        var result = MemberEligibilityDecision.decide(FamilySupply.NEWLYWED, checks, "PARTIAL_RULES", false, true);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(result.causes()).containsExactlyInAnyOrder(DeferralCause.USER_INPUT_MISSING,
                DeferralCause.NOTICE_DATA_MISSING, DeferralCause.RULE_UNVERIFIED, DeferralCause.FUTURE_REFERENCE_DATE);
    }

    @ParameterizedTest
    @CsvSource({
            "PARTIAL_RULES, false, RULE_NOT_VERIFIED",
            "PARTIAL_RULES, true, RULE_NOT_VERIFIED",
            "MISSING_NOTICE_EVIDENCE, true, MISSING_NOTICE_EVIDENCE"
    })
    void concurrentCausesAreUniqueAndIndependentOfCheckOrder(String basis, boolean future, String reason) {
        var checks = common();
        checks.add(check("SP-NEW", "APPLICATION", "UNKNOWN", "RULE_NOT_VERIFIED"));
        checks.add(check("INCOME_OR_REAL_ESTATE", "APPLICATION", "NOT_ANSWERED", null));
        checks.add(check("HOUSEHOLD_HOMELESS", "APPLICATION", "UNKNOWN", "USER_UNSURE"));
        var causes = new ArrayList<>(List.of(DeferralCause.USER_INPUT_MISSING, DeferralCause.RULE_UNVERIFIED));
        if (future) {
            causes.add(DeferralCause.FUTURE_REFERENCE_DATE);
        }
        if ("MISSING_NOTICE_EVIDENCE".equals(basis)) {
            causes.add(DeferralCause.NOTICE_DATA_MISSING);
        }
        for (var order : List.of(checks, checks.reversed())) {
            var result = MemberEligibilityDecision.decide(FamilySupply.NEWBORN, order, basis, false, future);
            assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
            assertThat(result.reason()).isEqualTo(reason);
            assertThat(result.causes()).containsExactlyInAnyOrderElementsOf(causes);
        }
    }

    @Test
    void mandatoryFailureClearsConcurrentCausesUnlessReferenceDateIsFuture() {
        var checks = common();
        checks.add(check("SP-NEW", "APPLICATION", "NOT_MET", null));
        checks.add(check("INCOME_OR_REAL_ESTATE", "APPLICATION", "NOT_ANSWERED", null));
        checks.add(check("HOUSEHOLD_HOMELESS", "APPLICATION", "UNKNOWN", "RULE_NOT_VERIFIED"));
        var current = decide(FamilySupply.NEWBORN, checks);
        assertThat(current.status()).isEqualTo("NOT_MET");
        assertThat(current.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
        assertThat(current.causes()).isEmpty();

        var future = MemberEligibilityDecision.decide(FamilySupply.NEWBORN, checks, "PARTIAL_RULES", false, true);
        assertThat(future.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(future.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(future.causes()).containsExactlyInAnyOrder(DeferralCause.USER_INPUT_MISSING,
                DeferralCause.RULE_UNVERIFIED, DeferralCause.FUTURE_REFERENCE_DATE);
    }

    private static void assertMet(MemberEligibilityDecision result) {
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
        assertThat(result.causes()).isEmpty();
    }

    private static MemberEligibilityDecision decide(FamilySupply family, List<ConditionCheck> checks) {
        return MemberEligibilityDecision.decide(family, checks, "PARTIAL_RULES", false, false);
    }

    private static List<ConditionCheck> common() {
        return new ArrayList<>(List.of(
                check("MINIMUM_ADULT_AGE", "APPLICATION", "MET", null),
                check("APPLICATION_RESIDENCE", "APPLICATION", "MET", null),
                check("SUBSCRIPTION_ACCOUNT_TYPE", "SUBSCRIPTION_ACCOUNT", "MET", null),
                check("SUBSCRIPTION_ACCOUNT_AVAILABLE", "SUBSCRIPTION_ACCOUNT", "MET", null),
                check("REWINNING_RESTRICTION", "APPLICATION", "MET", null),
                check("DISQUALIFIED_WIN", "APPLICATION", "MET", null)));
    }

    private static ConditionCheck check(String code, String scope, String status, String cause) {
        return new ConditionCheck(code, code, scope, status, "", "", cause);
    }
}
