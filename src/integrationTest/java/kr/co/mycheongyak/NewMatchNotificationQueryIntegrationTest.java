package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementLineageService;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Channels;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.application.NewMatchNotificationQueryService;
import kr.co.mycheongyak.member.notification.application.NewMatchNotificationQueryService.Target;
import kr.co.mycheongyak.member.notification.application.NotificationDeliveryStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class NewMatchNotificationQueryIntegrationTest {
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
    @Autowired NewMatchNotificationQueryService queries;
    @Autowired NotificationDeliveryStore deliveries;
    @Autowired AnnouncementLineageService lineage;

    @BeforeEach
    void removeMembersFromOtherCases() {
        jdbc.update("delete from member");
    }

    @Test
    void pagesTargetsInIdOrderUntilEmpty() {
        long first = target();
        long excluded = member(true);
        long second = target();
        long third = target();

        assertThat(memberIds(0, 2)).containsExactly(first, second).doesNotContain(excluded);
        assertThat(memberIds(second, 2)).containsExactly(third);
        assertThat(memberIds(third, 2)).isEmpty();
    }

    /** 설정 12행 중 여러 지역을 골라도 회원은 한 번만 나와야 페이지 크기가 줄지 않습니다. */
    @Test
    void returnsMemberOnceWithBothChannelsAndSeveralRegions() {
        long id = target();
        jdbc.update("insert into member_preferred_region (member_id, region) values (?, 'GYEONGGI')", id);
        long next = target();

        assertThat(queries.findTargets(0, 2)).containsExactly(
                new Target(id, new Channels(true, true)), new Target(next, new Channels(true, true)));
    }

    @Test
    void returnsEmptyWithoutMembers() {
        assertThat(queries.findTargets(0, 100)).isEmpty();
    }

    @Test
    void exposesOnlyEnabledAndDeliverableChannels() {
        long inAppOnly = member(true);
        profileWithRegion(inAppOnly);
        settings(inAppOnly, true, false);
        long emailOnly = member(true);
        profileWithRegion(emailOnly);
        settings(emailOnly, false, true);
        long unverified = member(false);
        profileWithRegion(unverified);
        settings(unverified, true, true);
        long unverifiedEmailOnly = member(false);
        profileWithRegion(unverifiedEmailOnly);
        settings(unverifiedEmailOnly, false, true);
        long noEmail = jdbc.queryForObject("""
                insert into member (email_verified_at, created_at, updated_at) values (now(), now(), now()) returning id
                """, Long.class);
        profileWithRegion(noEmail);
        settings(noEmail, false, true);

        assertThat(queries.findTargets(0, 100)).containsExactly(
                new Target(inAppOnly, new Channels(true, false)),
                new Target(emailOnly, new Channels(false, true)),
                new Target(unverified, new Channels(true, false)));
    }

    /** 수신 OFF, 설정 행 없음, 프로필 없음, 희망 지역 없음, 탈퇴는 대상이 아닙니다. */
    @Test
    void excludesMembersMissingAnyRequirement() {
        long off = member(true);
        profileWithRegion(off);
        settings(off, false, false);
        long noRows = member(true);
        profileWithRegion(noRows);
        long otherTypeOnly = member(true);
        profileWithRegion(otherTypeOnly);
        jdbc.update("""
                insert into notification_setting (member_id, type, channel, enabled)
                values (?, 'CORRECTED', 'IN_APP', true)
                """, otherTypeOnly);
        long noProfile = member(true);
        preferredRegion(noProfile);
        settings(noProfile, true, true);
        long noRegion = member(true);
        profile(noRegion);
        jdbc.update("insert into member_preference (member_id, updated_at) values (?, now())", noRegion);
        settings(noRegion, true, true);
        long withdrawn = target();
        jdbc.update("delete from member where id = ?", withdrawn);

        assertThat(queries.findTargets(0, 100)).isEmpty();
    }

    @Test
    void findsMembersNotifiedForAnyAncestorAcrossRepeatedCorrections() {
        long original = announcement("original");
        long second = announcement("second");
        long third = announcement("third");
        long unrelated = announcement("unrelated");
        long sentOnOriginal = target();
        long sentOnSecondByEmailOnly = target();
        long sentOnThird = target();
        long sentOtherNotice = target();
        long sentOtherType = target();
        long never = target();
        notify(sentOnOriginal, original, Type.NEW_MATCH, new Channels(true, false));
        notify(sentOnSecondByEmailOnly, second, Type.NEW_MATCH, new Channels(false, true));
        notify(sentOnThird, third, Type.NEW_MATCH, new Channels(true, true));
        notify(sentOtherNotice, unrelated, Type.NEW_MATCH, new Channels(true, false));
        notify(sentOtherType, original, Type.RECEIPT_START, new Channels(true, false));
        lineage.link("MYHOME", "SEOUL", original, second);
        lineage.link("MYHOME", "SEOUL", second, third);
        var everyone = List.of(never, sentOtherType, sentOtherNotice, sentOnThird, sentOnSecondByEmailOnly, sentOnOriginal);

        assertThat(queries.findNotifiedMemberIds(lineage.findAncestry(third), everyone))
                .containsExactly(sentOnOriginal, sentOnSecondByEmailOnly, sentOnThird);
        assertThat(queries.findNotifiedMemberIds(lineage.findAncestry(third), List.of(never, sentOnOriginal)))
                .containsExactly(sentOnOriginal);
        assertThat(queries.findNotifiedMemberIds(lineage.findAncestry(original), everyone))
                .containsExactly(sentOnOriginal);
        assertThat(queries.findNotifiedMemberIds(List.of(), everyone)).isEmpty();
        assertThat(queries.findNotifiedMemberIds(lineage.findAncestry(third), List.of())).isEmpty();
    }

    private List<Long> memberIds(long afterId, int limit) {
        return queries.findTargets(afterId, limit).stream().map(Target::memberId).toList();
    }

    private void notify(long memberId, long announcementId, Type type, Channels channels) {
        assertThat(deliveries.store(memberId, announcementId, type, "key", channels, OffsetDateTime.now())).isPresent();
    }

    private long target() {
        long id = member(true);
        profileWithRegion(id);
        settings(id, true, true);
        return id;
    }

    private long member(boolean verified) {
        return jdbc.queryForObject("""
                insert into member (email, email_verified_at, created_at, updated_at)
                values (gen_random_uuid()::text || '@example.org', case when ? then now() end, now(), now())
                returning id
                """, Long.class, verified);
    }

    private void profileWithRegion(long memberId) {
        profile(memberId);
        preferredRegion(memberId);
    }

    private void profile(long memberId) {
        jdbc.update("insert into member_profile (member_id, revision, updated_at) values (?, 0, now())", memberId);
    }

    private void preferredRegion(long memberId) {
        jdbc.update("insert into member_preference (member_id, updated_at) values (?, now())", memberId);
        jdbc.update("insert into member_preferred_region (member_id, region) values (?, 'SEOUL')", memberId);
    }

    private void settings(long memberId, boolean inApp, boolean email) {
        jdbc.update("""
                insert into notification_setting (member_id, type, channel, enabled)
                values (?, 'NEW_MATCH', 'IN_APP', ?), (?, 'NEW_MATCH', 'EMAIL', ?)
                """, memberId, inApp, memberId, email);
    }

    private long announcement(String key) {
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', 'SEOUL', date '2026-12-16', 'ACTIVE', 1, ?, now(), now())
                returning id
                """, Long.class, "new-match-" + key, key, key);
    }
}
