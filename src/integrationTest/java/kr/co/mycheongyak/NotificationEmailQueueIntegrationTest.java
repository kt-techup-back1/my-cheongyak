package kr.co.mycheongyak;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import kr.co.mycheongyak.common.integration.TransactionalMailSender.Accepted;
import kr.co.mycheongyak.common.integration.TransactionalMailSender.Failure;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Claim;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Eligibility;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Message;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.PreparedMail;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class NotificationEmailQueueIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");
    private static final Message MAIL = new Message("resend-v1/from@example.test", "알림", "신청 일정을 확인하세요.");
    private static final Duration RETRY_DELAY = Duration.ofSeconds(60);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }

    @Autowired NotificationEmailQueue queue;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clearMailFixtures() {
        jdbc.execute("truncate notification_email_delivery");
    }

    /** 두 발송 작업이 동시에 가져가도 메일 한 통은 하나만 처리하고, 밀려난 작업은 결과를 덮어쓰지 못하는지 확인합니다. */
    @Test
    void twoConcurrentWorkersClaimOnePendingMailAndStaleTokenCannotWriteAfterRecovery() throws Exception {
        var fixture = seed("NEW_MATCH");
        var barrier = new CyclicBarrier(2);
        Claim first;
        try (var workers = Executors.newFixedThreadPool(2)) {
            var claim = (Callable<java.util.Optional<Claim>>) () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return queue.claimNextDue();
            };
            var a = workers.submit(claim);
            var b = workers.submit(claim);
            var results = List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertThat(results).filteredOn(java.util.Optional::isPresent).hasSize(1);
            first = results.stream().flatMap(java.util.Optional::stream).findFirst().orElseThrow();
        }
        assertThat(first.notificationId()).isEqualTo(fixture.notification());
        assertThat(queue.prepareSend(first, ignored -> draft(fixture))).isPresent();
        expireLease(fixture);
        var retry = queue.claimNextDue().orElseThrow();
        assertThat(first.attempt()).isEqualTo(1);
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(retry.token()).isNotEqualTo(first.token());
        assertThat(queue.prepareSend(retry, ignored -> draft(fixture))).isPresent();
        assertThat(queue.finish(first, new Accepted("stale-result"), RETRY_DELAY)).isFalse();
        assertThat(queue.finish(retry, new Accepted("provider-valid"), RETRY_DELAY)).isTrue();
        assertThat(row(fixture)).containsEntry("status", "SENT").containsEntry("attempt_count", 2)
                .containsEntry("provider_message_id", "provider-valid").containsEntry("lease_token", null);
        assertThat(queue.cancelPendingForAnnouncement(fixture.announcement(), Type.NEW_MATCH)).isZero();
    }

    /** 메일 업체가 접수한 직후 서버가 죽어도, 같은 요청 키로 재시도해 메일이 두 번 가지 않는지 확인합니다. */
    @Test
    void providerAcceptedBeforeProcessDeathIsRecoveredWithSamePayloadAndProviderId() {
        var fixture = seed("NEW_MATCH");
        var responses = new ConcurrentHashMap<String, Accepted>();
        var externalSends = new AtomicInteger();
        TransactionalMailSender provider = (key, recipient, subject, body) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return responses.computeIfAbsent(key, ignored -> {
                externalSends.incrementAndGet();
                return new Accepted("provider-recovered");
            });
        };

        var abandoned = queue.claimNextDue().orElseThrow();
        var first = queue.prepareSend(abandoned, notice -> {
            assertThat(notice.announcementId()).isEqualTo(fixture.announcement());
            assertThat(notice.type()).isEqualTo(Type.NEW_MATCH);
            return new NotificationEmailQueue.DeliveryDraft(MAIL, eligible(fixture));
        }).orElseThrow();
        send(provider, first); // 결과를 저장하기 전에 프로세스가 중단된 상태를 재현합니다.
        expireLease(fixture);
        var resumed = queue.claimNextDue().orElseThrow();
        var replay = queue.prepareSend(resumed, ignored -> draft(fixture)).orElseThrow();
        assertThat(replay).extracting(PreparedMail::idempotencyKey, PreparedMail::recipient, PreparedMail::body)
                .containsExactly(first.idempotencyKey(), first.recipient(), first.body());
        assertThat(queue.finish(resumed, send(provider, replay), RETRY_DELAY)).isTrue();
        assertThat(externalSends.get()).isEqualTo(1);
        assertThat(row(fixture)).containsEntry("provider_message_id", "provider-recovered");
    }

    /** 재시도 때 메일 내용이 처음과 달라졌으면 보내지 않고 따로 격리하는지 확인합니다. */
    @Test
    void recoveredRequestWithChangedPayloadIsQuarantinedAndNeverApprovedForSend() {
        var fixture = seed("NEW_MATCH");
        var first = queue.claimNextDue().orElseThrow();
        assertThat(queue.prepareSend(first, ignored -> draft(fixture))).isPresent();
        expireLease(fixture);
        var retry = queue.claimNextDue().orElseThrow();
        assertThat(queue.prepareSend(retry, ignored -> new NotificationEmailQueue.DeliveryDraft(
                new Message("resend-v1/new-from", MAIL.subject(), MAIL.body()), eligible(fixture)))).isEmpty();
        assertThat(row(fixture)).containsEntry("status", "ACCEPTANCE_UNKNOWN")
                .containsEntry("last_error_code", "IDEMPOTENCY_PAYLOAD_CONFLICT").containsEntry("lease_token", null);
        assertThat(queue.claimNextDue()).isEmpty();
    }

    /** 워커가 1차(10분)와 2차(1시간) 재시도 대기를 고를 수 있게, 실행권에 이번이 몇 번째 시도인지 담기는지 확인합니다. */
    @Test
    void claimExposesAttemptNumberFromFirstSendThroughBothRetries() {
        var fixture = seed("NEW_MATCH");
        for (int attempt = 1; attempt <= 3; attempt++) {
            var claim = queue.claimNextDue().orElseThrow();
            assertThat(claim.attempt()).isEqualTo(attempt);
            assertThat(queue.prepareSend(claim, ignored -> draft(fixture))).isPresent();
            assertThat(queue.finish(claim, Failure.RETRYABLE_FAILURE, RETRY_DELAY)).isTrue();
            jdbc.update("""
                    update notification_email_delivery set next_attempt_at = clock_timestamp() - interval '1 second'
                    where notification_id = ? and status = 'PENDING'
                    """, fixture.notification());
        }
        assertThat(queue.claimNextDue()).isEmpty();
        assertThat(row(fixture)).containsEntry("status", "FAILED").containsEntry("attempt_count", 3);
    }

    /** 재시도 기한과 횟수를 넘긴 메일은 더 보내지 않는지 확인합니다. */
    @Test
    void deadlineAndAttemptCapsCoverBothPendingAndAbandonedSending() {
        var pending = seed("NEW_MATCH");
        var pendingClaim = queue.claimNextDue().orElseThrow();
        assertThat(queue.prepareSend(pendingClaim, ignored -> draft(pending))).isPresent();
        assertThat(queue.finish(pendingClaim, Failure.RETRYABLE_FAILURE, RETRY_DELAY)).isTrue();
        jdbc.update("""
                update notification_email_delivery set first_attempted_at = clock_timestamp() - interval '20 hours',
                    next_attempt_at = clock_timestamp() - interval '1 second'
                where notification_id = ?
                """, pending.notification());
        assertThat(queue.claimNextDue()).isEmpty();
        assertThat(row(pending)).containsEntry("status", "FAILED").containsEntry("last_error_code", "RETRY_WINDOW_EXCEEDED");

        var sending = seed("NEW_MATCH");
        var abandoned = queue.claimNextDue().orElseThrow();
        assertThat(queue.prepareSend(abandoned, ignored -> draft(sending))).isPresent();
        jdbc.update("update notification_email_delivery set attempt_count = 3 where notification_id = ?", sending.notification());
        expireLease(sending);
        assertThat(queue.claimNextDue()).isEmpty();
        assertThat(row(sending)).containsEntry("status", "ACCEPTANCE_UNKNOWN").containsEntry("last_error_code", "ATTEMPT_LIMIT")
                .containsEntry("lease_token", null);
    }

    /** 보내기 직전에 수신 설정·이메일 인증·즐겨찾기를 다시 확인해, 그새 끈 사람에게 보내지 않는지 확인합니다. */
    @Test
    void rechecksPreferenceVerifiedRecipientAndAncestorBookmarkImmediatelyBeforeAuthorization() {
        var fixture = seed("RECEIPT_START");
        long ancestor = notice();
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, ?, 'INTERESTED', true, clock_timestamp())
                """, fixture.member(), ancestor);
        var claim = queue.claimNextDue().orElseThrow();
        jdbc.update("update notification_setting set enabled = false where member_id = ?", fixture.member());
        assertThat(queue.prepareSend(claim, ignored ->
                new NotificationEmailQueue.DeliveryDraft(MAIL, new Eligibility(true, Set.of(ancestor))))).isEmpty();
        assertThat(row(fixture)).containsEntry("status", "CANCELED");

        var second = seed("RECEIPT_START");
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, ?, 'INTERESTED', true, clock_timestamp())
                """, second.member(), ancestor);
        var secondClaim = queue.claimNextDue().orElseThrow();
        assertThat(queue.prepareSend(secondClaim, ignored ->
                new NotificationEmailQueue.DeliveryDraft(MAIL, new Eligibility(true, Set.of(ancestor))))).isPresent();
        assertThat(queue.cancelIfClaimed(secondClaim)).isTrue();
        assertThat(row(second)).containsEntry("status", "ACCEPTANCE_UNKNOWN");

        var third = seed("NEW_MATCH");
        var thirdClaim = queue.claimNextDue().orElseThrow();
        jdbc.update("update member set email_verified_at = null where id = ?", third.member());
        assertThat(queue.prepareSend(thirdClaim, ignored -> draft(third))).isEmpty();
        assertThat(row(third)).containsEntry("status", "CANCELED");
    }

    private static TransactionalMailSender.Result send(TransactionalMailSender provider, PreparedMail mail) {
        return provider.send(mail.idempotencyKey(), mail.recipient(), mail.subject(), mail.body());
    }

    private void expireLease(Fixture fixture) {
        jdbc.update("""
                update notification_email_delivery set lease_until = clock_timestamp() - interval '1 second' where notification_id = ?
                """, fixture.notification());
    }

    private Map<String, Object> row(Fixture fixture) {
        return jdbc.queryForMap("select * from notification_email_delivery where notification_id = ?", fixture.notification());
    }

    private Fixture seed(String type) {
        long member = jdbc.queryForObject("""
                insert into member (email, email_verified_at, created_at, updated_at)
                values (?, clock_timestamp(), clock_timestamp(), clock_timestamp()) returning id
                """, Long.class, UUID.randomUUID() + "@example.test");
        long announcement = notice();
        jdbc.update("insert into notification_setting (member_id, type, channel, enabled) values (?, ?, 'EMAIL', true)", member, type);
        long notification = jdbc.queryForObject("""
                insert into notification (member_id, announcement_id, type, event_key, created_at)
                values (?, ?, ?, 'event', clock_timestamp()) returning id
                """, Long.class, member, announcement, type);
        jdbc.update("""
                insert into notification_email_delivery (notification_id, status, attempt_count, next_attempt_at)
                values (?, 'PENDING', 0, clock_timestamp())
                """, notification);
        return new Fixture(member, announcement, notification);
    }

    private long notice() {
        String key = UUID.randomUUID().toString();
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '확인 공고', 'SEOUL', 'ACTIVE', 1, ?, now(), now()) returning id
                """, Long.class, key, key, key);
    }

    private static NotificationEmailQueue.DeliveryDraft draft(Fixture fixture) {
        return new NotificationEmailQueue.DeliveryDraft(MAIL, eligible(fixture));
    }

    private static Eligibility eligible(Fixture fixture) {
        return new Eligibility(true, Set.of(fixture.announcement()));
    }

    private record Fixture(long member, long announcement, long notification) {
    }
}
