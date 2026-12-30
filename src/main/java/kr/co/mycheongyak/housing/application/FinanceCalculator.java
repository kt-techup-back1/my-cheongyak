package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.FinanceEvidenceReader.Evidence;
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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 공고에서 확인한 값과 사용자 가정으로 필요 자금을 계산합니다(04 기능 정의서 3-4).
 *
 * <p>DB와 HTTP를 쓰지 않는 순수 계산이며 {@link HousingMvpService}가 호출합니다. 확인하지 못한 값은 0원으로 보지 않고
 * null로 둡니다. 예를 들어 분양가 4억 원, 대출 2억 원, 연 6%이면 자기자금 2억 원, 월 단순 이자 100만 원입니다.
 * 비율로 구한 대출금은 원 미만을 버리고, 이자는 마지막에 한 번만 원 단위로 반올림합니다.
 *
 * <p>공고에 어떤 공식 대출 정책을 적용할지 정한 기준이 없어 정책값은 항상 미확인이고, 분양 결과는 NEEDS_REVIEW입니다.
 */
final class FinanceCalculator {
    private static final BigDecimal PERCENT = BigDecimal.valueOf(100);
    /** 연이율(%)을 월 단위 소수로 바꾸는 나눗수입니다(100 x 12개월). */
    private static final BigDecimal PERCENT_MONTHS = BigDecimal.valueOf(1200);
    private static final BigDecimal HALF = new BigDecimal("0.5");

    private static final String SUPERSEDED = "정정공고로 대체된 이전 공고입니다. 최신 공고를 확인해 주세요.";

    private FinanceCalculator() {
    }

    static FinanceResult calculate(Evidence evidence, FinanceAssumptions input) {
        return switch (evidence.price().housingType()) {
            case HAPPY_RENTAL, NATIONAL_RENTAL, PURCHASE_RENTAL, JEONSE_RENTAL -> rental(evidence.price().superseded());
            case PRIVATE_APT, PUBLIC_SALE -> estimate(evidence, input, true);
            case OFFICETEL_URBAN, UNKNOWN -> estimate(evidence, input, false);
        };
    }

    private static FinanceResult rental(boolean superseded) {
        var notes = new ArrayList<String>();
        if (superseded) {
            notes.add(SUPERSEDED);
        }
        notes.add("임대 공고의 보증금과 월세는 미확인입니다. 공고 원문에서 확인해 주세요.");
        notes.add("임대에는 분양가 기준 대출 계산을 적용하지 않습니다.");
        return new FinanceResult(FinanceResultStatus.RENTAL_PRICE_ONLY, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null,
                List.copyOf(notes), FinanceResultContractSource.UNKNOWN);
    }

    private static FinanceResult estimate(Evidence evidence, FinanceAssumptions input, boolean sale) {
        // 원천의 0원은 실제 0원이 아니라 미확인 금액입니다(07 구현 명세 5절).
        Long source = evidence.price().priceWon();
        Long price = source == null || source <= 0 ? null : source;
        if (sale && price != null && (exceeds(input.assumedLoanWon(), price) || exceeds(input.assumedContractWon(), price))) {
            throw ApiException.invalidRequest();
        }

        var notes = new ArrayList<String>();
        var official = evidence.installments().stream().map(FinanceEvidenceReader.OfficialPayment::installment).toList();
        Long officialContract = officialContract(official);
        Long contract = officialContract != null ? officialContract : input.assumedContractWon();
        var contractSource = FinanceResultContractSource.UNKNOWN;
        if (officialContract != null) {
            contractSource = FinanceResultContractSource.OFFICIAL_NOTICE;
        } else if (contract != null) {
            contractSource = FinanceResultContractSource.USER_ASSUMPTION;
        }
        if (evidence.price().superseded()) {
            boolean hasOfficialAmounts = price != null || official.stream().anyMatch(row -> row.amountWon() != null);
            notes.add(hasOfficialAmounts ? SUPERSEDED + " 공고에서 가져온 금액은 정정 전 공고 기준입니다." : SUPERSEDED);
        }
        if (officialContract != null && input.assumedContractWon() != null) {
            notes.add("입력한 계약금 대신 공고에서 확인한 공식 계약금을 적용했습니다.");
        }
        if (official.isEmpty()) {
            notes.add("현재 공고 기준으로 확인된 납부 일정이 없습니다. 공고가 정정됐을 수 있으니 원문에서 금액과 날짜를 다시 확인해 주세요.");
        }

        Loan loan = null;
        if (price == null) {
            notes.add("분양가가 미확인이라 대출금과 자기자금을 계산하지 않았습니다.");
        } else if (!sale) {
            notes.add("분양인지 임대인지 확인되지 않아 대출금과 자기자금을 계산하지 않았습니다. 표시한 가격의 의미를 공고 원문에서 확인해 주세요.");
        } else {
            notes.add("분양가는 이 주택형의 최고 분양가입니다. 동·층에 따라 실제 금액이 다를 수 있습니다.");
            loan = loan(price, input, notes);
        }
        Long loanWon = loan == null ? null : loan.won();
        Long ownFunds = loan == null ? null : Long.valueOf(price - loan.won());
        Long additional = ownFunds == null || contract == null ? null : Long.valueOf(Math.max(0, ownFunds - contract));
        if (ownFunds != null && contract != null && contract > ownFunds) {
            notes.add("계약금이 자기자금보다 큽니다. 추가 자기자금이 0원이어도 계약금을 낼 때 필요한 자금은 따로 준비해야 합니다.");
        }
        BigDecimal rate = loan == null ? null : input.annualInterestPercent();
        Long interest = rate == null ? null
                : Long.valueOf(won(BigDecimal.valueOf(loan.won()).multiply(rate), PERCENT_MONTHS, RoundingMode.HALF_UP));

        return new FinanceResult(FinanceResultStatus.NEEDS_REVIEW, price, contract,
                official.isEmpty() ? List.of(unofficialContract(input.assumedContractWon())) : official,
                sale ? matchesPrice(official, price) : null, loanWon, ownFunds, additional, interest, null, null,
                loan == null ? null : loan.ratioPercent(), null, rate, null, null, List.copyOf(notes), contractSource);
    }

    /** 대출금과 비율을 함께 받으면 둘 중 작은 금액을 씁니다. 가정이 없으면 0원이 아니라 null입니다. */
    private static Loan loan(long price, FinanceAssumptions input, List<String> notes) {
        Long amount = input.assumedLoanWon();
        BigDecimal ratio = input.loanRatioPercent();
        if (amount == null && ratio == null) {
            notes.add("공식 대출 정책값이 미확인입니다. 대출 금액이나 비율을 입력하면 사용자 가정으로 계산합니다.");
            return null;
        }
        notes.add("공식 대출 정책값이 미확인이라 사용자 가정으로 계산했습니다.");
        notes.add("월 이자는 단순 이자이며 실제 원리금 상환액이 아닙니다. 대출 승인과 세금·부대비용은 포함하거나 보장하지 않습니다.");
        if (ratio == null) {
            return new Loan(amount, null);
        }
        long byRatio = won(BigDecimal.valueOf(price).multiply(ratio), PERCENT, RoundingMode.FLOOR);
        if (amount == null) {
            return new Loan(byRatio, ratio);
        }
        notes.add("입력한 대출 금액과 대출 비율로 구한 금액 중 작은 금액을 적용했습니다.");
        return amount < byRatio ? new Loan(amount, null) : new Loan(byRatio, ratio);
    }

    /** 0.5원 미만은 먼저 0원으로 정해, 소수 자릿수가 극단적인 입력에서 큰 수를 만드는 나눗셈을 피합니다. */
    private static long won(BigDecimal numerator, BigDecimal divisor, RoundingMode rounding) {
        return numerator.compareTo(divisor.multiply(HALF)) < 0 ? 0
                : numerator.divide(divisor, 0, rounding).longValueExact();
    }

    /**
     * 앞 회차부터 빠짐없이 확인된 계약금만 합합니다. 분납 일부가 빠졌거나 미확인이면 null입니다.
     * 중도금이나 잔금 회차가 이어지지 않으면 뒤에 분납이 더 있을 수 있어 역시 null입니다.
     */
    private static Long officialContract(List<PaymentInstallment> schedule) {
        long sum = 0;
        int count = 0;
        for (var row : schedule) {
            if (row.installmentOrder() != count + 1) {
                return null;
            }
            if (row.stage() != PaymentInstallmentStage.CONTRACT) {
                return count == 0 ? null : sum;
            }
            if (row.amountStatus() != PaymentInstallmentAmountStatus.CONFIRMED) {
                return null;
            }
            sum = Math.addExact(sum, row.amountWon());
            count++;
        }
        return null;
    }

    /** 계약금부터 잔금까지 회차가 이어지고 금액이 모두 확인된 일정만 분양가와 대조합니다. */
    private static Boolean matchesPrice(List<PaymentInstallment> schedule, Long price) {
        if (price == null || schedule.isEmpty() || schedule.getFirst().stage() != PaymentInstallmentStage.CONTRACT
                || schedule.getLast().stage() != PaymentInstallmentStage.BALANCE) {
            return null;
        }
        long sum = 0;
        int order = 1;
        for (var row : schedule) {
            if (row.installmentOrder() != order || row.amountStatus() != PaymentInstallmentAmountStatus.CONFIRMED) {
                return null;
            }
            sum = Math.addExact(sum, row.amountWon());
            order++;
        }
        return sum == price;
    }

    private static PaymentInstallment unofficialContract(Long assumed) {
        boolean unknown = assumed == null;
        return new PaymentInstallment(1, PaymentInstallmentStage.CONTRACT, null, null, assumed,
                unknown ? PaymentInstallmentAmountStatus.UNKNOWN : PaymentInstallmentAmountStatus.ASSUMED, null, null,
                PaymentInstallmentDueDateStatus.UNKNOWN,
                unknown ? PaymentInstallmentSource.UNCONFIRMED : PaymentInstallmentSource.USER_ASSUMPTION,
                unknown ? PaymentInstallmentDataOrigin.UNKNOWN : PaymentInstallmentDataOrigin.USER_ASSUMPTION);
    }

    private static boolean exceeds(Long amount, long price) {
        return amount != null && amount > price;
    }

    /** 적용한 대출금입니다. 비율이 아닌 금액 가정을 적용했으면 비율은 null입니다. */
    private record Loan(long won, BigDecimal ratioPercent) {
    }
}
