package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.ModelPrice;
import kr.co.mycheongyak.housing.application.FinanceEvidenceReader.Evidence;
import kr.co.mycheongyak.housing.application.FinanceEvidenceReader.OfficialPayment;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceAssumptions;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceResult;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceResultContractSource;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceResultStatus;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallment;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentAmountStatus;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentDataOrigin;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentDueDateStatus;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentSource;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentStage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 자금 계산식(04 기능 정의서 3-4)을 손계산 값과 비교합니다. 각 기대값의 계산 과정은 주석에 있습니다. */
class FinanceCalculatorTest {
    private static final long PRICE = 400_000_000L;
    private static final FinanceAssumptions NONE = new FinanceAssumptions(null, null, null, null);

    @Test
    void calculatesIssueExampleFromUserAssumptions() {
        // 분양가 4억, 대출 2억, 연 6%, 계약금 4천만 원 가정
        var result = calculate(PRICE, assume(200_000_000L, null, "6", 40_000_000L));

        assertThat(result.priceWon()).isEqualTo(PRICE);
        assertThat(result.loanWon()).isEqualTo(200_000_000L);
        // 4억 - 2억
        assertThat(result.ownFundsWon()).isEqualTo(200_000_000L);
        // 2억 - 4천만
        assertThat(result.additionalOwnFundsWon()).isEqualTo(160_000_000L);
        // 2억 x 0.06 / 12
        assertThat(result.monthlyInterestWon()).isEqualTo(1_000_000L);
        assertThat(result.contractWon()).isEqualTo(40_000_000L);
        assertThat(result.contractSource()).isEqualTo(FinanceResultContractSource.USER_ASSUMPTION);
        assertThat(result.appliedLoanRatioPercent()).isNull();
        assertThat(result.appliedAnnualInterestPercent()).isEqualByComparingTo("6");
        assertThat(result.paymentSchedule()).singleElement().satisfies(row -> {
            assertThat(row.amountWon()).isEqualTo(40_000_000L);
            assertThat(row.amountStatus()).isEqualTo(PaymentInstallmentAmountStatus.ASSUMED);
            assertThat(row.source()).isEqualTo(PaymentInstallmentSource.USER_ASSUMPTION);
            assertThat(row.dataOrigin()).isEqualTo(PaymentInstallmentDataOrigin.USER_ASSUMPTION);
            assertThat(row.dueDateStatus()).isEqualTo(PaymentInstallmentDueDateStatus.UNKNOWN);
        });
        // 공식 정책값이 없으므로 계산은 하되 확정으로 표시하지 않습니다.
        assertThat(result.status()).isEqualTo(FinanceResultStatus.NEEDS_REVIEW);
        assertThat(result.policyLimitWon()).isNull();
        assertThat(result.policyAsOf()).isNull();
        assertThat(result.policyUrl()).isNull();
        assertThat(result.notes()).anyMatch(note -> note.contains("공식 대출 정책값") && note.contains("사용자 가정"))
                .anyMatch(note -> note.contains("원리금 상환액") && note.contains("승인"));
    }

    @Test
    void calculatesServicePlanExampleFromLoanRatio() {
        // 01 서비스 기획서 7-2: 6억, 70%, 연 4%, 계약금 6천만 원
        var result = calculate(600_000_000L, assume(null, "70", "4", 60_000_000L));

        assertThat(result.loanWon()).isEqualTo(420_000_000L);
        assertThat(result.ownFundsWon()).isEqualTo(180_000_000L);
        assertThat(result.additionalOwnFundsWon()).isEqualTo(120_000_000L);
        assertThat(result.monthlyInterestWon()).isEqualTo(1_400_000L);
        assertThat(result.appliedLoanRatioPercent()).isEqualByComparingTo("70");
    }

    @Test
    void truncatesLoanAndRoundsInterestOnce() {
        // 100,000,001원 x 33.33% = 33,330,000.3333원 → 버림 33,330,000원
        var truncated = calculate(100_000_001L, assume(null, "33.33", null, null));
        assertThat(truncated.loanWon()).isEqualTo(33_330_000L);
        assertThat(truncated.ownFundsWon()).isEqualTo(66_670_001L);
        // 999원 x 99.99% = 998.9001원 → 반올림이면 999원이지만 버림이라 998원
        assertThat(calculate(999L, assume(null, "99.99", null, null)).loanWon()).isEqualTo(998L);
        // 600원 x 1% / 12 = 0.5원 → 1원, 599원 x 1% / 12 = 0.499원 → 0원
        assertThat(calculate(PRICE, assume(600L, null, "1", null)).monthlyInterestWon()).isOne();
        assertThat(calculate(PRICE, assume(599L, null, "1", null)).monthlyInterestWon()).isZero();
    }

    /** 대출금과 비율을 함께 보내면 작은 쪽을 쓰고, 그 사실을 안내합니다. */
    @ParameterizedTest
    @CsvSource({
            // 4억 x 50% = 2억. 1억 < 2억이므로 1억
            "100000000, 50, 100000000, false",
            // 4억 x 20% = 8천만. 8천만 < 1억이므로 8천만
            "100000000, 20, 80000000, true"
    })
    void usesSmallerOfLoanAmountAndRatio(long amount, String ratio, long expected, boolean ratioApplied) {
        var result = calculate(PRICE, assume(amount, ratio, null, null));

        assertThat(result.loanWon()).isEqualTo(expected);
        assertThat(result.appliedLoanRatioPercent() != null).isEqualTo(ratioApplied);
        assertThat(result.notes()).anyMatch(note -> note.contains("작은 금액"));
    }

    @Test
    void keepsMissingAssumptionsUnknownInsteadOfZero() {
        var empty = calculate(PRICE, assume(null, null, "6", null));
        assertThat(empty.loanWon()).isNull();
        assertThat(empty.ownFundsWon()).isNull();
        assertThat(empty.additionalOwnFundsWon()).isNull();
        assertThat(empty.monthlyInterestWon()).isNull();
        assertThat(empty.appliedAnnualInterestPercent()).isNull();
        assertThat(empty.contractWon()).isNull();
        assertThat(empty.contractSource()).isEqualTo(FinanceResultContractSource.UNKNOWN);
        assertThat(empty.paymentSchedule()).singleElement().satisfies(row -> {
            assertThat(row.amountWon()).isNull();
            assertThat(row.amountStatus()).isEqualTo(PaymentInstallmentAmountStatus.UNKNOWN);
            assertThat(row.source()).isEqualTo(PaymentInstallmentSource.UNCONFIRMED);
        });

        var withoutRate = calculate(PRICE, assume(200_000_000L, null, null, null));
        assertThat(withoutRate.ownFundsWon()).isEqualTo(200_000_000L);
        assertThat(withoutRate.additionalOwnFundsWon()).isNull();
        assertThat(withoutRate.monthlyInterestWon()).isNull();
    }

    @Test
    void acceptsZeroAndFullPriceBoundaries() {
        var noLoan = calculate(PRICE, assume(null, "0", "0", 0L));
        assertThat(noLoan.loanWon()).isZero();
        assertThat(noLoan.ownFundsWon()).isEqualTo(PRICE);
        assertThat(noLoan.additionalOwnFundsWon()).isEqualTo(PRICE);
        assertThat(noLoan.monthlyInterestWon()).isZero();

        var full = calculate(PRICE, assume(PRICE, "100", "100", PRICE));
        assertThat(full.ownFundsWon()).isZero();
        // max(0, 0 - 4억)
        assertThat(full.additionalOwnFundsWon()).isZero();
        // 4억 x 100% / 12 = 33,333,333.33원
        assertThat(full.monthlyInterestWon()).isEqualTo(33_333_333L);
    }

    /** 소수 자릿수가 극단적인 값도 큰 메모리를 쓰지 않고 0원으로 계산합니다. */
    @Test
    void handlesExtremelySmallPercentages() {
        var result = calculate(PRICE, assume(null, "1E-900000000", null, null));
        assertThat(result.loanWon()).isZero();
        assertThat(calculate(PRICE, assume(PRICE, null, "1E-900000000", null)).monthlyInterestWon()).isZero();
    }

    @Test
    void rejectsUserAmountsAbovePrice() {
        for (var input : List.of(assume(PRICE + 1, null, null, null), assume(null, null, null, PRICE + 1))) {
            assertThatThrownBy(() -> calculate(PRICE, input))
                    .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(400));
        }
    }

    @Test
    void sumsSplitContractAndMatchesCompleteScheduleWithPrice() {
        // 1천만 + 3천만 + 1억2천만 + 1억2천만 + 1억2천만 = 4억
        var schedule = List.of(confirmed(1, PaymentInstallmentStage.CONTRACT, 10_000_000L),
                confirmed(2, PaymentInstallmentStage.CONTRACT, 30_000_000L),
                confirmed(3, PaymentInstallmentStage.INTERIM, 120_000_000L),
                confirmed(4, PaymentInstallmentStage.INTERIM, 120_000_000L),
                confirmed(5, PaymentInstallmentStage.BALANCE, 120_000_000L));
        var result = calculate(HousingType.PRIVATE_APT, PRICE, schedule,
                assume(200_000_000L, null, null, 5_000_000L));

        // 공식 계약금 1천만 + 3천만이 사용자 가정 500만 원보다 우선합니다.
        assertThat(result.contractWon()).isEqualTo(40_000_000L);
        assertThat(result.contractSource()).isEqualTo(FinanceResultContractSource.OFFICIAL_NOTICE);
        assertThat(result.additionalOwnFundsWon()).isEqualTo(160_000_000L);
        assertThat(result.paymentSchedule()).extracting(PaymentInstallment::installmentOrder)
                .containsExactly(1, 2, 3, 4, 5);
        assertThat(result.paymentScheduleMatchesPrice()).isTrue();
    }

    @Test
    void reportsOfficialMismatchWithoutRejectingRequest() {
        // 4천만 + 3억6천1원 = 4억1원. 공식 값의 불일치는 사용자의 입력 오류가 아닙니다.
        var schedule = List.of(confirmed(1, PaymentInstallmentStage.CONTRACT, 40_000_000L),
                confirmed(2, PaymentInstallmentStage.BALANCE, 360_000_001L));

        assertThat(calculate(HousingType.PUBLIC_SALE, PRICE, schedule, NONE).paymentScheduleMatchesPrice()).isFalse();
    }

    @Test
    void doesNotCompareIncompleteSchedules() {
        var contract = confirmed(1, PaymentInstallmentStage.CONTRACT, 40_000_000L);
        var balance = confirmed(2, PaymentInstallmentStage.BALANCE, 360_000_000L);
        for (var schedule : List.of(
                List.of(contract),
                // 1회차만 있고 2회차가 빠진 일정
                List.of(contract, confirmed(3, PaymentInstallmentStage.BALANCE, 360_000_000L)),
                List.of(contract, unknown(2, PaymentInstallmentStage.BALANCE)),
                List.of(confirmed(1, PaymentInstallmentStage.INTERIM, 40_000_000L), balance))) {
            assertThat(calculate(HousingType.PRIVATE_APT, PRICE, schedule, NONE).paymentScheduleMatchesPrice()).isNull();
        }
        assertThat(calculate(HousingType.PRIVATE_APT, null, List.of(contract, balance), NONE)
                .paymentScheduleMatchesPrice()).isNull();
    }

    @Test
    void doesNotPresentPartOfSplitContractAsWholeContract() {
        var first = confirmed(1, PaymentInstallmentStage.CONTRACT, 10_000_000L);
        // 계약금 회차만 저장됐으면 뒤에 분납이 더 있을 수 있습니다.
        for (var schedule : List.of(List.of(first), List.of(first, unknown(2, PaymentInstallmentStage.CONTRACT)),
                List.of(first, confirmed(3, PaymentInstallmentStage.BALANCE, 360_000_000L)))) {
            var unknown = calculate(HousingType.PRIVATE_APT, PRICE, schedule, NONE);
            assertThat(unknown.contractWon()).isNull();
            assertThat(unknown.contractSource()).isEqualTo(FinanceResultContractSource.UNKNOWN);

            var assumed = calculate(HousingType.PRIVATE_APT, PRICE, schedule, assume(null, null, null, 40_000_000L));
            assertThat(assumed.contractWon()).isEqualTo(40_000_000L);
            assertThat(assumed.contractSource()).isEqualTo(FinanceResultContractSource.USER_ASSUMPTION);
        }
    }

    /** 가격을 모르면(원천 0원 포함) 0원으로 보고 계산하지 않습니다. */
    @Test
    void doesNotCalculateWithoutConfirmedPrice() {
        for (Long price : new Long[]{null, 0L}) {
            var result = calculate(price, assume(200_000_000L, "50", "6", 40_000_000L));
            assertThat(result.status()).isEqualTo(FinanceResultStatus.NEEDS_REVIEW);
            assertThat(result.priceWon()).isNull();
            assertThat(result.loanWon()).isNull();
            assertThat(result.ownFundsWon()).isNull();
            assertThat(result.monthlyInterestWon()).isNull();
            assertThat(result.contractWon()).isEqualTo(40_000_000L);
        }
    }

    @ParameterizedTest
    @EnumSource(value = HousingType.class,
            names = {"HAPPY_RENTAL", "NATIONAL_RENTAL", "PURCHASE_RENTAL", "JEONSE_RENTAL"})
    void doesNotApplySaleFormulaToRentals(HousingType type) {
        var result = calculate(type, PRICE, List.of(), assume(PRICE + 1, "70", "6", 40_000_000L));

        assertThat(result.status()).isEqualTo(FinanceResultStatus.RENTAL_PRICE_ONLY);
        assertThat(result.contractSource()).isEqualTo(FinanceResultContractSource.UNKNOWN);
        assertThat(result.notes()).anyMatch(note -> note.contains("보증금") && note.contains("미확인"));
        assertThat(result).usingRecursiveComparison().ignoringFields("status", "contractSource", "notes")
                .isEqualTo(new FinanceResult(null, null, null, null, null, null, null, null, null, null, null, null,
                        null, null, null, null, null, null));
    }

    @ParameterizedTest
    @EnumSource(value = HousingType.class, names = {"OFFICETEL_URBAN", "UNKNOWN"})
    void holdsLoanCalculationWhenSaleIsNotConfirmed(HousingType type) {
        var result = calculate(type, PRICE, List.of(), assume(200_000_000L, "70", "6", null));

        assertThat(result.status()).isEqualTo(FinanceResultStatus.NEEDS_REVIEW);
        assertThat(result.loanWon()).isNull();
        assertThat(result.ownFundsWon()).isNull();
        assertThat(result.monthlyInterestWon()).isNull();
        assertThat(result.notes()).anyMatch(note -> note.contains("분양인지"));
    }

    /** 대체된 이전 공고는 막지 않고 안내만 더합니다. 금액을 내지 않는 결과에는 금액 기준을 말하지 않습니다. */
    @ParameterizedTest
    @EnumSource(HousingType.class)
    void explainsSupersededNoticeWithoutChangingAmounts(HousingType type) {
        var input = assume(200_000_000L, null, "6", 40_000_000L);
        var current = calculate(type, PRICE, List.of(), input, false);
        var superseded = calculate(type, PRICE, List.of(), input, true);

        assertThat(current.notes()).noneMatch(note -> note.contains("대체된 이전 공고"));
        assertThat(superseded.notes()).filteredOn(note -> note.contains("대체된 이전 공고")).singleElement()
                .satisfies(note -> assertThat(note.contains("정정 전 공고 기준"))
                        .isEqualTo(superseded.status() != FinanceResultStatus.RENTAL_PRICE_ONLY));
        assertThat(superseded).usingRecursiveComparison().ignoringFields("notes").isEqualTo(current);
    }

    @Test
    void doesNotMentionAmountsWhenSupersededNoticeHasNone() {
        assertThat(calculate(HousingType.PRIVATE_APT, null, List.of(), NONE, true).notes())
                .anyMatch(note -> note.contains("대체된 이전 공고"))
                .noneMatch(note -> note.contains("정정 전 공고 기준"));
    }

    /** 추가 자금이 0원이어도 계약금은 먼저 내야 하므로, 계약금이 자기자금보다 클 때만 따로 안내합니다. */
    @ParameterizedTest
    @CsvSource({
            // 자기자금 4억 - 3억6천만 = 4천만
            "360000000, 40000001, true",
            "360000000, 40000000, false",
            "360000000, 39999999, false",
            // 자기자금 4억 - 4억 = 0원
            "400000000, 400000000, true",
            "400000000, 0, false",
            "360000000, , false",
            ", 40000001, false"
    })
    void warnsOnlyWhenContractExceedsOwnFunds(Long loan, Long contract, boolean warned) {
        var result = calculate(PRICE, assume(loan, null, null, contract));

        assertThat(result.notes().stream().anyMatch(note -> note.contains("계약금이 자기자금보다"))).isEqualTo(warned);
    }

    @Test
    void explainsOnlyWhenOfficialContractReplacesUserInput() {
        var complete = List.of(confirmed(1, PaymentInstallmentStage.CONTRACT, 40_000_000L),
                confirmed(2, PaymentInstallmentStage.BALANCE, 360_000_000L));
        var input = assume(null, null, null, 5_000_000L);

        assertThat(calculate(HousingType.PRIVATE_APT, PRICE, complete, input).notes())
                .anyMatch(note -> note.contains("입력한 계약금 대신"));
        assertThat(calculate(HousingType.PRIVATE_APT, PRICE, complete, NONE).notes())
                .noneMatch(note -> note.contains("입력한 계약금 대신"));
        assertThat(calculate(PRICE, input).notes()).noneMatch(note -> note.contains("입력한 계약금 대신"));
    }

    private static FinanceResult calculate(Long price, FinanceAssumptions input) {
        return calculate(HousingType.PRIVATE_APT, price, List.of(), input);
    }

    private static FinanceResult calculate(HousingType type, Long price, List<OfficialPayment> schedule,
                                           FinanceAssumptions input) {
        return calculate(type, price, schedule, input, false);
    }

    private static FinanceResult calculate(HousingType type, Long price, List<OfficialPayment> schedule,
                                           FinanceAssumptions input, boolean superseded) {
        return FinanceCalculator.calculate(new Evidence(new ModelPrice(1, 2, 3, price, type, superseded), schedule), input);
    }

    private static FinanceAssumptions assume(Long loan, String ratio, String interest, Long contract) {
        return new FinanceAssumptions(loan, ratio == null ? null : new BigDecimal(ratio),
                interest == null ? null : new BigDecimal(interest), contract);
    }

    private static OfficialPayment confirmed(int order, PaymentInstallmentStage stage, long amount) {
        return official(order, stage, amount, PaymentInstallmentAmountStatus.CONFIRMED);
    }

    private static OfficialPayment unknown(int order, PaymentInstallmentStage stage) {
        return official(order, stage, null, PaymentInstallmentAmountStatus.UNKNOWN);
    }

    private static OfficialPayment official(int order, PaymentInstallmentStage stage, Long amount,
                                            PaymentInstallmentAmountStatus status) {
        return new OfficialPayment(new PaymentInstallment(order, stage, null, null, amount, status, null, null,
                PaymentInstallmentDueDateStatus.UNKNOWN, PaymentInstallmentSource.OFFICIAL_NOTICE,
                PaymentInstallmentDataOrigin.MANUAL_CURATED), null);
    }
}
