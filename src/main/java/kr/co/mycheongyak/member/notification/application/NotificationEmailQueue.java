package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.common.integration.TransactionalMailSender.Accepted;
import kr.co.mycheongyak.common.integration.TransactionalMailSender.Failure;
import kr.co.mycheongyak.common.integration.TransactionalMailSender.Result;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.ChangeCategory;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationEmailDelivery;
import kr.co.mycheongyak.member.notification.persistence.NotificationEmailDeliveryRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSetting;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** 실행권을 저장한 뒤 외부 호출은 종료된 트랜잭션 밖에서 수행합니다. */
@Service
public class NotificationEmailQueue {
    private static final Duration RETRY_WINDOW = Duration.ofHours(20);
    private static final Duration LEASE_DURATION = Duration.ofMinutes(2);
    private static final int MAX_ATTEMPTS = 3;

    private final NotificationEmailDeliveryRepository deliveries;
    private final MemberNotificationRepository notifications;
    private final NotificationSettingRepository settings;
    private final MemberAccountAccess accounts;
    private final MemberInterestService interests;

    NotificationEmailQueue(NotificationEmailDeliveryRepository deliveries, MemberNotificationRepository notifications,
                           NotificationSettingRepository settings, MemberAccountAccess accounts, MemberInterestService interests) {
        this.deliveries = deliveries;
        this.notifications = notifications;
        this.settings = settings;
        this.accounts = accounts;
        this.interests = interests;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claimNextDue() {
        return claim(false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claimDeadline() {
        return claim(true);
    }

    private Optional<Claim> claim(boolean deadlineOnly) {
        var now = deliveries.databaseTime();
        var cutoff = now.minus(RETRY_WINDOW);
        deliveries.expireDue(now, cutoff, MAX_ATTEMPTS, deadlineOnly);
        return deliveries.lockClaimable(now, cutoff, MAX_ATTEMPTS, deadlineOnly).map(row -> {
            var token = UUID.randomUUID();
            var expiresAt = row.claim(token, now, LEASE_DURATION, RETRY_WINDOW);
            return new Claim(row.id(), row.notificationId(), token, expiresAt, row.attemptCount());
        });
    }

    /**
     * 최신 알림·공고 사실로 만들 수신 범위와 메시지를 한 번에 받습니다. renderer는 DB 전용으로 호출합니다.
     * 발송 어댑터는 sendBefore 전에 요청을 시작하고 공급자 계정·발신자·직렬화가 달라질 때 providerScope를 바꿉니다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<PreparedMail> prepareSend(Claim claim, Function<Notice, DeliveryDraft> renderer) {
        var locked = deliveries.lockById(claim.deliveryId()).filter(row -> validLease(row, claim));
        if (locked.isEmpty() || locked.get().requestStarted()) {
            return Optional.empty();
        }
        var row = locked.get();
        var notice = notifications.findInternalById(row.notificationId()).orElseThrow();
        var email = currentRecipient(notice);
        var draft = email.map(ignored -> Objects.requireNonNull(renderer.apply(publicNotice(notice))));
        boolean eligible = draft.isPresent() && isEligible(notice, draft.get().eligibility())
                && (notice.type() != MemberNotification.Type.RECEIPT_DEADLINE
                    || !deliveries.hasDeadlineReplacement(row.notificationId()));
        // 조회나 잠금 대기가 길어졌다면 승인 직전 DB 시각으로 실행권을 다시 확인합니다.
        if (!validLease(row, claim)) {
            return Optional.empty();
        }
        if (!eligible) {
            row.cancel();
            return Optional.empty();
        }
        String address = email.orElseThrow().address();
        var message = draft.orElseThrow().message();
        if (!row.authorize(fingerprint(address, message))) {
            return Optional.empty();
        }
        var deadline = draft.orElseThrow().deadline();
        var sendBefore = deadline != null && deadline.isBefore(row.leaseUntil()) ? deadline : row.leaseUntil();
        return Optional.of(new PreparedMail(row.deliveryKey(), address, message.subject(), message.body(),
                message.providerScope(), sendBefore));
    }

    /** 늦게 도착한 결과나 승인되지 않은 실행권으로는 상태를 변경할 수 없습니다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finish(Claim claim, Result result, Duration retryDelay) {
        Objects.requireNonNull(result);
        Objects.requireNonNull(retryDelay);
        if (retryDelay.isZero() || retryDelay.isNegative()) {
            throw new IllegalArgumentException("재시도 지연은 양수여야 합니다.");
        }
        var locked = deliveries.lockById(claim.deliveryId());
        var now = deliveries.databaseTime();
        if (locked.isEmpty() || !matchesLease(locked.get(), claim, now) || !locked.get().requestStarted()) {
            return false;
        }
        var row = locked.get();
        switch (result) {
            case Accepted accepted -> row.accepted(accepted.providerMessageId(), now);
            case Failure failure -> markFailure(row, failure, now.plus(retryDelay));
        }
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean cancelIfClaimed(Claim claim) {
        var row = deliveries.lockById(claim.deliveryId()).filter(delivery -> validLease(delivery, claim));
        row.ifPresent(NotificationEmailDelivery::cancel);
        return row.isPresent();
    }

    @Transactional
    public int cancelPendingForAnnouncement(long announcementId, Type type) {
        return deliveries.cancelPendingForAnnouncement(announcementId, type.name());
    }

    private Optional<MemberAccountAccess.VerifiedEmail> currentRecipient(MemberNotification notice) {
        var key = new NotificationSetting.Key(notice.memberId(), notice.type(), NotificationSetting.Channel.EMAIL);
        if (!settings.findById(key).map(NotificationSetting::enabled).orElse(false)) {
            return Optional.empty();
        }
        return accounts.findVerifiedEmail(notice.memberId());
    }

    private boolean isEligible(MemberNotification notice, Eligibility scope) {
        return scope.announcementEligible() && (notice.type() == MemberNotification.Type.NEW_MATCH
                || interests.findBookmarkedAnnouncementIds(notice.memberId()).stream().anyMatch(scope.relatedIds()::contains));
    }

    private static Notice publicNotice(MemberNotification notice) {
        var categories = notice.changeCategories();
        return new Notice(notice.memberId(), notice.announcementId(), Type.valueOf(notice.type().name()),
                notice.scheduleChanged(), categories == null ? null : categories.stream().map(ChangeCategory::valueOf).toList(),
                notice.changeSummary(), notice.eventKey());
    }

    private static void markFailure(NotificationEmailDelivery row, Failure failure, OffsetDateTime next) {
        switch (failure) {
            case RETRYABLE_FAILURE, CONCURRENT_IDEMPOTENT_REQUEST -> {
                boolean concurrent = failure == Failure.CONCURRENT_IDEMPOTENT_REQUEST;
                if (row.attemptCount() < MAX_ATTEMPTS && next.isBefore(row.safeRetryUntil(RETRY_WINDOW))) {
                    row.retry(failure.name(), next, concurrent);
                } else if (concurrent) {
                    row.holdUncertainAcceptance(failure.name());
                } else {
                    row.fail(failure.name());
                }
            }
            case PERMANENT_FAILURE -> row.fail(failure.name());
            case IDEMPOTENCY_PAYLOAD_CONFLICT, ACCEPTANCE_UNKNOWN -> row.holdUncertainAcceptance(failure.name());
        }
    }

    private boolean validLease(NotificationEmailDelivery row, Claim claim) {
        return matchesLease(row, claim, deliveries.databaseTime());
    }

    private static boolean matchesLease(NotificationEmailDelivery row, Claim claim, OffsetDateTime now) {
        return row.notificationId() == claim.notificationId() && row.holdsLease(claim.token(), now);
    }

    private static String fingerprint(String address, Message message) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var component : new String[]{message.providerScope(), address, message.subject(), message.body()}) {
                byte[] encoded = component.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(encoded.length).array());
                digest.update(encoded);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /**
     * 발송 실행권입니다. {@code attempt}는 이번 실행권을 포함한 시도 횟수로, 첫 발송은 1, 1차 재시도는 2, 2차 재시도는 3입니다.
     * 결과를 남기지 못하고 임대가 만료된 실행권도 한 번으로 셉니다.
     */
    public record Claim(long deliveryId, long notificationId, UUID token, OffsetDateTime expiresAt, int attempt) {
        @Override
        public String toString() {
            return "Claim[deliveryId=" + deliveryId + "]";
        }
    }

    public record Message(String providerScope, String subject, String body) {
        public Message {
            Objects.requireNonNull(providerScope);
            Objects.requireNonNull(subject);
            Objects.requireNonNull(body);
        }

        @Override
        public String toString() {
            return "Message";
        }
    }

    public record PreparedMail(String idempotencyKey, String recipient, String subject, String body,
                               String providerScope, OffsetDateTime sendBefore) {
        @Override
        public String toString() {
            return "PreparedMail";
        }
    }

    public record Notice(long memberId, long announcementId, Type type, boolean scheduleChanged,
                         List<ChangeCategory> categories, String changeSummary, String eventKey) {
    }

    public record DeliveryDraft(Message message, Eligibility eligibility, OffsetDateTime deadline) {
        public DeliveryDraft(Message message, Eligibility eligibility) {
            this(message, eligibility, null);
        }

        public DeliveryDraft {
            Objects.requireNonNull(message);
            Objects.requireNonNull(eligibility);
        }
    }

    public record Eligibility(boolean announcementEligible, Set<Long> relatedIds) {
        public Eligibility {
            relatedIds = Set.copyOf(relatedIds);
        }
    }
}
