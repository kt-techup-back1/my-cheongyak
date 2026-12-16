package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * {@code announcement_import_batch} 테이블: 수집 실행 1회의 범위와 완전성 증거를 남깁니다(ERD 2·4절).
 * 한 번 기록한 증거는 바꾸지 않으므로 변경 메서드가 없습니다.
 */
@Entity
@Table(name = "announcement_import_batch")
public class AnnouncementImportBatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String source;
    /** 원천·엔드포인트·필터·정렬을 정규화한 값. 같은 키끼리만 누락을 비교합니다. */
    private String scopeKey;
    /** 실행 당시의 절대 날짜 범위와 필터 값. */
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> queryScope;
    private OffsetDateTime observedAt;
    private String outcome;
    private int receivedRowCount;
    private int distinctSourceKeyCount;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Map<String, Object>> pageEvidence;
    private Integer expectedRowCount;
    private String countBasis;
    private Long syncRequestId;
    private String syncStage;

    protected AnnouncementImportBatch() { }

    public AnnouncementImportBatch(String source, String scopeKey, Map<String, Object> queryScope,
                                   OffsetDateTime observedAt, String outcome, Counts counts,
                                   List<Map<String, Object>> pageEvidence) {
        this(source, scopeKey, queryScope, observedAt, outcome, counts, pageEvidence, null, null);
    }

    public AnnouncementImportBatch(String source, String scopeKey, Map<String, Object> queryScope,
                                   OffsetDateTime observedAt, String outcome, Counts counts,
                                   List<Map<String, Object>> pageEvidence, Long syncRequestId, String syncStage) {
        this.syncRequestId = syncRequestId;
        this.syncStage = syncStage;
        this.source = source;
        this.scopeKey = scopeKey;
        this.queryScope = queryScope;
        this.observedAt = observedAt;
        this.outcome = outcome;
        this.receivedRowCount = counts.received();
        this.distinctSourceKeyCount = counts.distinctKeys();
        this.expectedRowCount = counts.expected();
        this.countBasis = counts.basis();
        this.pageEvidence = pageEvidence;
    }

    /** 수집 건수 근거. 기대 건수를 확인하지 못하면 expected와 basis는 null입니다. */
    public record Counts(int received, int distinctKeys, Integer expected, String basis) { }

    public Long id() {
        return id;
    }
}
