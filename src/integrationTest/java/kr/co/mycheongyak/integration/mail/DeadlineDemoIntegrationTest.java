package kr.co.mycheongyak.integration.mail;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.personalization.application.DeadlineMailWorker;
import kr.co.mycheongyak.personalization.application.DeadlineNotifications;
import org.junit.jupiter.api.Test;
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

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("DEMO_MAIL_RECIPIENTS", () -> ALLOWED);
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
                        assertThat(ALLOWED.equals(recipient)).isTrue();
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

    @Test
    void onlyAllowedInboxReceivesOneDeadlineAndBothMembersSeeTheirOwnNotification() {
        long id = jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, '1', '공고', 'SEOUL', 'ACTIVE', 1, repeat('a', 64), now(), now()) returning id
                """, Long.class, UUID.randomUUID().toString());
        var end = LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul"))).plusDays(2);
        jdbc.update("""
                insert into announcement_schedule (announcement_id, event_key, type, starts_on, ends_on)
                values (?, 'receipt', 'RECEIPT', ?, ?)
                """, id, end.minusDays(5), end);
        long allowed = subscribe(id, ALLOWED);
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
    }

    private String status(long member) {
        return jdbc.queryForObject("""
                select d.status from notification_email_delivery d join notification n on n.id=d.notification_id
                where n.member_id=?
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
