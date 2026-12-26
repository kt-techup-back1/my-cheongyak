package kr.co.mycheongyak.integration.sync.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 관리자 수집 요청의 대기·처리 상태를 저장합니다. 원천별 실행 충돌은 DB 고유 인덱스가 제어합니다. */
@Entity
@Table(name = "announcement_sync_request")
public class AnnouncementSyncRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Enumerated(EnumType.STRING)
    private Source source;
    private Long requestedBy;
    @Enumerated(EnumType.STRING)
    private Status status;
    private OffsetDateTime requestedAt;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
    private Long importBatchId;

    protected AnnouncementSyncRequest() {
    }

    public long id() {
        return id;
    }

    public Source source() {
        return source;
    }

    public Status status() {
        return status;
    }

    public enum Source {
        APPLYHOME, MYHOME, LH, LH_PRESUBSCRIPTION
    }

    public enum Status {
        QUEUED, RUNNING, COMPLETED, FAILED
    }
}
