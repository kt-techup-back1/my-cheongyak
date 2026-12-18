package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.Article53.Purpose;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AcquisitionReason;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AssetKind;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HousingKind;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 06-2 §1-6, 문래 공고일 기준. 각 테스트에서 해당 호 이외의 예외가 적용되지 않도록 한다. */
class Article53Test {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private final HomeFacts facts = mock(HomeFacts.class);
    private final Article53 rule = new Article53(DATE, Purpose.GENERAL, 2026);

    private void home(HousingKind kind, String area, long price) {
        when(facts.assetKind()).thenReturn(AssetKind.HOUSE);
        when(facts.housingKind()).thenReturn(kind);
        when(facts.exclusiveAreaM2()).thenReturn(new BigDecimal(area));
        when(facts.officialPriceWon()).thenReturn(price);
        when(facts.officialPriceBaseYear()).thenReturn((short) 2026);
        when(facts.locatedInMetroArea()).thenReturn(true);
        when(facts.acquisitionReason()).thenReturn(AcquisitionReason.PURCHASE);
    }

    private Exemption result() {
        return rule.evaluate(facts, 1, false, null, false);
    }

    @Test
    void smallApartmentNeedsVerifiedYearAreaAndPrice() {
        home(HousingKind.APARTMENT, "60", 160_000_000);
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        assertThat(new Article53(DATE, Purpose.PUBLIC_RENTAL, 2026).evaluate(facts, 1, false, null, false))
                .isEqualTo(Exemption.DOES_NOT_APPLY);
        when(facts.officialPriceBaseYear()).thenReturn((short) 2025);
        assertThat(result()).isEqualTo(Exemption.UNKNOWN);
        home(HousingKind.APARTMENT, "60", 160_000_001);
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
        home(HousingKind.APARTMENT, "60.01", 100_000_000);
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
    }

    @Test
    void smallNonApartmentAndTinyHomeUseDifferentLimits() {
        home(HousingKind.MULTI_FAMILY, "85", 500_000_000);
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        when(facts.locatedInMetroArea()).thenReturn(false);
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
        home(HousingKind.APARTMENT, "20", 600_000_000);
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        assertThat(rule.evaluate(facts, 2, false, null, false)).isEqualTo(Exemption.DOES_NOT_APPLY);
    }

    @Test
    void ruralDetachedUsesExactApprovalDateAtTwentyYears() {
        home(HousingKind.DETACHED, "90", 600_000_000);
        when(facts.locatedInMetroArea()).thenReturn(false);
        when(facts.locatedInNonUrbanOrMyeon()).thenReturn(true);
        when(facts.relocatedFromLocation()).thenReturn(true);
        when(facts.builtYear()).thenReturn((short) 2006);
        assertThat(result()).isEqualTo(Exemption.UNKNOWN);
        when(facts.useApprovedOn()).thenReturn(DATE.minusYears(20));
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        when(facts.useApprovedOn()).thenReturn(DATE.minusYears(20).plusDays(1));
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
    }

    @Test
    void ascendantExceptionDependsOnBirthdayAndPurpose() {
        home(HousingKind.APARTMENT, "90", 600_000_000);
        LocalDate birth = DATE.minusYears(60);
        assertThat(rule.evaluate(facts, 1, true, birth, false)).isEqualTo(Exemption.APPLIES);
        assertThat(rule.evaluate(facts, 1, true, birth.plusDays(1), false)).isEqualTo(Exemption.DOES_NOT_APPLY);
        for (Purpose purpose : new Purpose[]{Purpose.ELDER_SUPPORT, Purpose.PUBLIC_RENTAL, Purpose.DEPENDENT}) {
            assertThat(new Article53(DATE, purpose, 2026).evaluate(facts, 1, true, birth, false))
                    .isEqualTo(Exemption.DOES_NOT_APPLY);
        }
    }

    @Test
    void originalUnsoldRightAndInheritedShareNeedEvidence() {
        home(HousingKind.APARTMENT, "90", 600_000_000);
        when(facts.acquisitionReason()).thenReturn(AcquisitionReason.INHERITANCE);
        when(facts.ownershipSharePercent()).thenReturn(BigDecimal.valueOf(50));
        assertThat(result()).isEqualTo(Exemption.UNKNOWN);
        when(facts.assetKind()).thenReturn(AssetKind.PRESALE_RIGHT);
        when(facts.acquisitionReason()).thenReturn(AcquisitionReason.FIRST_COME_UNSOLD);
        when(facts.acquiredFromOriginalSupply()).thenReturn(null, true, false);
        assertThat(result()).isEqualTo(Exemption.UNKNOWN);
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
    }

    @Test
    void missingEvidenceDoesNotCertifyExternalExceptions() {
        home(HousingKind.APARTMENT, "90", 600_000_000);
        when(facts.acquisitionReason()).thenReturn(AcquisitionReason.OTHER);
        assertThat(result()).isEqualTo(Exemption.UNKNOWN);
        home(HousingKind.APARTMENT, "60", 160_000_000);
        assertThat(new Article53(DATE, Purpose.GENERAL, null).evaluate(facts, 1, false, null, false))
                .isEqualTo(Exemption.UNKNOWN);
    }

    @Test
    void auctionAndTenantPurchaseUseDifferentPrices() {
        home(HousingKind.APARTMENT, "85", 300_000_000);
        when(facts.acquisitionReason()).thenReturn(AcquisitionReason.JEONSE_DEPOSIT_UNRETURNED_AUCTION);
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        when(facts.officialPriceWon()).thenReturn(300_000_001L);
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
        home(HousingKind.ROW_HOUSE, "60", 600_000_000);
        when(facts.acquisitionReason()).thenReturn(AcquisitionReason.TENANT_LIFETIME_FIRST_PURCHASE);
        when(facts.acquiredOn()).thenReturn(LocalDate.of(2024, 12, 31));
        when(facts.acquisitionPriceWon()).thenReturn(300_000_000L);
        when(facts.livedInBeforeAcquisitionOneYear()).thenReturn(true);
        assertThat(result()).isEqualTo(Exemption.APPLIES);
        assertThat(rule.evaluate(facts, 1, false, null, true)).isEqualTo(Exemption.DOES_NOT_APPLY);
        when(facts.acquiredOn()).thenReturn(LocalDate.of(2025, 1, 1));
        assertThat(result()).isEqualTo(Exemption.DOES_NOT_APPLY);
    }
}
