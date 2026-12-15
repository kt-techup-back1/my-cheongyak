package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;

/** 메일 발송 기록의 등록과 처리 시각이 된 행의 조회를 제공합니다. */
public interface NotificationEmailDeliveryRepository extends Repository<NotificationEmailDelivery, Long> {
    /** 같은 알림의 발송 기록이 이미 있으면 새 행을 만들지 않습니다. */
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
}
