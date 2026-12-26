package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** 메일 발송의 짧은 DB 트랜잭션에 사용하는 저장소입니다. */
public interface NotificationEmailDeliveryRepository extends Repository<NotificationEmailDelivery, Long> {
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into notification_email_delivery (notification_id, status, attempt_count, next_attempt_at)
            values (:notificationId, 'PENDING', 0, :at)
            on conflict (notification_id) do nothing
            """, nativeQuery = true)
    int enqueue(@Param("notificationId") long notificationId, @Param("at") OffsetDateTime at);

    @Query(value = """
            select * from notification_email_delivery
            where status = 'PENDING' and next_attempt_at <= :at
            order by next_attempt_at, id
            """, nativeQuery = true)
    List<NotificationEmailDelivery> findDue(@Param("at") OffsetDateTime at, Pageable page);

    String DUE = """
            ((status = 'PENDING' and next_attempt_at <= :now)
                or (status = 'SENDING' and lease_until <= :now))
            """;

    // 종류를 먼저 좁혀 다른 알림의 예약을 잠그거나 만료시키지 않는다.
    String KIND_FILTER = """
              and (not :deadlineOnly or exists (
                  select 1 from notification n
                  where n.id = notification_email_delivery.notification_id and n.type = 'RECEIPT_DEADLINE'))
            """;

    default int expireDue(OffsetDateTime now, OffsetDateTime cutoff, int maxAttempts) {
        return expireDue(now, cutoff, maxAttempts, false);
    }

    @Modifying
    @Query(value = "with expired as (select id from notification_email_delivery where " + DUE + KIND_FILTER + """
              and (attempt_count >= :maxAttempts or first_attempted_at <= :cutoff)
              order by coalesce(next_attempt_at, lease_until), id limit 100 for update skip locked)
            update notification_email_delivery d
            set status = case when d.request_started or d.acceptance_uncertain
                          then 'ACCEPTANCE_UNKNOWN' else 'FAILED' end,
                acceptance_uncertain = d.request_started or d.acceptance_uncertain,
                last_error_code = case when d.first_attempted_at <= :cutoff
                                  then 'RETRY_WINDOW_EXCEEDED' else 'ATTEMPT_LIMIT' end,
                lease_until = null, lease_token = null, request_started = false, next_attempt_at = null
            from expired where d.id = expired.id
            """, nativeQuery = true)
    int expireDue(@Param("now") OffsetDateTime now, @Param("cutoff") OffsetDateTime cutoff,
                  @Param("maxAttempts") int maxAttempts, @Param("deadlineOnly") boolean deadlineOnly);

    default Optional<NotificationEmailDelivery> lockClaimable(OffsetDateTime now, OffsetDateTime cutoff, int maxAttempts) {
        return lockClaimable(now, cutoff, maxAttempts, false, "");
    }

    // D-1이 같은 회원·공고·마감일에 저장될 때까지 D-3은 건너뛰고 다른 예약을 처리한다.
    @Query(value = "select * from notification_email_delivery where " + DUE + KIND_FILTER + """
              and (:deferredKey = '' or not exists (
                  select 1 from notification old_notice
                  where old_notice.id = notification_email_delivery.notification_id
                    and old_notice.event_key = :deferredKey
                    and not exists (
                        select 1 from notification replacement
                        where replacement.member_id = old_notice.member_id
                          and replacement.announcement_id = old_notice.announcement_id
                          and replacement.type = old_notice.type
                          and replacement.event_key = replace(old_notice.event_key, ':D3', ':D1'))))
              and attempt_count < :maxAttempts
              and (first_attempted_at is null or first_attempted_at > :cutoff)
            order by coalesce(next_attempt_at, lease_until), id limit 1 for update skip locked
            """, nativeQuery = true)
    Optional<NotificationEmailDelivery> lockClaimable(@Param("now") OffsetDateTime now, @Param("cutoff") OffsetDateTime cutoff,
                                                      @Param("maxAttempts") int maxAttempts,
                                                      @Param("deadlineOnly") boolean deadlineOnly,
                                                      @Param("deferredKey") String deferredKey);

    @Query(value = "select * from notification_email_delivery where id = :id for update", nativeQuery = true)
    Optional<NotificationEmailDelivery> lockById(@Param("id") long id);

    default OffsetDateTime databaseTime() {
        return clockTime().atOffset(ZoneOffset.UTC);
    }

    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant clockTime();

    @Modifying
    @Query(value = """
            update notification_email_delivery d
            set status = case when d.acceptance_uncertain then 'ACCEPTANCE_UNKNOWN' else 'CANCELED' end,
                last_error_code = case when d.acceptance_uncertain then 'CANCELED_AFTER_AUTHORIZATION' end,
                next_attempt_at = null
            from notification n
            where d.notification_id = n.id and d.status = 'PENDING'
                and n.announcement_id = :announcementId and n.type = :type
            """, nativeQuery = true)
    int cancelPendingForAnnouncement(@Param("announcementId") long announcementId, @Param("type") String type);
}
