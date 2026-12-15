package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;

/** 회원 소유 알림의 저장과 읽음 처리를 원자적으로 실행합니다. */
public interface MemberNotificationRepository extends Repository<MemberNotification, Long> {
    List<MemberNotification> findByMemberIdOrderByCreatedAtDescIdDesc(long memberId, Pageable page);

    boolean existsByIdAndMemberId(long notificationId, long memberId);

    /** 이전에 읽은 시각을 보존합니다. 회원의 알림이 없으면 0행을 반환합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update MemberNotification n set n.readAt = coalesce(n.readAt, :at)
            where n.memberId = :memberId and n.id = :notificationId
            """)
    int markRead(@Param("memberId") long memberId, @Param("notificationId") long notificationId,
                 @Param("at") OffsetDateTime at);

    /** 결정된 사건의 저장만 수행합니다. 같은 고유 키가 있으면 0행이며, 이전 알림의 내역은 그대로 유지합니다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into notification (member_id, announcement_id, type, event_key, schedule_changed,
                change_categories, change_summary, created_at)
            values (:memberId, :announcementId, :#{#type.name()}, :eventKey, :scheduleChanged, :categories, :summary, :at)
            on conflict on constraint notification_event_key_unique do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
                       @Param("type") MemberNotification.Type type, @Param("eventKey") String eventKey,
                       @Param("scheduleChanged") boolean scheduleChanged, @Param("categories") String[] categories,
                       @Param("summary") String summary, @Param("at") OffsetDateTime at);
}
