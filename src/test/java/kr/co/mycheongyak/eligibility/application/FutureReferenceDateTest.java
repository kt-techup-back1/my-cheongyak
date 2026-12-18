package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FutureReferenceDateTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 12, 20);
    private static final List<AssumedGroup> ASSUMED = List.of(
            AssumedGroup.HOUSEHOLD, AssumedGroup.HOUSING, AssumedGroup.SUBSCRIPTION);

    @Test
    void defersOtherwiseMetSupplyUntilNoticeDate() {
        // Given: 06-1 사례 ⑤. 현재 상태로는 요건을 충족하고 접수 경로도 있지만 공고일은 내일이다.
        var original = metSupply();

        // When: 공고일 하루 전에 미래 기준일 제한을 적용한다.
        var result = ReferenceDatePolicy.applyFutureLimit(original, NOTICE.minusDays(1));

        // Then: 확정 후보와 접수 경로에서 제외하되 판단에 사용한 추정 그룹은 유지한다.
        assertThat(result.referenceDate()).isEqualTo(NOTICE);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.evaluationBasis()).isEqualTo(EvaluationBasis.PROJECTED_FUTURE);
        assertThat(result.reason()).isEqualTo("FUTURE_REFERENCE_DATE");
        assertThat(result.deferralCauses()).containsExactly(DeferralCause.FUTURE_REFERENCE_DATE);
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
        assertThat(result.assumedCurrentStateGroups()).containsExactlyInAnyOrderElementsOf(ASSUMED);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void preservesMetSupplyAndReceiptRouteOnAndAfterNoticeDate(int daysAfterNotice) {
        var original = metSupply();

        var result = ReferenceDatePolicy.applyFutureLimit(original, NOTICE.plusDays(daysAfterNotice));

        assertThat(result).isEqualTo(original);
    }

    private static EligibilityResult metSupply() {
        return new EligibilityResult("1", "2", "3", List.of("4"), NOTICE, null,
                "MET", "ALL_REQUIRED_CONDITIONS_MET", List.of(), 1L, null, null, "FIRST", "LOCAL", null,
                EvaluationBasis.CONFIRMED, List.of(), ASSUMED, ApplicantRole.SELF);
    }
}
