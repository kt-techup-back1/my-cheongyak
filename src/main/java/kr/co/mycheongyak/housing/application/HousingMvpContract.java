package kr.co.mycheongyak.housing.application;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/** MVP OpenAPI에 정의된 요청·응답 계약입니다. */
public final class HousingMvpContract {
    private HousingMvpContract() {
    }

    public record MapPins(
            List<MapPin> items,
            Boolean truncated) {
    }

    public record MapPin(
            String announcementId,
            String complexId,
            Point point) {
    }

    public record Point(
            BigDecimal longitude,
            BigDecimal latitude) {
    }

    public record FinanceAssumptions(
            Long assumedLoanWon,
            BigDecimal loanRatioPercent,
            BigDecimal annualInterestPercent,
            Long assumedContractWon) {
    }

    public record FinanceResult(
            FinanceResultStatus status,
            Long priceWon,
            Long contractWon,
            List<PaymentInstallment> paymentSchedule,
            Boolean paymentScheduleMatchesPrice,
            Long loanWon,
            Long ownFundsWon,
            Long additionalOwnFundsWon,
            Long monthlyInterestWon,
            Long depositWon,
            Long monthlyRentWon,
            BigDecimal appliedLoanRatioPercent,
            Long policyLimitWon,
            BigDecimal appliedAnnualInterestPercent,
            LocalDate policyAsOf,
            URI policyUrl,
            List<String> notes,
            FinanceResultContractSource contractSource) {
    }

    public enum FinanceResultStatus {
        ESTIMATED,
        NEEDS_REVIEW,
        RENTAL_PRICE_ONLY
    }

    public record PaymentInstallment(
            Integer installmentOrder,
            PaymentInstallmentStage stage,
            String label,
            BigDecimal ratioPercent,
            Long amountWon,
            PaymentInstallmentAmountStatus amountStatus,
            LocalDate dueDate,
            String dueConditionText,
            PaymentInstallmentDueDateStatus dueDateStatus,
            PaymentInstallmentSource source,
            PaymentInstallmentDataOrigin dataOrigin) {
    }

    public enum PaymentInstallmentStage {
        CONTRACT,
        INTERIM,
        BALANCE
    }

    public enum PaymentInstallmentAmountStatus {
        CONFIRMED,
        ASSUMED,
        UNKNOWN
    }

    public enum PaymentInstallmentDueDateStatus {
        CONFIRMED,
        ASSUMED,
        UNKNOWN
    }

    public enum PaymentInstallmentSource {
        OFFICIAL_NOTICE,
        USER_ASSUMPTION,
        UNCONFIRMED
    }

    public enum PaymentInstallmentDataOrigin {
        API_CONFIRMED,
        MANUAL_CURATED,
        ATTACHMENT_PARSED,
        USER_ASSUMPTION,
        UNKNOWN
    }

    public enum FinanceResultContractSource {
        OFFICIAL_NOTICE,
        USER_ASSUMPTION,
        UNKNOWN
    }
}
