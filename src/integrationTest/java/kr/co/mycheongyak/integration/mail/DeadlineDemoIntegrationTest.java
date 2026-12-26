package kr.co.mycheongyak.integration.mail;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.notification.application.NotificationDeliveryStore;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue;
import org.junit.jupiter.api.BeforeEach;
import kr.co.mycheongyak.personalization.application.DeadlineMailWorker;
import kr.co.mycheongyak.personalization.application.DeadlineNotifications;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"my-cheongyak.notifications.schedule.enabled=false",
        "my-cheongyak.notifications.mail.enabled=false", "my-cheongyak.resend.api-key="})
@ActiveProfiles("demo")
@Testcontainers
class DeadlineDemoIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");
    private static final String ALLOWED = UUID.randomUUID() + "@example.invalid";
    private static final String DELAYED = UUID.randomUUID() + "@example.invalid";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("DEMO_MAIL_RECIPIENTS", () -> ALLOWED + "," + DELAYED);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixture {
        @Bean
        AtomicInteger calls() {
            return new AtomicInteger();
        }

        @Bean
        @Primary
        TransactionalMailSender testSender(Environment env, AtomicInteger calls) {
            return new MailConfiguration() {
                @Override
                TransactionalMailSender resend(Environment environment) {
                    return (key, recipient, subject, message) -> {
                        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                        assertThat(ALLOWED.equals(recipient) || DELAYED.equals(recipient)).isTrue();
                        calls.incrementAndGet();
                        return new TransactionalMailSender.Accepted("accepted-344");
                    };
                }
            }.transactionalMailSender(env);
        }
    }

    @Autowired DeadlineNotifications deadlines;
    @Autowired DeadlineMailWorker worker;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired MemberNotificationService inbox;
    @Autowired AtomicInteger calls;
    @Autowired AnnouncementQueryService announcements;
    @Autowired MemberInterestService interests;
    @Autowired NotificationDeliveryStore store;
    @Autowired NotificationEmailQueue queue;
    @Autowired TransactionalMailSender sender;

    @BeforeEach
    void resetCalls() {
        calls.set(0);
        jdbc.execute("truncate table member, announcement cascade");
    }

    private long announcement(LocalDate end) {
        long id = jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, '1', '공고', 'SEOUL', 'ACTIVE', 1, repeat('a', 64), now(), now()) returning id
                """, Long.class, UUID.randomUUID().toString());
        jdbc.update("""
                insert into announcement_schedule (announcement_id, event_key, type, starts_on, ends_on)
                values (?, 'receipt', 'RECEIPT', ?, ?)
                """, id, end.minusDays(5), end);
        return id;
    }

    @Test
    void earlierNewMatchRemainsPendingWhileOnlyAllowedDeadlineIsSent() {
        long id = announcement(LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul"))).plusDays(2));
        long allowed = subscribe(id, ALLOWED);
        long match = jdbc.queryForObject("""
                insert into notification (member_id, announcement_id, type, event_key, created_at, in_app_visible)
                values (?, ?, 'NEW_MATCH', 'match', now(), false) returning id
                """, Long.class, allowed, id);
        jdbc.update("""
                insert into notification_email_delivery (notification_id, status, attempt_count, next_attempt_at)
                values (?, 'PENDING', 0, now() - interval '1 hour')
                """, match);
        var before = reservation(match);
        long expired = jdbc.queryForObject("""
                insert into notification (member_id, announcement_id, type, event_key, created_at, in_app_visible)
                values (?, ?, 'NEW_MATCH', 'expired', now(), false) returning id
                """, Long.class, allowed, id);
        jdbc.update("""
                insert into notification_email_delivery (notification_id, status, attempt_count, next_attempt_at,
                    first_attempted_at, last_attempt_at)
                values (?, 'PENDING', 1, now() - interval '1 hour', now() - interval '21 hours', now() - interval '21 hours')
                """, expired);
        var expiredBefore = reservation(expired);
        long blocked = subscribe(id, UUID.randomUUID() + "@example.invalid");
        assertThat(deadlines.generate()).isEqualTo(2);
        assertThat(deadlines.generate()).isZero();
        for (long member : java.util.List.of(allowed, blocked)) {
            assertThat(inbox.list(member, true, 0, 10).items()).singleElement().satisfies(item -> {
                assertThat(item.type()).isEqualTo(MemberNotificationService.Type.RECEIPT_DEADLINE);
                assertThat(item.announcementId()).isEqualTo(Long.toString(id));
            });
            assertThat(status(member)).isEqualTo("PENDING");
        }
        worker.deliver();
        worker.deliver();
        assertThat(calls.get()).isOne();
        assertThat(status(allowed)).isEqualTo("SENT");
        assertThat(status(blocked)).isEqualTo("FAILED");
        assertThat(reservation(match)).isEqualTo(before);
        assertThat(reservation(expired)).isEqualTo(expiredBefore);
        assertThat(queue.claimNextDue().orElseThrow().notificationId()).isEqualTo(match);
        assertThat(reservation(expired)).containsEntry("status", "FAILED");
    }

    private java.util.Map<String, Object> reservation(long notificationId) {
        return jdbc.queryForMap("""
                select status, attempt_count, next_attempt_at, lease_token, lease_until, first_attempted_at
                from notification_email_delivery where notification_id = ?
                """, notificationId);
    }

    @Test
    void delayedD3IsCanceledAndOnlyD1IsSentAfterNineInSeoul() {
        var zone = ZoneId.of("Asia/Seoul");
        var end = LocalDate.of(2025, 12, 25);
        long member = subscribe(announcement(end), DELAYED);
        var d3 = Clock.fixed(end.minusDays(3).atTime(9, 0).atZone(zone).toInstant(), zone);
        var d1 = Clock.fixed(end.minusDays(1).atTime(9, 1).atZone(zone).toInstant(), zone);
        assertThat(generator(d3).generate()).isOne();
        assertThat(status(member)).isEqualTo("PENDING");
        var current = generator(d1);
        var delayedWorker = new DeadlineMailWorker(queue, current, sender, d1, false);
        var original = queue.claimDeadline().orElseThrow();
        assertThat(current.generate()).isOne();
        assertThat(queue.prepareSend(original, current::render)).isEmpty();
        assertThat(calls.get()).isZero();
        assertThat(current.generate()).isZero();
        delayedWorker.deliver();
        delayedWorker.deliver();
        assertThat(calls.get()).isOne();
        assertThat(jdbc.queryForList("""
                select n.event_key || ':' || d.status from notification_email_delivery d
                join notification n on n.id = d.notification_id where n.member_id = ? order by n.id
                """, String.class, member)).containsExactly(
                "deadline:2025-12-25:D3:CANCELED", "deadline:2025-12-25:D1:SENT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"09:00", "23:59:59"})
    void missingD1KeepsClaimedD3SendableUntilMidnight(String time) {
        var zone = ZoneId.of("Asia/Seoul");
        var end = LocalDate.of(2025, 12, 25);
        long member = subscribe(announcement(end), DELAYED);
        var d3 = Clock.fixed(end.minusDays(3).atTime(9, 0).atZone(zone).toInstant(), zone);
        var now = Clock.fixed(end.minusDays(1).atTime(java.time.LocalTime.parse(time)).atZone(zone).toInstant(), zone);
        assertThat(generator(d3).generate()).isOne();
        var delayed = new DeadlineMailWorker(queue, generator(now), sender, now, false);
        delayed.deliver();
        delayed.deliver();
        assertThat(status(member)).isEqualTo("SENT");
        assertThat(calls.get()).isOne();
    }

    @Test
    void claimBeforeNineCanRenderAtNineWithoutReplacement() {
        var zone = ZoneId.of("Asia/Seoul");
        var end = LocalDate.of(2025, 12, 25);
        subscribe(announcement(end), DELAYED);
        var nine = end.minusDays(1).atTime(9, 0).atZone(zone).toInstant();
        assertThat(generator(Clock.fixed(nine.minusNanos(1), zone)).generate()).isOne();
        var claim = queue.claimDeadline().orElseThrow();
        var prepared = queue.prepareSend(claim, generator(Clock.fixed(nine, zone))::render).orElseThrow();
        assertThat(prepared.sendBefore().toInstant()).isEqualTo(end.atStartOfDay(zone).toInstant());
    }

    @Test
    void leaseLimitsDispatchWhenItEndsBeforeTheDeadline() {
        var zone = ZoneId.of("Asia/Seoul");
        var today = LocalDate.now(clock.withZone(zone));
        subscribe(announcement(today.plusDays(2)), DELAYED);
        var fixed = generator(Clock.fixed(today.atStartOfDay(zone).toInstant(), zone));
        assertThat(fixed.generate()).isOne();
        var claim = queue.claimDeadline().orElseThrow();
        var prepared = queue.prepareSend(claim, fixed::render).orElseThrow();
        assertThat(prepared.sendBefore().toInstant()).isEqualTo(claim.expiresAt().toInstant());
    }

    @Test
    void midnightBetweenPreparationAndDispatchBlocksSender() {
        var zone = ZoneId.of("Asia/Seoul");
        var end = LocalDate.of(2025, 12, 25);
        subscribe(announcement(end), DELAYED);
        var midnight = end.atStartOfDay(zone).toInstant();
        var before = generator(Clock.fixed(midnight.minusNanos(1), zone));
        assertThat(before.generate()).isOne();
        new DeadlineMailWorker(queue, before, sender, Clock.fixed(midnight, zone), false).deliver();
        assertThat(calls.get()).isZero();
    }

    private DeadlineNotifications generator(Clock fixed) {
        return new DeadlineNotifications(announcements, interests, store, fixed, "fixture", false);
    }

    private String status(long member) {
        return jdbc.queryForObject("""
                select d.status from notification_email_delivery d join notification n on n.id=d.notification_id
                where n.member_id=? and n.type = 'RECEIPT_DEADLINE'
                """, String.class, member);
    }

    private long subscribe(long id, String recipient) {
        long member = jdbc.queryForObject("""
                insert into member (email,email_verified_at,created_at,updated_at)
                values (?,now(),now(),now()) returning id
                """, Long.class, recipient);
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, ?, 'INTERESTED', true, now())
                """, member, id);
        jdbc.update("""
                insert into notification_setting (member_id, type, channel, enabled)
                values (?, 'RECEIPT_DEADLINE', 'EMAIL', true), (?, 'RECEIPT_DEADLINE', 'IN_APP', true)
                """, member, member);
        return member;
    }
}
