package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatch;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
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

import static org.assertj.core.api.Assertions.assertThat;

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
