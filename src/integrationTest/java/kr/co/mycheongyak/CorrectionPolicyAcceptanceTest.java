package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/** 신청에 영향을 주는 값 변경만 정정 사건으로 기록하고, 확인된 정정은 모두 알리는지 확인합니다. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class CorrectionPolicyAcceptanceTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> "http://localhost:8080");
    }

    @Autowired
    AnnouncementImportService importService;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clear() {
        jdbc.update("delete from correction_incident_outbox");
        jdbc.update("delete from housing_model_supply");
        jdbc.update("delete from announcement_schedule");
        jdbc.update("delete from housing_model");
        jdbc.update("delete from announcement_supply");
        jdbc.update("delete from notice_complex");
        jdbc.update("delete from announcement");
        jdbc.update("delete from announcement_import_batch");
    }

    /** 접수 일정·분양가·공급 세대수가 바뀐 전체 수집은 바뀐 항목 분류로 정정 사건이 한 건 기록되는지 확인합니다. */
    @Test
    void relevantValueChangesAreRecordedAsCorrections() {
        importService.apply(complete(notice(LocalDate.of(2026, 11, 24), 1_827_000_000L, 51),
                Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId("2026000560");

        importService.apply(complete(notice(LocalDate.of(2026, 11, 25), 1_900_000_000L, 40),
                Instant.parse("2026-12-08T02:00:00Z")));

        assertThat(outboxCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select evidence_reference from correction_incident_outbox where announcement_id = ?",
                String.class, announcementId))
                .isEqualTo("value-change:" + announcementId + ":2");
        assertThat(jdbc.queryForObject(
                "select change_categories::text from correction_incident_outbox where announcement_id = ?",
                String.class, announcementId))
                .contains("SCHEDULE")
                .contains("PRICE")
                .contains("SUPPLY_VOLUME");
        assertThat(jdbc.queryForObject(
                "select schedule_changed from correction_incident_outbox where announcement_id = ?",
                Boolean.class, announcementId))
                .isTrue();

        importService.apply(complete(notice(LocalDate.of(2026, 11, 25), 1_900_000_000L, 40),
                Instant.parse("2026-12-08T03:00:00Z")));
        assertThat(outboxCount()).isEqualTo(1);
    }

    /** 같은 수집을 다시 적용해도 사건이 늘지 않고, 값이 되돌아왔다가 다시 바뀌면 별개 사건이 되는지 확인합니다. */
    @Test
    void incidentIdentityIsStableForRetriesAndDistinctAfterRevertingAndChangingAgain() {
        Notice original = notice(LocalDate.of(2026, 11, 24), 1_827_000_000L, 51);
        Notice changed = notice(LocalDate.of(2026, 11, 25), 1_827_000_000L, 51);
        importService.apply(complete(original, Instant.parse("2026-12-08T00:00:00Z")));
        importService.apply(complete(changed, Instant.parse("2026-12-08T01:00:00Z")));
        Long announcementId = announcementId("2026000560");

        importService.apply(complete(changed, Instant.parse("2026-12-08T02:00:00Z")));
        assertThat(references(announcementId)).containsExactly("value-change:" + announcementId + ":2");

        importService.apply(complete(original, Instant.parse("2026-12-08T03:00:00Z")));
        importService.apply(complete(changed, Instant.parse("2026-12-08T04:00:00Z")));

        assertThat(references(announcementId)).containsExactly(
                "value-change:" + announcementId + ":2",
                "value-change:" + announcementId + ":3",
                "value-change:" + announcementId + ":4");
    }

    /** 원천이 비워 둔 것으로 기록된 핵심 항목이 후속 전체 수집에서 채워지면 사건으로 기록하고, 수집 보강은 기록하지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #236 뒤늦게 채워진 핵심 정보의 구분")
    void lateFilledValuesAreRecordedOnlyWhenTheSourceHadLeftThemEmpty() {
        // TODO(강영훈, #236): MissingField의 구조화된 종류(SOURCE_OMITTED·COLLECTION_INCOMPLETE·UNPARSEABLE) 추가 뒤 활성화합니다.
        //   - 대기 시간 같은 임의 기준은 쓰지 않습니다(07 구현 명세).

        // Given: 최초 수집에서 분양가가 원천 누락으로 기록된 공고와, 부분 수집(LH 상세 실패)으로 공급 세대수가 비어 있던 공고가 있습니다.

        // When: 두 공고를 각각 후속 전체 수집하고 값이 채워집니다.

        // Then: 분양가 채움은 PRICE 분류의 사건 한 건으로 기록되고, 공급 세대수 채움은 사건이 기록되지 않습니다. 최초 수집은 사건이 아닙니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 부분 수집은 정정 사건으로 기록하지 않는지 확인합니다. */
    @Test
    void incompleteCollectionsAreNotRecordedAsCorrections() {
        importService.apply(complete(notice(LocalDate.of(2026, 11, 24), 1_827_000_000L, 51),
                Instant.parse("2026-12-08T00:00:00Z")));

        importService.apply(batch(notice(LocalDate.of(2026, 11, 25), 1_900_000_000L, 40),
                Instant.parse("2026-12-08T02:00:00Z"), Outcome.PARTIAL));

        assertThat(outboxCount()).isZero();
    }

    /** 취소가 확정된 공고에는 정정 사건을 만들지 않는지 확인합니다. */
    @Test
    void canceledAnnouncementsDoNotRecordCorrections() {
        importService.apply(complete(notice(LocalDate.of(2026, 11, 24), 1_827_000_000L, 51),
                Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId("2026000560");
        jdbc.update("""
                update announcement
                   set source_status = 'CANCELED_CONFIRMED',
                       cancellation_evidence = jsonb_build_object(
                           'key', jsonb_build_object(
                               'houseManageNo', house_manage_no,
                               'noticeNo', notice_no),
                           'officialUrl', 'https://example.org/cancellations/2026000560',
                           'publishedOn', '2026-11-14',
                           'verifiedAt', '2026-12-08T00:00:00Z',
                           'entireNotice', true)
                 where id = ?
                """, announcementId);

        importService.apply(complete(notice(LocalDate.of(2026, 11, 25), 1_827_000_000L, 51),
                Instant.parse("2026-12-08T02:00:00Z")));

        assertThat(outboxCount()).isZero();
    }

    /** 제목만 바뀐 전체 수집은 지문이 달라도 정정 사건으로 기록하지 않는지 확인합니다. */
    @Test
    void titleOnlyChangeIsNotRecordedAsCorrection() {
        Notice original = notice(LocalDate.of(2026, 11, 24), 1_827_000_000L, 51);
        importService.apply(complete(original, Instant.parse("2026-12-08T00:00:00Z")));
        Notice renamed = new Notice(
                original.key(), "해링턴 플레이스 문래 수정", original.region(), original.noticeDate(),
                original.officialUrl(), original.sourceAddress(), original.housingClassification(),
                original.housingAreaCodes(), original.models(), original.schedules(), original.missingFields());

        importService.apply(complete(renamed, Instant.parse("2026-12-08T02:00:00Z")));

        assertThat(outboxCount()).isZero();
    }

    /** 원천이 이전 공고 번호를 준 정정공고는 계보로 연결하고 정정 사건을 남기는지 확인합니다. */
    @Test
    void lineageCorrectionIsLinkedAndRecorded() {
        importService.apply(complete(notice("21641", "원본 공고", null), Instant.parse("2026-12-08T00:00:00Z")));
        importService.apply(complete(notice("21665", "정정 공고", "21641"), Instant.parse("2026-12-08T01:00:00Z")));

        Long previousId = announcementId("21641");
        Long replacementId = announcementId("21665");
        assertThat(jdbc.queryForObject(
                "select superseded_by_announcement_id from announcement where id = ?", Long.class, previousId))
                .isEqualTo(replacementId);
        assertThat(jdbc.queryForObject(
                "select lineage_linked from correction_incident_outbox where announcement_id = ?",
                Boolean.class, replacementId))
                .isTrue();
        assertThat(jdbc.queryForObject(
                "select evidence_reference from correction_incident_outbox where announcement_id = ?",
                String.class, replacementId))
                .isEqualTo("lineage:21641:21665");

        importService.apply(complete(notice("21665", "정정 공고", "21641"), Instant.parse("2026-12-08T02:00:00Z")));
        assertThat(jdbc.queryForObject(
                "select count(*) from correction_incident_outbox where announcement_id = ?",
                Integer.class, replacementId))
                .isEqualTo(1);
    }

    /** 원천 날짜를 읽지 못해 접수 일정이 빠진 전체 수집은 일정 삭제로 보고 정정 사건을 만들지 않는지 확인합니다. */
    @Test
    void parseFailedReceiptScheduleIsNotRecordedAsDeletion() {
        Notice original = noticeWithSchedule(
                "2026000560", "해링턴 플레이스 문래", null,
                "GENERAL_RANK1_LOCAL", LocalDate.of(2026, 11, 24), 1_827_000_000L, 51, List.of());
        importService.apply(complete(original, Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId("2026000560");

        Notice parseFailed = noticeWithSchedule(
                "2026000560", "해링턴 플레이스 문래", null,
                null, null, 1_827_000_000L, 51,
                List.of(new MissingField("GNRL_RNK1_CRSPAREA_RCPTDE", "날짜 형식을 해석할 수 없습니다: bad")));
        importService.apply(complete(parseFailed, Instant.parse("2026-12-08T01:00:00Z")));

        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ? and event_key = ?",
                Integer.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where announcement_id = ? and event_key = ?",
                LocalDate.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(outboxCount()).isZero();
    }

    /** 부분 수집이 확인된 값을 덮지 않아, 이후 같은 값의 전체 수집에서 정정이 기록되는지 확인합니다. */
    @Test
    void partialOverwriteDoesNotHideLaterCompleteCorrection() {
        importService.apply(complete(notice(LocalDate.of(2026, 11, 24), 1_827_000_000L, 51),
                Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId("2026000560");

        importService.apply(batch(notice(LocalDate.of(2026, 11, 25), 1_900_000_000L, 40),
                Instant.parse("2026-12-08T01:00:00Z"), Outcome.PARTIAL));

        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where announcement_id = ?",
                LocalDate.class, announcementId))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(jdbc.queryForObject(
                "select top_price_won from housing_model where announcement_id = ?",
                Long.class, announcementId))
                .isEqualTo(1_827_000_000L);
        assertThat(jdbc.queryForObject(
                "select household_count from housing_model_supply where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(51);
        assertThat(outboxCount()).isZero();

        importService.apply(complete(notice(LocalDate.of(2026, 11, 25), 1_900_000_000L, 40),
                Instant.parse("2026-12-08T02:00:00Z")));

        assertThat(outboxCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select change_categories::text from correction_incident_outbox where announcement_id = ?",
                String.class, announcementId))
                .contains("SCHEDULE")
                .contains("PRICE")
                .contains("SUPPLY_VOLUME");

        importService.apply(complete(mismatchNotice("2026000561", 1_827_000_000L, 51, false),
                Instant.parse("2026-12-08T03:00:00Z")));
        Long mismatchId = announcementId("2026000561");
        importService.apply(complete(mismatchNotice("2026000561", 1_900_000_000L, 40, true),
                Instant.parse("2026-12-08T04:00:00Z")));
        assertThat(jdbc.queryForObject(
                "select top_price_won from housing_model where announcement_id = ?",
                Long.class, mismatchId))
                .isEqualTo(1_827_000_000L);
        assertThat(jdbc.queryForObject(
                "select count(*) from correction_incident_outbox where announcement_id = ?",
                Integer.class, mismatchId))
                .isZero();

        importService.apply(complete(notice("2026000561", "해링턴 플레이스 문래", null,
                        LocalDate.of(2026, 11, 25), 1_900_000_000L, 40),
                Instant.parse("2026-12-08T05:00:00Z")));
        assertThat(jdbc.queryForObject(
                "select count(*) from correction_incident_outbox where announcement_id = ?",
                Integer.class, mismatchId))
                .isEqualTo(1);
    }

    /** 정정본이 원본보다 먼저 들어와도, 원본 수집 시점에 계보를 연결하고 정정 사건을 남기는지 확인합니다. */
    @Test
    void laterOriginalLinksWaitingReplacementWithoutReimport() {
        importService.apply(complete(notice("21665", "정정 공고", "21641"), Instant.parse("2026-12-08T00:00:00Z")));
        Long replacementId = announcementId("21665");
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where house_manage_no = ?", Integer.class, "21641"))
                .isZero();
        assertThat(outboxCount()).isZero();

        importService.apply(complete(notice("21641", "원본 공고", null), Instant.parse("2026-12-08T01:00:00Z")));

        Long previousId = announcementId("21641");
        assertThat(jdbc.queryForObject(
                "select superseded_by_announcement_id from announcement where id = ?", Long.class, previousId))
                .isEqualTo(replacementId);
        assertThat(jdbc.queryForObject(
                "select lineage_linked from correction_incident_outbox where announcement_id = ?",
                Boolean.class, replacementId))
                .isTrue();
        assertThat(jdbc.queryForObject(
                "select evidence_reference from correction_incident_outbox where announcement_id = ?",
                String.class, replacementId))
                .isEqualTo("lineage:21641:21665");
        assertThat(outboxCount()).isEqualTo(1);
    }

    /** 정정본 재수집에서 값 변경과 계보 연결이 같이 되면 계보 사건만 남기는지 확인합니다. */
    @Test
    void lineageCorrectionWinsOverSameRevisionValueChange() {
        importService.apply(complete(notice("21641", "원본 공고", null), Instant.parse("2026-12-08T00:00:00Z")));
        importService.apply(batch(notice("21665", "정정 공고", "21641"),
                Instant.parse("2026-12-08T01:00:00Z"), Outcome.PARTIAL));
        Long replacementId = announcementId("21665");
        assertThat(jdbc.queryForObject(
                "select superseded_by_announcement_id from announcement where house_manage_no = ?",
                Long.class, "21641"))
                .isNull();
        assertThat(outboxCount()).isZero();

        importService.apply(complete(notice("21665", "정정 공고", "21641",
                        LocalDate.of(2026, 11, 25), 1_827_000_000L, 51),
                Instant.parse("2026-12-08T02:00:00Z")));

        assertThat(jdbc.queryForObject(
                "select superseded_by_announcement_id from announcement where house_manage_no = ?",
                Long.class, "21641"))
                .isEqualTo(replacementId);
        assertThat(jdbc.queryForObject(
                "select count(*) from correction_incident_outbox where announcement_id = ?",
                Integer.class, replacementId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select lineage_linked from correction_incident_outbox where announcement_id = ?",
                Boolean.class, replacementId))
                .isTrue();
        assertThat(jdbc.queryForObject(
                "select evidence_reference from correction_incident_outbox where announcement_id = ?",
                String.class, replacementId))
                .isEqualTo("lineage:21641:21665");
        assertThat(jdbc.queryForList(
                "select evidence_reference from correction_incident_outbox", String.class))
                .noneMatch(reference -> reference.startsWith("value-change:"));
    }

    /** 오탈자뿐이라는 근거가 없는 정정은 제외하지 않고 일반 정정 알림을 보내는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 오탈자 근거가 없는 정정의 일반 알림 유지")
    void correctionWithoutTypoOnlyEvidenceKeepsTheGeneralNotice() {
        // TODO(심민승, #187): 확정된 정정 사건이 오탈자뿐이라는 근거 없이 소비될 때 알림 행을 조회합니다.
        //   - 일정·분양가·공급 세대수가 그대로라는 사실만으로 오탈자뿐이라고 판단하지 않습니다.

        // Given: 분류가 비어 있거나 OTHER뿐인 확정 정정 사건이 있고, 오탈자뿐이라는 근거는 없습니다.

        // When: 정정 알림 소비자가 사건을 처리합니다.

        // Then: 일반 정정 알림이 만들어집니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 분류가 빈 목록·OTHER뿐·null인 확정 정정도 변경 내용을 추측하지 않는 일반 안내 알림으로 보내는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 분류를 알 수 없는 정정의 일반 안내 알림")
    void unclassifiedCorrectionCreatesGenericNotification() {
        // TODO(심민승, #187): 정정 알림 소비자의 처리 결과를 확인합니다.
        //   - 분류 3가지(빈 목록·OTHER뿐·null) 각각에 대해 notification 행과 안내 문구를 조회합니다.

        // Given: 분류가 빈 목록·OTHER뿐·null인 확정 정정 3건과 각 공고의 즐겨찾기 회원이 있습니다.

        // When: 소비자가 각 정정을 처리합니다.

        // Then: 회원마다 알림이 한 건씩 만들어지고, 문구는 "공고가 정정됐습니다. 정확한 변경 내용은 공식 공고 원문을 확인해 주세요."이며 변경 항목을 적지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 분류가 SCHEDULE이면 일정 정정 문구로 한 번만 알리고, 같은 사건을 다시 처리해도 늘지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 분류별 정정 알림과 중복 방지")
    void classifiedCorrectionNotifiesOnceWithItsCategory() {
        // TODO(심민승, #187): 같은 사건을 두 번 처리해 notification 행 수를 확인합니다.
        //   - 알림 고유 제약(회원·correction_incident_key)이 중복을 막는지 함께 조회합니다.

        // Given: 분류가 SCHEDULE인 확정 정정과 즐겨찾기 회원이 있습니다.

        // When: 같은 정정 사건을 두 번 처리합니다.

        // Then: 알림은 한 건이고 일정 정정 문구입니다.
        fail("기능 구현 후 활성화합니다.");
    }

    private int outboxCount() {
        return jdbc.queryForObject("select count(*) from correction_incident_outbox", Integer.class);
    }

    private List<String> references(long announcementId) {
        return jdbc.queryForList("""
                select evidence_reference from correction_incident_outbox
                 where announcement_id = ? order by announcement_revision
                """, String.class, announcementId);
    }

    private Long announcementId(String noticeNo) {
        return jdbc.queryForObject(
                "select id from announcement where source = ? and house_manage_no = ? and notice_no = ?",
                Long.class, "CHEONGYAKHOME", noticeNo, noticeNo);
    }

    private static AnnouncementBatch complete(Notice notice, Instant observedAt) {
        return batch(notice, observedAt, Outcome.COMPLETE);
    }

    private static AnnouncementBatch batch(Notice notice, Instant observedAt, Outcome outcome) {
        return new AnnouncementBatch(
                "CHEONGYAKHOME",
                new Scope("정정-정책", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울")),
                observedAt,
                new Evidence(outcome, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(notice),
                List.of());
    }

    private static Notice notice(LocalDate receiptOn, long priceWon, int households) {
        return notice("2026000560", "해링턴 플레이스 문래", null, receiptOn, priceWon, households);
    }

    private static Notice notice(String noticeNo, String title, String beforeSourceNoticeNo) {
        return notice(noticeNo, title, beforeSourceNoticeNo, LocalDate.of(2026, 11, 24), 1_827_000_000L, 51);
    }

    private static Notice notice(String noticeNo, String title, String beforeSourceNoticeNo,
                                 LocalDate receiptOn, long priceWon, int households) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("SUPLY_HSHLDCO", households);
        RecruitmentMetadata recruitment = beforeSourceNoticeNo == null ? null
                : new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.MAIN, null,
                beforeSourceNoticeNo, null);
        return new Notice(
                new SourceKey(noticeNo, noticeNo),
                title,
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/notices/" + noticeNo,
                "서울특별시 영등포구 문래동",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), priceWon, 0, counts)),
                List.of(new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        receiptOn, receiptOn)),
                List.of(),
                recruitment);
    }

    private static Notice noticeWithSchedule(String noticeNo, String title, String beforeSourceNoticeNo,
                                             String scheduleKey, LocalDate receiptOn, long priceWon, int households,
                                             List<MissingField> missingFields) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("SUPLY_HSHLDCO", households);
        RecruitmentMetadata recruitment = beforeSourceNoticeNo == null ? null
                : new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.MAIN, null,
                beforeSourceNoticeNo, null);
        List<ScheduleSlot> schedules = scheduleKey == null ? List.of()
                : List.of(new ScheduleSlot(scheduleKey, "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                receiptOn, receiptOn));
        return new Notice(
                new SourceKey(noticeNo, noticeNo),
                title,
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/notices/" + noticeNo,
                "서울특별시 영등포구 문래동",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), priceWon, 0, counts)),
                schedules,
                missingFields,
                recruitment);
    }

    private static Notice mismatchNotice(String noticeNo, long priceWon, int households, boolean mismatch) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("SUPLY_HSHLDCO", households);
        int specialTotal = mismatch ? 120 : 0;
        return new Notice(
                new SourceKey(noticeNo, noticeNo),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/notices/" + noticeNo,
                "서울특별시 영등포구 문래동",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), priceWon, specialTotal, counts)),
                List.of(new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        mismatch ? LocalDate.of(2026, 11, 25) : LocalDate.of(2026, 11, 24),
                        mismatch ? LocalDate.of(2026, 11, 25) : LocalDate.of(2026, 11, 24))),
                List.of());
    }
}
