package kr.co.mycheongyak.integration.sync.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** 수동 수집 요청의 등록 및 상태 전이를 지원합니다. */
public interface AnnouncementSyncRequestRepository extends Repository<AnnouncementSyncRequest, Long> {
    Optional<AnnouncementSyncRequest> findById(long id);

    @Query("""
            select r from AnnouncementSyncRequest r where r.status = 'QUEUED'
            order by r.requestedAt, r.id
            """)
    List<AnnouncementSyncRequest> findQueued(Pageable page);

    @Query("""
            select r.id from AnnouncementSyncRequest r where r.status = 'RUNNING' and r.startedAt <= :cutoff
            order by r.startedAt, r.id
            """)
    List<Long> findLongRunning(@Param("cutoff") OffsetDateTime cutoff, Pageable page);

    /** 기동 시 정리 전용입니다. 기동 시각과 같은 시각에 시작한 정상 요청까지 실패로 바꾸지 않도록 시작 시각이 cutoff보다 작은 행만 조회합니다. */
    @Query("""
            select r.id from AnnouncementSyncRequest r where r.status = 'RUNNING' and r.startedAt < :cutoff
            order by r.startedAt, r.id
            """)
    List<Long> findRunningStartedBefore(@Param("cutoff") OffsetDateTime cutoff, Pageable page);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            update announcement_sync_request set status = 'RUNNING', started_at = :at, execution_token = :token
            where id = :id and status = 'QUEUED' and requested_at <= :at
            """, nativeQuery = true)
    int start(@Param("id") long id, @Param("at") OffsetDateTime at, @Param("token") UUID token);

    @Modifying
    @Query(value = """
            insert into announcement_sync_stage (sync_request_id, stage) values (:id, :stage)
            """, nativeQuery = true)
    void addStage(@Param("id") long id, @Param("stage") String stage);

    @Query(value = """
            select s.stage as stage, s.write_token is not null as started, b.outcome as outcome
            from announcement_sync_stage s
            left join announcement_import_batch b on b.sync_request_id = s.sync_request_id and b.sync_stage = s.stage
            where s.sync_request_id = :id
            """, nativeQuery = true)
    List<StageEvidence> findStageEvidence(@Param("id") long id);

    interface StageEvidence {
        String getStage();

        boolean getStarted();

        String getOutcome();
    }

    /** 실행권과 배치 쓰기는 동일 요청 행을 잠가 종료와 직렬화합니다. */
    @Query(value = """
            select id from announcement_sync_request
            where id = :id and status = 'RUNNING' and execution_token = :token and started_at <= :at
            for update
            """, nativeQuery = true)
    Optional<Long> lockRunning(@Param("id") long id, @Param("token") UUID token, @Param("at") OffsetDateTime at);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            update announcement_sync_request set status = :status, finished_at = :at, execution_token = null
            where id = :id and status = 'RUNNING' and execution_token = :token
            """, nativeQuery = true)
    int finish(@Param("id") long id, @Param("token") UUID token, @Param("status") String status,
               @Param("at") OffsetDateTime at);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            update announcement_sync_request set status = 'FAILED', finished_at = :at, execution_token = null
            where id = :id and status = 'RUNNING' and started_at <= :at
            """, nativeQuery = true)
    int fail(@Param("id") long id, @Param("at") OffsetDateTime at);

    /**
     * 진행 중인 같은 원천 요청이 있으면 빈 결과를 반환합니다. MYHOME과 LH를 같은 원천으로 보는 기준은
     * 부분 유니크 인덱스(V8)에만 두고, 여기서는 인덱스 식을 반복하지 않습니다.
     */
    @Query(value = """
            insert into announcement_sync_request (source, requested_by, status, requested_at)
            values (:#{#source.name()}, :requester, 'QUEUED', :at)
            on conflict do nothing returning id
            """, nativeQuery = true)
    Optional<Long> enqueue(@Param("source") AnnouncementSyncRequest.Source source, @Param("requester") long requester,
                           @Param("at") OffsetDateTime at);
}
