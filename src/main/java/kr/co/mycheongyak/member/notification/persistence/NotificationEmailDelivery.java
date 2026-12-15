package kr.co.mycheongyak.member.notification.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 알림의 이메일 발송 상태입니다. 받는 주소 원문은 저장하지 않습니다. */
@Entity
@Table(name = "notification_email_delivery")
public class NotificationEmailDelivery {
    @Id
    private Long id;
    private long notificationId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int attemptCount;
    private OffsetDateTime nextAttemptAt;
    private OffsetDateTime lastAttemptAt;
    private OffsetDateTime sentAt;
    private String lastErrorCode;

    protected NotificationEmailDelivery() {
    }

    public Long id() {
        return id;
    }

    public long notificationId() {
        return notificationId;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public enum Status {
        PENDING, SENT, FAILED, CANCELED
    }
}
