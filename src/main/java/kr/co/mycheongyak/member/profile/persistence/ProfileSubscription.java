package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.time.LocalDate;

/** 본인과 배우자에서 사용하는 청약통장 사실입니다. 무응답과 없음(NONE)을 구분합니다. */
@Embeddable
public record ProfileSubscription(
        Boolean accountHasAccount,
        @Enumerated(EnumType.STRING) AccountType accountType,
        LocalDate accountQualifyingJoinedOn,
        Long accountRecognizedAmountWon,
        LocalDate accountOpenedOn,
        Integer accountRecognizedPaymentCount,
        Long accountRecognizedPaymentWon,
        Long accountDepositWon,
        Boolean accountWasUsedForWinning) {
    public enum AccountType {
        HOUSING_SUBSCRIPTION_SAVINGS, SUBSCRIPTION_DEPOSIT, SUBSCRIPTION_INSTALLMENT, NONE
    }
}
