package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.application.ReceiptState.Period;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReceiptStateTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 28);

    @Test
    void isOpenOnFirstAndLastDay() {
        assertThat(state(new Period(TODAY, TODAY.plusDays(1)))).isEqualTo(ReceiptState.OPEN);
        assertThat(state(new Period(TODAY.minusDays(1), TODAY))).isEqualTo(ReceiptState.OPEN);
    }

    @Test
    void isClosedOnlyWhenEveryReceiptEnded() {
        var ended = new Period(TODAY.minusDays(2), TODAY.minusDays(1));
        assertThat(state(ended)).isEqualTo(ReceiptState.CLOSED);
        assertThat(state(ended, new Period(TODAY.plusDays(1), TODAY.plusDays(1)))).isEqualTo(ReceiptState.UPCOMING);
        assertThat(state(ended, new Period(TODAY.minusDays(2), null))).isEqualTo(ReceiptState.UNKNOWN);
    }

    @Test
    void isUnknownWithoutReceipts() {
        assertThat(state()).isEqualTo(ReceiptState.UNKNOWN);
    }

    @Test
    void recognizesOnlyReceiptEventTypes() {
        assertThat(List.of("RECEIPT", "SPECIAL_RECEIPT", "PRIORITY_1_RECEIPT", "PRIORITY_2_RECEIPT"))
                .allMatch(ReceiptState::isReceipt);
        assertThat(List.of("WINNER", "CONTRACT")).noneMatch(ReceiptState::isReceipt);
    }

    private static ReceiptState state(Period... receipts) {
        return ReceiptState.of(List.of(receipts), TODAY);
    }
}
