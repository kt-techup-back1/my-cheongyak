package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.IncomeRules;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static kr.co.mycheongyak.eligibility.domain.FamilySupply.FIRST_TIME_BUYER;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.NEWBORN;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.NEWLYWED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SpecialIncomePolicyTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private final IncomeRules rules = new IncomeRules(2025, 7_533_763, 8_802_202, 9_326_985, 579_278,
            2026, 331_000_000);
    private final SpecialIncomePolicy policy = new SpecialIncomePolicy(rules);
    private final Applicant applicant = mock(Applicant.class);
    private final SpouseFacts spouse = mock(SpouseFacts.class);
    private Short incomeYear = 2025;
    private Short assetYear = 2026;

    SpecialIncomePolicyTest() {
        when(applicant.householdSize()).thenReturn(2);
        when(applicant.realEstateAssetsWon()).thenReturn(null);
        when(applicant.dualIncome()).thenReturn(false);
        when(spouse.marriedOn()).thenReturn(DATE.minusYears(1));
    }

    @Test
    void singleIncomeUsesInclusiveThresholdsAndChecksOnlyRequiredAssets() {
        assetYear = null;
        assertThat(evaluate(NEWLYWED, 7_533_763L).reason()).contains("우선공급");
        assertThat(evaluate(NEWLYWED, 7_533_764L).reason()).contains("일반공급");
        assertThat(evaluate(NEWLYWED, 10_547_268L).status()).isEqualTo("MET");
        assertThat(evaluate(NEWLYWED, 10_547_269L).status()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void dualIncomeRequiresIndividualAnswersAndUsesSeparateCeilings() {
        when(applicant.dualIncome()).thenReturn(true);
        when(applicant.monthlyApplicantIncomeWon()).thenReturn(5_000_000L);
        when(spouse.monthlyIncomeWon()).thenReturn(null);
        assertThat(evaluate(NEWLYWED, 9_040_516L).status()).isEqualTo("NOT_ANSWERED");
        when(spouse.monthlyIncomeWon()).thenReturn(4_040_516L);
        assertThat(evaluate(NEWLYWED, 9_040_516L).reason()).contains("우선공급", "120%");
        assertThat(evaluate(NEWLYWED, 9_040_517L).reason()).contains("일반공급", "160%");
        assertThat(evaluate(NEWLYWED, 12_054_021L).status()).isEqualTo("MET");
        assertThat(evaluate(NEWLYWED, 12_054_022L).status()).isEqualTo("NOT_ANSWERED");
        when(spouse.monthlyIncomeWon()).thenReturn(9_000_000L);
        assertThat(evaluate(NEWLYWED, 12_054_021L).status()).isEqualTo("NOT_ANSWERED");
        when(applicant.dualIncome()).thenReturn(null);
        assertThat(evaluate(NEWLYWED, 8_000_000L).status()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void dualIncomePriorityRequiresBothIndividualsWithinOneHundredPercent() {
        when(applicant.dualIncome()).thenReturn(true);
        when(spouse.monthlyIncomeWon()).thenReturn(1_000_000L);
        when(applicant.monthlyApplicantIncomeWon()).thenReturn(7_533_763L);
        assertThat(evaluate(NEWLYWED, 8_533_763L).reason()).contains("우선공급");
        when(applicant.monthlyApplicantIncomeWon()).thenReturn(7_533_764L);
        assertThat(evaluate(NEWLYWED, 8_533_764L).reason()).contains("일반공급");
    }

    @Test
    void higherSpouseIncomeAboveGeneralLimitRequiresLotteryAssets() {
        when(applicant.dualIncome()).thenReturn(true);
        when(applicant.monthlyApplicantIncomeWon()).thenReturn(500_000L);
        when(spouse.monthlyIncomeWon()).thenReturn(10_547_268L);
        assertThat(evaluate(NEWLYWED, 11_047_268L).reason()).contains("일반공급");
        when(spouse.monthlyIncomeWon()).thenReturn(10_547_269L);
        assertThat(evaluate(NEWLYWED, 11_047_269L).status()).isEqualTo("NOT_ANSWERED");
        when(applicant.realEstateAssetsWon()).thenReturn(331_000_000L);
        assertThat(evaluate(NEWLYWED, 11_047_269L).reason()).contains("추첨공급");
    }

    @Test
    void higherApplicantIncomeAboveGeneralLimitAndExcessAssetsFailDespiteValidHouseholdIncome() {
        when(applicant.dualIncome()).thenReturn(true);
        when(applicant.monthlyApplicantIncomeWon()).thenReturn(11_000_000L);
        when(spouse.monthlyIncomeWon()).thenReturn(500_000L);
        when(applicant.realEstateAssetsWon()).thenReturn(331_000_001L);
        assertThat(evaluate(NEWLYWED, 11_500_000L).status()).isEqualTo("NOT_MET");
    }

    @Test
    void wrongOrMissingReferenceYearCannotUseCurrentValue() {
        when(applicant.realEstateAssetsWon()).thenReturn(0L);
        incomeYear = 2026;
        assertThat(evaluate(NEWBORN, 0L).status()).isEqualTo("NOT_ANSWERED");
        incomeYear = null;
        assertThat(evaluate(NEWBORN, 0L).status()).isEqualTo("NOT_ANSWERED");
        incomeYear = 2025;
        assetYear = 2025;
        assertThat(evaluate(FIRST_TIME_BUYER, 12_054_022L).status()).isEqualTo("NOT_ANSWERED");
        assetYear = 2026;
        assertThat(evaluate(FIRST_TIME_BUYER, 12_054_022L).reason()).contains("추첨공급");
        assertThat(evaluate(NEWBORN, null).status()).isEqualTo("NOT_ANSWERED");
        assertThat(evaluate(NEWBORN, 0L).status()).isEqualTo("MET");
    }

    @Test
    void firstAndNewbornUseHouseholdSizeAndRealEstateInsteadOfTotalAssets() {
        when(applicant.householdSize()).thenReturn(4);
        when(applicant.householdAssetsWon()).thenReturn(0L);
        for (var supply : List.of(FIRST_TIME_BUYER, NEWBORN)) {
            assertThat(evaluate(supply, 11_442_863L).reason()).contains("우선공급");
            assertThat(evaluate(supply, 11_442_864L).reason()).contains("일반공급");
            assertThat(evaluate(supply, 14_083_523L).status()).isEqualTo("MET");
            when(applicant.realEstateAssetsWon()).thenReturn(331_000_001L);
            assertThat(evaluate(supply, 14_083_524L).status()).isEqualTo("NOT_MET");
            when(applicant.realEstateAssetsWon()).thenReturn(331_000_000L);
            assertThat(evaluate(supply, 14_083_524L).reason()).contains("추첨공급");
        }
        when(applicant.householdSize()).thenReturn(9);
        assertThat(evaluate(NEWLYWED, 11_644_097L).reason()).contains("우선공급");
        when(applicant.householdSize()).thenReturn(null);
        assertThat(evaluate(NEWBORN, 0L).status()).isEqualTo("NOT_ANSWERED");
    }

    private ConditionCheck evaluate(FamilySupply supply, Long income) {
        when(applicant.monthlyHouseholdIncomeWon()).thenReturn(income);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, DATE, DATE, DATE, incomeYear, assetYear);
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, dates, null, null,
                new ProfileAnswersSnapshot.Spouse(spouse, null, null), List.of(), List.of(), List.of());
        return policy.evaluate(supply, profile, DATE, "https://example.com");
    }
}
