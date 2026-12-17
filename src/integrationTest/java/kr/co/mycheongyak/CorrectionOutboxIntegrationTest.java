package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementLineageService;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ChangeCategory;
import kr.co.mycheongyak.housing.application.CorrectionOutbox;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Channels;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Result;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.application.NotificationDeliveryStore;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.personalization.application.CorrectionNotificationConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.data.domain.PageRequest;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ConfirmedCorrection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class CorrectionOutboxIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaction;
    @Autowired AnnouncementLineageService lineage;

    @Autowired CorrectionOutbox outbox;
    @Autowired CorrectionNotificationConsumer consumer;
    @Autowired MemberNotificationRepository notifications;
    @Autowired MemberNotificationService feed;
    @Autowired NotificationDeliveryStore deliveryStore;

    @BeforeEach
    void discardOutboxEntriesFromOtherCases() {
        jdbc.update("delete from correction_incident_outbox");
    }

    /** 정정 사건은 공고 저장이 확정(commit)되면 처리기가 없어도 대기 목록에 남고, 저장이 취소되면 함께 사라지는지 확인합니다. */
    @Test
    void correctionSurvivesCommitWithoutAnEventListenerAndRollsBackWithSourceWork() {
        long id = announcement("durable");
        transaction.executeWithoutResult(status -> {
            lineage.publishConfirmedCorrection(event(id, "rolled-back", false));
            status.setRollbackOnly();
        });
        transaction.executeWithoutResult(status -> lineage.publishConfirmedCorrection(event(id, "committed", false)));

        assertThat(jdbc.queryForObject("select to_regclass('correction_incident_outbox') is not null", Boolean.class)).isTrue();
        assertThat(jdbc.queryForList("""
                select evidence_reference from correction_incident_outbox where announcement_id = ? and status = 'PENDING'
                """, String.class, id)).containsExactly("committed");
    }

    /** 알림을 보내다 멈춘 작업을 다시 처리할 때, 빠진 사람에게는 보내고 이미 받은 사람에게는 중복으로 보내지 않는지 확인합니다. */
    @Test
    void expiredWorkReplaysAllRecipientsWithoutRepeatingCommittedWrites() {
        long target = announcement("replay");
        long previous = announcement("replay-previous");
        long first = subscriber(previous, true, true);
        long second = subscriber(target, true, true);
        assertThat(lineage.link("MYHOME", "SEOUL", previous, target)).isTrue();
        assertThat(lineage.findAncestry(target)).containsExactlyInAnyOrder(target, previous);
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, ?, 'INTERESTED', true, now())
                """, first, target);

        publish(event(target, "retry", false));
        var abandoned = claim();
        assertThat(consumer.findBookmarkedCandidates(abandoned)).containsExactlyInAnyOrder(first, second);
        var firstResult = consumer.deliver(abandoned, first, databaseNow());
        assertThat(firstResult).isInstanceOf(Result.Created.class);

        jdbc.update("update correction_incident_outbox set lease_until = now() - interval '1 second' where id = ?", abandoned.id());
        var replay = claim();
        assertThat(replay.leaseToken()).isNotEqualTo(abandoned.leaseToken());
        assertThat(consumer.deliver(abandoned, second, databaseNow())).isEqualTo(Result.NotCreated.STALE_CLAIM);
        assertThat(outbox.completeIfUnchanged(abandoned)).isFalse();
        assertThat(consumer.deliver(replay, first, databaseNow())).isEqualTo(Result.NotCreated.ALREADY_RECORDED);
        assertThat(consumer.deliver(replay, second, databaseNow())).isInstanceOf(Result.Created.class);
        assertThat(outbox.completeIfUnchanged(replay)).isTrue();
        assertThat(notificationCount(target)).isEqualTo(2);
        assertThat(emailCount(target)).isEqualTo(2);
    }

    /** 두 작업이 동시에 같은 정정 사건을 가져가려 해도 하나만 성공하는지 확인합니다. */
    @Test
    void concurrentClaimsHaveOneWinnerBeforeOneEventIsProcessed() throws Exception {
        long id = announcement("concurrent");
        publish(event(id, "concurrent", false));
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return outbox.claimNextPending(Duration.ofMinutes(5));
            });
            var second = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return outbox.claimNextPending(Duration.ofMinutes(5));
            });
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))
                    .stream().flatMap(java.util.Optional::stream).map(claim -> claim.event().announcementId()).toList())
                    .containsExactly(id);
        }
    }

    /** 처리 끝난 정정에 가격·일정 근거가 보강되면 기존 알림의 내용만 갱신하고, 새 알림·메일을 만들거나 화면 노출 여부를 바꾸지 않는지 확인합니다. */
    @Test
    void evidenceUpgradeReopensProcessedWorkAndKeepsOriginalNotificationVisibility() {
        long id = announcement("enrichment");
        long emailOnly = subscriber(id, false, true);
        publish(event(id, "enrichment", false));
        var initial = claim();
        var created = (Result.Created) consumer.deliver(initial, emailOnly, databaseNow());
        assertThat(outbox.completeIfUnchanged(initial)).isTrue();
        assertThat(notifications.findInternalById(created.notificationId())).get()
                .extracting(MemberNotification::inAppVisible).isEqualTo(false);
        jdbc.update("""
                update notification_setting set enabled = true where member_id = ? and channel = 'IN_APP'
                """, emailOnly);
        var enriched = new ConfirmedCorrection(id, 1, true, "MYHOME", "enrichment", true,
                List.of(ChangeCategory.PRICE, ChangeCategory.SCHEDULE), "공급가와 일정이 변경되었습니다.");
        publish(enriched);
        publish(enriched);
        var reopened = claim();
        assertThat(reopened.revisionSeq()).isEqualTo(2);
        assertThat(outbox.completeIfUnchanged(initial)).isFalse();
        assertThat(consumer.deliver(reopened, emailOnly, databaseNow())).isEqualTo(Result.NotCreated.ALREADY_RECORDED);
        assertThat(outbox.completeIfUnchanged(reopened)).isTrue();
        publish(enriched);
        assertThat(outbox.claimNextPending(Duration.ofMinutes(1))).isEmpty();

        var saved = notifications.findInternalById(created.notificationId()).orElseThrow();
        assertThat(saved.inAppVisible()).isFalse();
        assertThat(saved.scheduleChanged()).isTrue();
        assertThat(saved.changeCategories()).containsExactly("PRICE", "SCHEDULE");
        assertThat(saved.changeSummary()).isEqualTo("공급가와 일정이 변경되었습니다.");
        assertThat(jdbc.queryForObject("select event_key from notification where id = ?", String.class, saved.id()))
                .isEqualTo("superseded:" + id);
        assertThat(emailCount(id)).isEqualTo(1);
        assertThat(notificationCount(id)).isEqualTo(1);
    }

    /** 같은 정정 근거가 서로 다른 공고를 가리키면 따로 격리하고 알림·메일을 만들지 않는지 확인합니다. */
    @Test
    void targetConflictQuarantinesIncidentAndRejectsStaleMemberWrite() {
        long target = announcement("collision-first");
        long other = announcement("collision-second");
        long member = subscriber(target, true, true);
        publish(event(target, "collided", false));
        var stale = claim();
        publish(event(other, "collided", false));

        assertThat(outbox.completeIfUnchanged(stale)).isFalse();
        assertThat(consumer.deliver(stale, member, databaseNow())).isEqualTo(Result.NotCreated.STALE_CLAIM);
        assertThat(outbox.claimNextPending(Duration.ofMinutes(1))).isEmpty();
        assertThat(jdbc.queryForObject("select status from correction_incident_outbox where id = ?", String.class, stale.id()))
                .isEqualTo("CONFLICT");
        assertThat(notificationCount(target)).isZero();
        assertThat(emailCount(target)).isZero();
    }

    /** 알림을 만드는 시점의 수신 설정과 즐겨찾기를 따르는지 확인합니다. 둘 다 끈 사람과 즐겨찾기를 푼 사람은 제외합니다. */
    @Test
    void processingTimePreferencesAndBookmarksControlEachNewNotification() {
        long target = announcement("channels");
        long both = subscriber(target, true, true);
        long inApp = subscriber(target, true, false);
        long email = subscriber(target, false, true);
        long neither = subscriber(target, false, false);
        long removed = subscriber(target, true, true);
        publish(event(target, "channels", false));
        var claim = claim();
        assertThat(consumer.findBookmarkedCandidates(claim)).containsExactlyInAnyOrder(both, inApp, email, neither, removed);
        jdbc.update("update member_interest set bookmarked = false where member_id = ?", removed);
        OffsetDateTime now = databaseNow();
        assertThat(consumer.deliver(claim, both, now)).isInstanceOf(Result.Created.class);
        assertThat(consumer.deliver(claim, inApp, now)).isInstanceOf(Result.Created.class);
        var hidden = (Result.Created) consumer.deliver(claim, email, now);
        assertThat(consumer.deliver(claim, neither, now)).isEqualTo(Result.NotCreated.NO_ENABLED_CHANNEL);
        assertThat(consumer.deliver(claim, removed, now)).isEqualTo(Result.NotCreated.NOT_BOOKMARKED);
        assertThat(outbox.completeIfUnchanged(claim)).isTrue();

        assertThat(notificationCount(target)).isEqualTo(3);
        assertThat(emailCount(target)).isEqualTo(2);
        assertThat(notifications.findByMemberIdOrderByCreatedAtDescIdDesc(email, PageRequest.ofSize(10))).isEmpty();
        assertThat(notifications.findByMemberIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(email, PageRequest.ofSize(10))).isEmpty();
        assertThat(notifications.findByIdAndMemberId(hidden.notificationId(), email)).isEmpty();
        assertThat(notifications.findInternalById(hidden.notificationId())).isPresent();
        int updated = transaction.execute(status -> notifications.markRead(email, hidden.notificationId(), now));
        assertThat(updated).isZero();
        assertThatThrownBy(() -> feed.markRead(email, hidden.notificationId()))
                .isInstanceOf(kr.co.mycheongyak.common.ApiException.class);
    }

    /** 일반 알림은 한 번만 만들어지고, 저장이 취소되면 알림과 메일 대기 항목이 함께 사라지는지 확인합니다. */
    @Test
    void regularNotificationsReturnFirstIdAndRollbackRowsAndQueueTogether() {
        long target = announcement("notification-atomic");
        long member = subscriber(target, false, true);
        var channels = new Channels(false, true);
        OffsetDateTime now = databaseNow();
        try {
            transaction.executeWithoutResult(status -> {
                assertThat(deliveryStore.store(member, target, Type.NEW_MATCH, "atomic", channels, now)).isPresent();
                throw new IllegalStateException("queue consumer crash");
            });
        } catch (IllegalStateException error) {
            assertThat(error).hasMessage("queue consumer crash");
        }
        assertThat(notificationCount(target)).isZero();
        assertThat(emailCount(target)).isZero();
        for (var type : List.of(Type.NEW_MATCH, Type.RECEIPT_START, Type.RECEIPT_DEADLINE, Type.WINNER, Type.CANCELED)) {
            long id = deliveryStore.store(member, target, type, "atomic", channels, now).orElseThrow();
            assertThat(notifications.findInternalById(id)).isPresent();
            assertThat(deliveryStore.store(member, target, type, "atomic", new Channels(true, true), now)).isEmpty();
        }

        assertThat(notificationCount(target)).isEqualTo(5);
        assertThat(emailCount(target)).isEqualTo(5);
        assertThat(deliveryStore.markScheduleChangedForAnnouncement(target)).isEqualTo(5);
        assertThat(feed.countUnreadNewMatches(member)).isZero();
    }

    private void publish(ConfirmedCorrection event) {
        transaction.executeWithoutResult(status -> lineage.publishConfirmedCorrection(event));
    }

    private CorrectionOutbox.Claim claim() {
        return outbox.claimNextPending(Duration.ofMinutes(5)).orElseThrow();
    }

    private long subscriber(long announcementId, boolean inApp, boolean email) {
        long id = jdbc.queryForObject("""
                insert into member (created_at, updated_at) values (now(), now()) returning id
                """, Long.class);
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, ?, 'INTERESTED', true, now())
                """, id, announcementId);
        jdbc.update("""
                insert into notification_setting (member_id, type, channel, enabled)
                values (?, 'CORRECTED', 'IN_APP', ?), (?, 'CORRECTED', 'EMAIL', ?)
                """, id, inApp, id, email);
        return id;
    }

    private long notificationCount(long announcementId) {
        return jdbc.queryForObject("select count(*) from notification where announcement_id = ?", Long.class, announcementId);
    }

    private long emailCount(long announcementId) {
        return jdbc.queryForObject("""
                select count(*) from notification_email_delivery e join notification n on n.id = e.notification_id
                where n.announcement_id = ?
                """, Long.class, announcementId);
    }

    private OffsetDateTime databaseNow() {
        return jdbc.queryForObject("select clock_timestamp()", (row, index) -> row.getObject(1, OffsetDateTime.class));
    }

    private long announcement(String key) {
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', 'SEOUL', date '2026-12-16', 'ACTIVE', 1, ?, now(), now())
                returning id
                """, Long.class, key, key, key);
    }

    private static ConfirmedCorrection event(long id, String ref, boolean linked) {
        return new ConfirmedCorrection(id, 1, linked, "MYHOME", ref, false, null, null);
    }
}
