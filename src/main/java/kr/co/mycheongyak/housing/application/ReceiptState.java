package kr.co.mycheongyak.housing.application;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Set;

/**
 * 공고의 접수 상태를 정하는 단일 규칙입니다. 추천과 지역별 집계가 함께 씁니다.
 *
 * <p>모든 접수가 끝났으면 마감, 여러 접수 중 하나라도 열려 있으면 접수 중, 아니면 남은 시작일이 있을 때 접수 예정입니다.
 * 확인된 날짜만으로 정할 수 없으면 미확인입니다.
 */
public enum ReceiptState {
    OPEN, UPCOMING, CLOSED, UNKNOWN;

    private static final Set<String> RECEIPT_TYPES =
            Set.of("RECEIPT", "SPECIAL_RECEIPT", "PRIORITY_1_RECEIPT", "PRIORITY_2_RECEIPT");

    public static boolean isReceipt(String eventType) {
        return RECEIPT_TYPES.contains(eventType);
    }

    /** @param receipts 접수 일정만 넘깁니다. 당첨·계약 일정은 {@link #isReceipt}로 먼저 거릅니다. */
    public static ReceiptState of(Collection<Period> receipts, LocalDate today) {
        if (closed(receipts, today)) {
            return CLOSED;
        }
        if (receipts.stream().anyMatch(period -> period.startsOn() != null && !period.startsOn().isAfter(today)
                && period.endsOn() != null && !period.endsOn().isBefore(today))) {
            return OPEN;
        }
        return receipts.stream().anyMatch(period -> period.startsOn() != null && period.startsOn().isAfter(today))
                ? UPCOMING : UNKNOWN;
    }

    private static boolean closed(Collection<Period> receipts, LocalDate today) {
        return !receipts.isEmpty()
                && receipts.stream().allMatch(period -> period.endsOn() != null && period.endsOn().isBefore(today));
    }

    public record Period(LocalDate startsOn, LocalDate endsOn) { }
}
