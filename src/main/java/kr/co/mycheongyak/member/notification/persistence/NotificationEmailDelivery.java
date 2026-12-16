package kr.co.mycheongyak.member.notification.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 발송 상태와 실행권입니다. 수신 주소와 본문은 저장하지 않습니다. */
@Entity
@Table(name = "notification_email_delivery")
public class NotificationEmailDelivery {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long notificationId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int attemptCount;
    private OffsetDateTime nextAttemptAt;
    private OffsetDateTime lastAttemptAt;
    private OffsetDateTime sentAt;
    private String lastErrorCode;
    private OffsetDateTime leaseUntil;
    private UUID leaseToken;
    private OffsetDateTime firstAttemptedAt;
    private String providerMessageId;
    private String payloadFingerprint;
    private boolean requestStarted;
    private boolean acceptanceUncertain;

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

    public String deliveryKey() {
        return "notification-email:" + notificationId;
    }

    public OffsetDateTime safeRetryUntil(Duration retryWindow) {
        return firstAttemptedAt.plus(retryWindow);
    }

    public OffsetDateTime claim(UUID token, OffsetDateTime now, Duration leaseDuration, Duration retryWindow) {
        acceptanceUncertain |= requestStarted;
        requestStarted = false;
        if (firstAttemptedAt == null) {
            firstAttemptedAt = now;
        }
        status = Status.SENDING;
        attemptCount++;
        lastAttemptAt = now;
        nextAttemptAt = null;
        leaseToken = token;
        var windowEnd = safeRetryUntil(retryWindow);
        var proposedEnd = now.plus(leaseDuration);
        leaseUntil = proposedEnd.isBefore(windowEnd) ? proposedEnd : windowEnd;
        return leaseUntil;
    }

    public boolean holdsLease(UUID token, OffsetDateTime now) {
        return status == Status.SENDING && token.equals(leaseToken) && now.isBefore(leaseUntil);
    }

    public OffsetDateTime leaseUntil() {
        return leaseUntil;
    }

    public boolean requestStarted() {
        return requestStarted;
    }

    /** 승인 뒤 중단되면 다음 워커는 동일한 외부 요청만 재현할 수 있습니다. */
    public boolean authorize(String fingerprint) {
        if (requestStarted) {
            return false;
        }
        if (payloadFingerprint != null && !payloadFingerprint.equals(fingerprint)) {
            fail("IDEMPOTENCY_PAYLOAD_CONFLICT");
            return false;
        }
        payloadFingerprint = fingerprint;
        requestStarted = true;
        return true;
    }

    public void accepted(String messageId, OffsetDateTime now) {
        status = Status.SENT;
        providerMessageId = messageId;
        sentAt = now;
        lastErrorCode = null;
        acceptanceUncertain = false;
        releaseLease();
    }

    public void retry(String errorCode, OffsetDateTime next, boolean uncertainty) {
        acceptanceUncertain |= uncertainty;
        status = Status.PENDING;
        lastErrorCode = errorCode;
        nextAttemptAt = next;
        releaseLease();
    }

    public void fail(String errorCode) {
        finish(acceptanceUncertain ? Status.ACCEPTANCE_UNKNOWN : Status.FAILED, errorCode);
    }

    public void holdUncertainAcceptance(String errorCode) {
        acceptanceUncertain = true;
        finish(Status.ACCEPTANCE_UNKNOWN, errorCode);
    }

    public void cancel() {
        if (requestStarted || acceptanceUncertain) {
            holdUncertainAcceptance("CANCELED_AFTER_AUTHORIZATION");
        } else {
            finish(Status.CANCELED, null);
        }
    }

    private void finish(Status terminal, String errorCode) {
        status = terminal;
        nextAttemptAt = null;
        lastErrorCode = errorCode;
        releaseLease();
    }

    private void releaseLease() {
        leaseUntil = null;
        leaseToken = null;
        requestStarted = false;
    }

    public enum Status {
        PENDING, SENDING, SENT, FAILED, CANCELED, ACCEPTANCE_UNKNOWN
    }
}
