package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository.VisibleScheduleRow;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 목록과 같은 공개 조건의 공고를 지역·접수 상태별로 셉니다(#419).
 *
 * <p>접수 상태 규칙을 SQL에 복제하지 않으려고 상태 계산에 필요한 열만 한 번에 읽어 {@link ReceiptState}로 정합니다.
 */
@Service
public class AnnouncementMapSummaryService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 마감 알림의 첫 시점(3일 전)에 맞춥니다. */
    private static final int CLOSING_WITHIN_DAYS = 3;
    private static final List<String> REGIONS = List.of("SEOUL", "GYEONGGI");

    private final AnnouncementRepository repository;
    private final Clock clock;

    AnnouncementMapSummaryService(AnnouncementRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public AnnouncementMapSummary summarize() {
        var today = LocalDate.now(clock.withZone(SEOUL));
        var notices = repository.findVisibleSchedules(null).stream()
                .collect(Collectors.groupingBy(VisibleScheduleRow::getAnnouncementId));
        return new AnnouncementMapSummary(today, CLOSING_WITHIN_DAYS, REGIONS.stream()
                .map(region -> count(region, notices.values().stream()
                        .filter(rows -> region.equals(rows.getFirst().getRegion())).toList(), today))
                .toList());
    }

    private static AnnouncementMapSummary.Region count(String region, List<List<VisibleScheduleRow>> notices,
                                                       LocalDate today) {
        int open = 0;
        int upcoming = 0;
        int closingSoon = 0;
        int unknown = 0;
        for (var rows : notices) {
            // 일정이 없는 공고도 LEFT JOIN으로 한 행이 오며 유형이 비어 있습니다.
            var receipts = rows.stream()
                    .filter(row -> row.getEventType() != null && ReceiptState.isReceipt(row.getEventType()))
                    .map(row -> new ReceiptState.Period(row.getStartsOn(), row.getEndsOn())).toList();
            switch (ReceiptState.of(receipts, today)) {
                case OPEN -> {
                    open++;
                    if (endsWithin(receipts, today.plusDays(CLOSING_WITHIN_DAYS))) {
                        closingSoon++;
                    }
                }
                case UPCOMING -> upcoming++;
                case UNKNOWN -> unknown++;
                case CLOSED -> { }
            }
        }
        return new AnnouncementMapSummary.Region(region, open, upcoming, closingSoon, unknown);
    }

    /** 마지막 접수 종료일을 모르는 일정이 있으면 마감이 가깝다고 말하지 않습니다. */
    private static boolean endsWithin(List<ReceiptState.Period> receipts, LocalDate limit) {
        return receipts.stream().map(ReceiptState.Period::endsOn)
                .allMatch(endsOn -> Objects.nonNull(endsOn) && !endsOn.isAfter(limit));
    }
}
