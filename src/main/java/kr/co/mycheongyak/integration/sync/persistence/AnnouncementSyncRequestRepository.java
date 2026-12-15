package kr.co.mycheongyak.integration.sync.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;

/** 수동 수집 요청의 등록 및 상태 전이를 지원합니다. */
public interface AnnouncementSyncRequestRepository extends Repository<AnnouncementSyncRequest, Long> {
    Optional<AnnouncementSyncRequest> findById(long id);

    /** 진행 중인 같은 원천 요청이 있으면 빈 결과를 반환합니다. */
    @Query(value = """
            insert into announcement_sync_request (source, requested_by, status, requested_at)
            values (:#{#source.name()}, :requester, 'QUEUED', :at)
            on conflict (source) where status in ('QUEUED', 'RUNNING') do nothing returning id
            """, nativeQuery = true)
    Optional<Long> enqueue(@Param("source") AnnouncementSyncRequest.Source source, @Param("requester") long requester,
                           @Param("at") OffsetDateTime at);
}
