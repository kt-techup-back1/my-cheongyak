package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class AnnouncementImportService {
    /**
     * TODO [수집 2] 정규화 데이터를 공고 단위 트랜잭션으로 저장하고 원천 키·일정 ID를 유지한다.
     * TODO [수집 3] COMPLETE 증거와 범위가 확인된 누락만 반영하고 검토된 전체 취소만 처리한다.
     * 구현 시 신규 작성할 AnnouncementSyncTest에서 fixtures/s06.json 입력을 적용해 ID·revision·상태·lastSeenAt을 비교한다.
     */
    public SyncResult apply(AnnouncementBatch batch) {
        throw ApiException.notImplemented();
    }

    public record AnnouncementBatch(String source, Scope scope, Instant observedAt, Evidence evidence,
                                    List<Notice> announcements, List<Cancellation> cancellations) {
        public AnnouncementBatch {
            announcements = List.copyOf(announcements);
            cancellations = List.copyOf(cancellations);
        }
    }

    public record Scope(String key, LocalDate from, LocalDate to, Set<String> regions) {
        public Scope {
            regions = Set.copyOf(regions);
        }
    }

    public record Evidence(Outcome outcome, int receivedRows, int distinctKeys, Integer expectedRows,
                           String countBasis, List<PageEvidence> pages) {
        public Evidence {
            pages = List.copyOf(pages);
        }
    }

    public enum Outcome { COMPLETE, PARTIAL, FAILED }

    public record PageEvidence(int page, int receivedRows, boolean succeeded) { }

    public record SourceKey(String houseManageNo, String noticeNo) { }

    public record Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                         String sourceAddress, String housingClassification, List<Model> models,
                         List<ScheduleSlot> schedules) { }

    public record Model(String modelNo, String name, Map<String, Integer> sourceSupplyCounts) { }

    public record ScheduleSlot(String key, String supplyType, String type, String area,
                               LocalDate startsOn, LocalDate endsOn) { }

    public record Cancellation(SourceKey key, String officialUrl, LocalDate publishedOn, Instant verifiedAt,
                               boolean entireNotice) { }

    public record SyncResult(int inserted, int revised, int unchanged, int missing, int canceled) { }
}
