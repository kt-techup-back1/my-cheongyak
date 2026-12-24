package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 회원 소유 알림의 저장과 읽음 처리를 원자적으로 실행합니다. */
public interface MemberNotificationRepository extends Repository<MemberNotification, Long> {
    String VISIBLE_TO_MEMBER = "n.memberId = :memberId and n.inAppVisible = true";
    String VISIBLE_FEED_ORDER = " order by n.createdAt desc, n.id desc";

    @Query("select n from MemberNotification n where " + VISIBLE_TO_MEMBER + VISIBLE_FEED_ORDER)
    Page<MemberNotification> findByMemberIdOrderByCreatedAtDescIdDesc(@Param("memberId") long memberId, Pageable page);

    @Query("select n from MemberNotification n where " + VISIBLE_TO_MEMBER + " and n.readAt is null" + VISIBLE_FEED_ORDER)
    Page<MemberNotification> findByMemberIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(@Param("memberId") long memberId,
                                                                                    Pageable page);

    /** 내부 큐가 참조하는 알림은 인앱 표시 여부와 관계없이 조회합니다. */
    @Query("select n from MemberNotification n where n.id = :id")
    Optional<MemberNotification> findInternalById(@Param("id") long id);

    @Query("select n from MemberNotification n where n.id = :id and " + VISIBLE_TO_MEMBER)
    Optional<MemberNotification> findByIdAndMemberId(@Param("id") long id, @Param("memberId") long memberId);

    @Query("select count(n) from MemberNotification n where " + VISIBLE_TO_MEMBER + " and n.type = :type and n.readAt is null")
    long countByMemberIdAndTypeAndReadAtIsNull(@Param("memberId") long memberId,
                                               @Param("type") MemberNotification.Type type);

    @Query("select case when count(n) > 0 then true else false end from MemberNotification n where n.id = :id and "
            + VISIBLE_TO_MEMBER)
    boolean existsByIdAndMemberId(@Param("id") long notificationId, @Param("memberId") long memberId);

    /** 내부 멱등 검사에는 이메일 전용 행도 포함합니다. */
    Optional<MemberNotification> findByMemberIdAndCorrectionIncidentKey(long memberId, String correctionIncidentKey);

    /** 주어진 공고 중 하나라도 신규 맞춤 알림이 저장된 회원을 고릅니다. 이메일 전용 행도 포함합니다. */
    @Query("""
            select distinct n.memberId from MemberNotification n
            where n.memberId in :memberIds and n.announcementId in :announcementIds
                and n.type = kr.co.mycheongyak.member.notification.persistence.MemberNotification$Type.NEW_MATCH
            order by n.memberId
            """)
    List<Long> findNewMatchNotifiedMemberIds(@Param("announcementIds") Collection<Long> announcementIds,
                                             @Param("memberIds") Collection<Long> memberIds);

    /** 이전에 읽은 시각을 보존합니다. 회원에게 표시된 알림이 없으면 0행을 반환합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MemberNotification n set n.readAt = coalesce(n.readAt, :at) where n.id = :notificationId and "
            + VISIBLE_TO_MEMBER)
    int markRead(@Param("memberId") long memberId, @Param("notificationId") long notificationId,
                 @Param("at") OffsetDateTime at);

    /** 인앱 표시를 전제로 하던 기존 저장 호출을 보존합니다. */
    default int insertIfAbsent(long memberId, long announcementId, MemberNotification.Type type, String eventKey,
                               boolean scheduleChanged, String[] categories, String summary, OffsetDateTime at) {
        return insertIfAbsent(memberId, announcementId, type, eventKey, true, scheduleChanged, categories, summary, at)
                .isPresent() ? 1 : 0;
    }

    /** 정정 이외의 알림을 이벤트 키로 멱등 저장하고 최초 생성된 ID만 반환합니다. */
    @Query(value = """
            insert into notification (member_id, announcement_id, type, event_key, in_app_visible, schedule_changed,
                change_categories, change_summary, created_at)
            values (:memberId, :announcementId, :#{#type.name()}, :eventKey, :inApp, :scheduleChanged, :categories, :summary, :at)
            on conflict (member_id, announcement_id, type, event_key) where type <> 'CORRECTED' do nothing
            returning id
            """, nativeQuery = true)
    Optional<Long> insertIfAbsent(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
                                  @Param("type") MemberNotification.Type type, @Param("eventKey") String eventKey,
                                  @Param("inApp") boolean inApp, @Param("scheduleChanged") boolean scheduleChanged,
                                  @Param("categories") String[] categories, @Param("summary") String summary,
                                  @Param("at") OffsetDateTime at);

    /** 정정 알림은 확정된 공통 사건 키로 한 행만 삽입합니다. */
    @Query(value = """
            insert into notification (member_id, announcement_id, type, event_key, correction_incident_key,
                in_app_visible, schedule_changed, change_categories, change_summary, created_at)
            values (:memberId, :announcementId, 'CORRECTED', :eventKey, :incidentKey, :inApp,
                :scheduleChanged, :categories, :summary, :at)
            on conflict (member_id, correction_incident_key) where type = 'CORRECTED' do nothing
            returning id
            """, nativeQuery = true)
    Optional<Long> insertCorrectionIfAbsent(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
                                            @Param("eventKey") String eventKey, @Param("incidentKey") String incidentKey,
                                            @Param("inApp") boolean inApp, @Param("scheduleChanged") boolean scheduleChanged,
                                            @Param("categories") String[] categories, @Param("summary") String summary,
                                            @Param("at") OffsetDateTime at);

    /** 사건을 보강할 때 기존 가시성과 발송·읽음 상태를 보존합니다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update notification
            set event_key = case when :lineage then 'superseded:' || announcement_id::text else event_key end,
                schedule_changed = schedule_changed or :scheduleChanged,
                change_categories = case when cast(:categories as text[]) is null then change_categories else
                    array(select distinct c from unnest(change_categories || cast(:categories as text[])) as u(c) order by c) end,
                change_summary = coalesce(:summary, change_summary)
            where member_id = :memberId and type = 'CORRECTED' and correction_incident_key = :incidentKey
                and announcement_id = :announcementId
            """, nativeQuery = true)
    int enrichCorrection(@Param("memberId") long memberId, @Param("incidentKey") String incidentKey,
                         @Param("announcementId") long announcementId, @Param("lineage") boolean lineage,
                         @Param("scheduleChanged") boolean scheduleChanged, @Param("categories") String[] categories,
                         @Param("summary") String summary);

    @Modifying(flushAutomatically = true)
    @Query("""
            update MemberNotification n set n.scheduleChanged = true
            where n.announcementId = :announcementId and n.scheduleChanged = false
            """)
    int markScheduleChangedForAnnouncement(@Param("announcementId") long announcementId);
}
