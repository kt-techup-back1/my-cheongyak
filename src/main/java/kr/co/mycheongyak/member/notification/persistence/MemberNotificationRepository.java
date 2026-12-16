package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** 회원 소유 알림의 저장과 읽음 처리를 원자적으로 실행합니다. */
public interface MemberNotificationRepository extends Repository<MemberNotification, Long> {
    List<MemberNotification> findByMemberIdOrderByCreatedAtDescIdDesc(long memberId, Pageable page);

    boolean existsByIdAndMemberId(long notificationId, long memberId);

    Optional<MemberNotification> findByMemberIdAndCorrectionIncidentKey(long memberId, String correctionIncidentKey);

    /** 이전에 읽은 시각을 보존합니다. 회원의 알림이 없으면 0행을 반환합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update MemberNotification n set n.readAt = coalesce(n.readAt, :at)
            where n.memberId = :memberId and n.id = :notificationId
            """)
    int markRead(@Param("memberId") long memberId, @Param("notificationId") long notificationId,
                 @Param("at") OffsetDateTime at);

    /** 정정 이외의 알림을 이벤트 키로 멱등 저장합니다. 정정에는 사건 식별 키가 필요합니다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into notification (member_id, announcement_id, type, event_key, schedule_changed,
                change_categories, change_summary, created_at)
            values (:memberId, :announcementId, :#{#type.name()}, :eventKey, :scheduleChanged, :categories, :summary, :at)
            on conflict (member_id, announcement_id, type, event_key) where type <> 'CORRECTED' do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
                       @Param("type") MemberNotification.Type type, @Param("eventKey") String eventKey,
                       @Param("scheduleChanged") boolean scheduleChanged, @Param("categories") String[] categories,
                       @Param("summary") String summary, @Param("at") OffsetDateTime at);

    /** 정정 알림은 확정된 공통 사건 키로 한 행만 삽입합니다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into notification (member_id, announcement_id, type, event_key, correction_incident_key,
                schedule_changed, change_categories, change_summary, created_at)
            values (:memberId, :announcementId, 'CORRECTED', :eventKey, :incidentKey,
                :scheduleChanged, :categories, :summary, :at)
            on conflict (member_id, correction_incident_key) where type = 'CORRECTED' do nothing
            """, nativeQuery = true)
    int insertCorrectionIfAbsent(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
                                 @Param("eventKey") String eventKey, @Param("incidentKey") String incidentKey,
                                 @Param("scheduleChanged") boolean scheduleChanged, @Param("categories") String[] categories,
                                 @Param("summary") String summary, @Param("at") OffsetDateTime at);

    /** 같은 사건의 개정 키를 계보 키로 승격하며 알림 ID와 발송·읽음 상태를 보존합니다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update notification
            set event_key = 'superseded:' || announcement_id::text
            where member_id = :memberId and type = 'CORRECTED' and correction_incident_key = :incidentKey
                and announcement_id = :announcementId and event_key like 'revision:%'
            """, nativeQuery = true)
    int preferCorrectionLineage(@Param("memberId") long memberId, @Param("incidentKey") String incidentKey,
                                @Param("announcementId") long announcementId);
}
