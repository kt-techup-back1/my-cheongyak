package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatch;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository.LineageConflictException;
import kr.co.mycheongyak.housing.persistence.HousingModelPaymentSchedule;
import kr.co.mycheongyak.housing.persistence.HousingModelPaymentScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeQuantity;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSchedule;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupply;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberSession;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;
import kr.co.mycheongyak.member.guest.persistence.GuestDraft;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 수집·임시 입력 담당자가 사용할 쓰기 매핑이 실제 PostgreSQL의 제약(CHECK·FK·jsonb·배열)을 통과하는지 확인합니다.
 * 업무 규칙(언제 저장·전이하는지)은 검사하지 않습니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class SkeletonPersistenceMappingTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
    }

    @Autowired AnnouncementRepository announcements;
    @Autowired AnnouncementImportBatchRepository batches;
    @Autowired NoticeComplexRepository complexes;
    @Autowired NoticeHousingModelRepository models;
    @Autowired NoticeSupplyRepository supplies;
    @Autowired NoticeQuantityRepository quantities;
    @Autowired NoticeScheduleRepository schedules;
    @Autowired GuestDraftRepository drafts;
    @Autowired AnnouncementQueryService queries;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate jdbc;
    @Autowired AnnouncementLineageRepository lineage;
    @Autowired MemberAccountRepository members;
    @Autowired MemberSessionRepository sessions;
    @Autowired HousingModelPaymentScheduleRepository paymentSchedules;

    @Test
    void announcementGraphCanBeWrittenAndReadBack() {
        var now = OffsetDateTime.parse("2026-12-08T00:00:00Z");
        var notice = new Announcement("MAPPING", "house", "notice");
        notice.applyContent(new Announcement.Content("매핑 확인", "SEOUL", LocalDate.of(2026, 11, 13), null, "주소",
                "PRIVATE", List.of("11"), "fingerprint", List.of()));
        notice.applyState("ACTIVE", null, 1, now);
        notice.markSeen(now);
        Long id = announcements.save(notice).id();

        var complex = new NoticeComplex(id, "house");
        complex.apply("단지", "주소", "NOTICE_GROUP");
        Long complexId = complexes.save(complex).id();
        var model = new NoticeHousingModel(id, "01", "01");
        var counts = new HashMap<String, Object>();
        counts.put("SUPLY_HSHLDCO", 51);
        counts.put("YGMN_HSHLDCO", null);
        model.apply(new NoticeHousingModel.Content(complexId, "84A", new BigDecimal("84.9409"), 1_827_000_000L, 59,
                counts));
        Long modelId = models.save(model).id();
        Long supplyId = supplies.save(new NoticeSupply(id, "GENERAL")).id();
        var quantity = new NoticeQuantity(id, modelId, supplyId);
        quantity.apply(51, "CONFIRMED");
        quantities.save(quantity);
        var schedule = new NoticeSchedule(id, "GENERAL:LOCAL:1");
        schedule.apply(new NoticeSchedule.Content(supplyId, "PRIORITY_1_RECEIPT", LocalDate.of(2026, 11, 24), null,
                "LOCAL"));
        schedules.save(schedule);

        var detail = queries.getAnnouncement(id);
        assertThat(detail.complexes()).singleElement()
                .satisfies(it -> assertThat(it.housingModels()).singleElement()
                        .satisfies(saved -> assertThat(saved.supplyQuantities()).hasSize(1)));
        assertThat(detail.schedules()).hasSize(1);
        var found = announcements.findBySourceAndHouseManageNoAndNoticeNo("MAPPING", "house", "notice").orElseThrow();
        assertThat(found.housingAreaCodes()).containsExactly("11");
        assertThat(found.housingClassification()).isEqualTo("PRIVATE");
        assertThat(found.noticeFingerprint()).isEqualTo("fingerprint");
        assertThat(announcements.findBySource("MAPPING")).hasSize(1);
        assertThat(jdbc.queryForObject("select source_supply_counts ?? 'YGMN_HSHLDCO' from housing_model where id = ?",
                Boolean.class, modelId)).isTrue();
        assertThat(complexes.findByAnnouncementId(id)).hasSize(1);
        assertThat(models.findByAnnouncementId(id)).hasSize(1);
        assertThat(supplies.findByAnnouncementId(id)).hasSize(1);
        assertThat(quantities.findByAnnouncementId(id)).hasSize(1);
        assertThat(schedules.findByAnnouncementId(id)).hasSize(1);
    }

    @Test
    void concurrentLineageWritesCannotCreateCycle() throws Exception {
        // Given: 같은 원천·지역의 두 공고가 있고, 같은 원천 키의 경기 공고는 별도 행입니다.
        long first = insertNotice("MYHOME", "fixture-first", "SEOUL");
        long second = insertNotice("MYHOME", "fixture-second", "SEOUL");
        long otherRegion = insertNotice("MYHOME", "fixture-first", "GYEONGGI");
        assertThat(announcements.findBySourceAndHouseManageNoAndNoticeNoAndRegion(
                "MYHOME", "fixture-first", "fixture-first", "GYEONGGI")).get()
                .extracting(Announcement::id).isEqualTo(otherRegion);
        assertThatThrownBy(() -> lineage.link("MYHOME", "SEOUL", first, otherRegion))
                .isInstanceOf(LineageConflictException.class);

        // When: 각 트랜잭션이 반대 방향의 정정 계보를 기록합니다.
        var start = new CyclicBarrier(2);
        try (var writers = Executors.newFixedThreadPool(2)) {
            var forward = writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return tryLink(first, second);
            });
            var backward = writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return tryLink(second, first);
            });

            // Then: 정확히 한 트랜잭션만 연결하고, 같은 연결의 재시도는 변경이 없습니다.
            boolean firstSuperseded = forward.get(10, TimeUnit.SECONDS);
            assertThat(backward.get(10, TimeUnit.SECONDS)).isNotEqualTo(firstSuperseded);
            long previousId = firstSuperseded ? first : second;
            long latestId = firstSuperseded ? second : first;
            assertThat(lineage.link("MYHOME", "SEOUL", previousId, latestId)).isFalse();
            assertThat(announcements.findVisiblePage("SEOUL", 100, 0))
                    .extracting(Announcement::id).contains(latestId).doesNotContain(previousId);
        }
    }

    @Test
    void currentPaymentScheduleDoesNotReturnPreviousRevision() {
        // Given: 현재 공고와 그 주택형에 납부 일정 한 건을 저장합니다.
        long notice = insertNotice("PAYMENT_TEST", "payment", "SEOUL");
        var model = new NoticeHousingModel(notice, "01", "01");
        model.apply(new NoticeHousingModel.Content(null, null, null, null, null, Map.of()));
        long modelId = models.save(model).id();
        var due = LocalDate.of(2026, 12, 26);
        var terms = new HousingModelPaymentSchedule.Terms(HousingModelPaymentSchedule.Stage.CONTRACT, null,
                null, 3_000_000L, HousingModelPaymentSchedule.Confirmation.CONFIRMED, due, null,
                HousingModelPaymentSchedule.Confirmation.CONFIRMED, HousingModelPaymentSchedule.DataOrigin.API_CONFIRMED,
                null);
        paymentSchedules.save(new HousingModelPaymentSchedule(notice, modelId, 1, (short) 1, terms));

        // When/Then: 현재 리비전에서만 금액·납부일이 복원되고 정정 이후에는 구 회차가 조회되지 않습니다.
        assertThat(paymentSchedules.findForCurrentRevision(notice, modelId)).singleElement()
                .extracting(HousingModelPaymentSchedule::terms).isEqualTo(terms);
        jdbc.update("update announcement set revision = 2 where id = ?", notice);
        assertThat(paymentSchedules.findForCurrentRevision(notice, modelId)).isEmpty();
    }

    @Test
    void memberSessionLookupRejectsWrongOwnerAndLogoutRevokesRotatedSession() {
        // Given: 유효한 회원 세션과 현재·교체할 해시를 준비합니다.
        var now = sessions.databaseTime();
        var account = members.save(new MemberAccount("session-fixture@example.test", null, now));
        byte[] current = new byte[32];
        byte[] next = new byte[32];
        next[0] = 1;
        var session = sessions.save(new MemberSession(account.id(), MemberSession.AuthMethod.PASSWORD,
                current, now, now.plusDays(14)));

        // When/Then: 회원 소속이 다른 세션은 거부하고, 기존 해시로는 교체를 한 번만 수행합니다.
        assertThat(sessions.findActiveMemberRole(session.id(), account.id(), now)).contains(MemberAccount.Role.USER);
        assertThat(sessions.findActiveMemberRole(session.id(), account.id() + 1, now)).isEmpty();
        assertThat(sessions.findActiveMemberRole(session.id(), account.id(), now.plusDays(14))).isEmpty();
        transaction.executeWithoutResult(status -> {
            var locked = sessions.findByRefreshHashForUpdate(current);
            assertThat(locked).singleElement().satisfies(row -> assertThat(row.matchesCurrentRefreshHash(current)).isTrue());
            assertThat(sessions.rotate(session.id(), current, next, sessions.databaseTime())).isEqualTo(1);
            assertThat(sessions.rotate(session.id(), current, next, sessions.databaseTime())).isZero();
        });

        // When/Then: 브라우저가 교체 직전 해시로 로그아웃해도 해당 세션의 Access 확인은 실패합니다.
        transaction.executeWithoutResult(status -> assertThat(sessions.logout(current, sessions.databaseTime())).isEqualTo(1));
        assertThat(sessions.findActiveMemberRole(session.id(), account.id(), now)).isEmpty();
    }

    private boolean tryLink(long previous, long next) {
        try {
            return lineage.link("MYHOME", "SEOUL", previous, next);
        } catch (LineageConflictException e) {
            assertThat(e).hasMessageContaining("순환");
            return false;
        }
    }

    private long insertNotice(String source, String key, String region) {
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, source_status,
                    revision, notice_fingerprint, updated_at, last_seen_at)
                values (?, ?, ?, '계보 표본', ?, 'ACTIVE', 1, 'fixture', now(), now()) returning id
                """, Long.class, source, key, key, region);
    }

    @Test
    void importBatchEvidenceCanBeWritten() {
        var saved = batches.save(new AnnouncementImportBatch("MAPPING", "scope", Map.of("from", "2026-11-01"),
                OffsetDateTime.parse("2026-12-08T00:00:00Z"), "COMPLETE",
                new AnnouncementImportBatch.Counts(1, 1, 1, "matchCount"),
                List.of(Map.of("page", 1, "succeeded", true))));
        assertThat(saved.id()).isPositive();
    }

    @Test
    void guestDraftKeepsExplicitNullAndDeletesByHash() {
        var created = OffsetDateTime.parse("2026-12-08T00:00:00Z");
        var answers = new HashMap<String, Object>();
        answers.put("birthDate", null);
        drafts.save(new GuestDraft("hash-only", answers, created, created.plusHours(168)));

        var found = drafts.findByTokenHash("hash-only").orElseThrow();
        assertThat(found.answers()).containsOnlyKeys("birthDate").containsEntry("birthDate", null);
        assertThat(found.expiresAt()).isEqualTo(created.plusHours(168));
        found.replaceAnswers(Map.of());
        drafts.save(found);
        assertThat(drafts.findByTokenHash("hash-only").orElseThrow().answers()).isEmpty();
        long deleted = transaction.execute(status -> drafts.deleteByTokenHash("hash-only"));
        assertThat(deleted).isEqualTo(1);
    }
}
