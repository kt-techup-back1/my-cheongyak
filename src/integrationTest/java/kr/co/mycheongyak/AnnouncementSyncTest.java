package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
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
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * 수집·재수집 상태 전이의 인수 테스트(담당: 강영훈). 외부 API는 대역을 쓰고 {@code fixtures/s06.json}을 단계대로 적용합니다.
 * 기대값의 계약 일치는 {@code GuidedFixtureContractTest}가 검사하며 그 검사는 지우지 않습니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: {@code AnnouncementImportService.apply}에 넘길 AnnouncementBatch를 테스트에서 직접 만듭니다.
 * 빈 DB에서 최초 수집하면 ID가 새로 생기므로 s06의 1024·4103 대신 최초 수집에서 생긴 ID를 기억해 비교합니다.
 * 테스트끼리 DB를 공유하므로 시작할 때 announcement와 announcement_import_batch를 비웁니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementSyncTest {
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

    /** S06 initial → repeat: ID·revision 유지, lastSeenAt만 갱신. */
    @Test
    void repeatedImportKeepsIdsAndRevision() {
        // Given: 문래 원천 키(2026000560, 2026000560)의 Notice 1건을 담은 COMPLETE 배치를 만든다.
        //   값은 fixtures/munrae.sql을 참고하고 주택형 01(084.9409A)과 일정 PRIORITY_1_RECEIPT:LOCAL(2026-11-24)을 넣는다.
        //   두 번째 배치는 내용이 같고 observedAt만 더 늦다. s06의 initial → repeat에 해당한다.
        clearAnnouncementTables();
        Notice notice = munraeNotice();
        Instant firstObservedAt = Instant.parse("2026-12-08T00:00:00Z");
        Instant secondObservedAt = Instant.parse("2026-12-08T01:00:00Z");
        AnnouncementBatch firstBatch = completeBatch(notice, firstObservedAt);
        AnnouncementBatch secondBatch = completeBatch(notice, secondObservedAt);

        // When: apply를 두 번 차례로 호출한다.
        SyncResult first = importService.apply(firstBatch);
        Long announcementId = jdbc.queryForObject(
                "select id from announcement where source = ? and house_manage_no = ? and notice_no = ?",
                Long.class, "CHEONGYAKHOME", "2026000560", "2026000560");
        List<Long> modelIds = jdbc.queryForList(
                "select id from housing_model where announcement_id = ? order by id", Long.class, announcementId);
        List<Long> supplyIds = jdbc.queryForList(
                "select id from announcement_supply where announcement_id = ? order by id",
                Long.class, announcementId);
        List<Long> scheduleIds = jdbc.queryForList(
                "select id from announcement_schedule where announcement_id = ? order by id",
                Long.class, announcementId);
        OffsetDateTime updatedAtAfterFirst = jdbc.queryForObject(
                "select updated_at from announcement where id = ?", OffsetDateTime.class, announcementId);

        SyncResult second = importService.apply(secondBatch);

        // Then:
        //   - 첫 SyncResult는 inserted 1, 두 번째는 unchanged 1이고 inserted·revised는 0이다. missing·canceled는 0이다.
        assertThat(first).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        assertThat(second).isEqualTo(new SyncResult(0, 0, 1, 0, 0));

        //   - announcement·housing_model·announcement_supply·announcement_schedule의 행 수와 ID가 두 번째에도 그대로다.
        assertThat(jdbc.queryForObject("select count(*) from announcement", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                "select id from housing_model where announcement_id = ? order by id", Long.class, announcementId))
                .isEqualTo(modelIds);
        assertThat(jdbc.queryForList(
                "select id from announcement_supply where announcement_id = ? order by id",
                Long.class, announcementId))
                .isEqualTo(supplyIds);
        assertThat(jdbc.queryForList(
                "select id from announcement_schedule where announcement_id = ? order by id",
                Long.class, announcementId))
                .isEqualTo(scheduleIds);
        assertThat(modelIds).isNotEmpty();
        assertThat(supplyIds).isNotEmpty();
        assertThat(scheduleIds).isNotEmpty();

        //   - revision은 1, source_status는 ACTIVE, updated_at은 그대로이고 last_seen_at만 두 번째 observedAt으로 바뀐다.
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(
                "select updated_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isEqualTo(updatedAtAfterFirst);
        assertThat(jdbc.queryForObject(
                "select last_seen_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isEqualTo(OffsetDateTime.parse("2026-12-08T01:00:00Z"));
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where announcement_id = ? and event_key = ?",
                LocalDate.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL"))
                .isEqualTo(LocalDate.of(2026, 11, 24));

        //   - announcement_import_batch에는 실행마다 1행씩 남는다.
        assertThat(jdbc.queryForObject("select count(*) from announcement_import_batch", Integer.class))
                .isEqualTo(2);
    }

    /**
     * 일정 날짜 정정: 지문 변경으로 REVISED, 같은 event_key의 일정 ID는 유지됨(#64).
     */
    @Test
    void revisesWhenScheduleDateChangesButKeepsScheduleId() {
        // Given: 문래 Notice를 최초 저장한 뒤, 같은 일정 키의 날짜만 2026-11-25로 바꾼 배치를 준비한다.
        clearAnnouncementTables();
        Notice initial = munraeNotice(LocalDate.of(2026, 11, 24));
        SyncResult first = importService.apply(completeBatch(initial, Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = jdbc.queryForObject(
                "select id from announcement where source = ? and house_manage_no = ? and notice_no = ?",
                Long.class, "CHEONGYAKHOME", "2026000560", "2026000560");
        Long scheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL");
        OffsetDateTime updatedAtAfterFirst = jdbc.queryForObject(
                "select updated_at from announcement where id = ?", OffsetDateTime.class, announcementId);
        Notice corrected = munraeNotice(LocalDate.of(2026, 11, 25));

        // When: 날짜가 정정된 배치를 apply한다.
        SyncResult second = importService.apply(completeBatch(corrected, Instant.parse("2026-12-08T02:00:00Z")));

        // Then: revised 1, revision 2, starts_on 갱신, 일정 ID·공고 ID 유지, updated_at도 갱신된다.
        assertThat(first).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        assertThat(second).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where id = ?", LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL"))
                .isEqualTo(scheduleId);
        assertThat(jdbc.queryForObject(
                "select updated_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isNotEqualTo(updatedAtAfterFirst)
                .isEqualTo(OffsetDateTime.parse("2026-12-08T02:00:00Z"));
    }

    /**
     * apply가 announcement_import_batch에 범위·완전성 증거 필드를 저장하는지 확인함(#64).
     */
    @Test
    void savesExecutionEvidenceFields() {
        // Given: COMPLETE 증거와 명시적 Scope·PageEvidence를 담은 배치
        clearAnnouncementTables();
        Notice notice = munraeNotice(LocalDate.of(2026, 11, 24));
        Instant observedAt = Instant.parse("2026-12-08T03:00:00Z");
        var batch = new AnnouncementBatch(
                "CHEONGYAKHOME",
                new Scope("청약홈-문래-s06", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울")),
                observedAt,
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true))),
                List.of(notice),
                List.of());

        // When
        importService.apply(batch);

        // Then: outcome·scope_key·건수·query_scope·page_evidence가 배치 값과 같다.
        assertThat(jdbc.queryForObject("select count(*) from announcement_import_batch", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select source from announcement_import_batch", String.class))
                .isEqualTo("CHEONGYAKHOME");
        assertThat(jdbc.queryForObject("select scope_key from announcement_import_batch", String.class))
                .isEqualTo("청약홈-문래-s06");
        assertThat(jdbc.queryForObject("select outcome from announcement_import_batch", String.class))
                .isEqualTo("COMPLETE");
        assertThat(jdbc.queryForObject("select received_row_count from announcement_import_batch", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select distinct_source_key_count from announcement_import_batch", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select expected_row_count from announcement_import_batch", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count_basis from announcement_import_batch", String.class))
                .isEqualTo("matchCount");
        assertThat(jdbc.queryForObject("select observed_at from announcement_import_batch", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.parse("2026-12-08T03:00:00Z"));

        var json = JsonMapper.builder().build();
        var queryScope = json.readTree(jdbc.queryForObject(
                "select query_scope::text from announcement_import_batch", String.class));
        assertThat(queryScope.get("from").asString()).isEqualTo("2026-11-01");
        assertThat(queryScope.get("to").asString()).isEqualTo("2026-12-01");
        assertThat(queryScope.get("regions").isArray()).isTrue();
        assertThat(queryScope.get("regions").size()).isEqualTo(1);
        assertThat(queryScope.get("regions").get(0).asString()).isEqualTo("서울");

        var pageEvidence = json.readTree(jdbc.queryForObject(
                "select page_evidence::text from announcement_import_batch", String.class));
        assertThat(pageEvidence.isArray()).isTrue();
        assertThat(pageEvidence.get(0).get("page").asInt()).isEqualTo(1);
        assertThat(pageEvidence.get(0).get("receivedRows").asInt()).isEqualTo(1);
        assertThat(pageEvidence.get(0).get("succeeded").asBoolean()).isTrue();
    }

    /**
     * 양수였던 공급량이 전량 0으로 정정돼도 기존 공급 ID를 유지하고 수량을 0(CONFIRMED)으로 갱신함(#64 리뷰).
     */
    @Test
    void updatesExistingSupplyQuantitiesWhenCorrectedToZero() {
        // Given: 일반공급 51세대로 최초 저장
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        assertThat(jdbc.queryForObject(
                """
                        select hms.household_count from housing_model_supply hms
                        join housing_model hm on hm.id = hms.housing_model_id
                        where hms.announcement_id = ? and hms.supply_id = ? and hm.model_key = ?
                        """,
                Integer.class, announcementId, generalSupplyId, "01"))
                .isEqualTo(51);

        // When: 매핑된 원천 수량을 모두 0으로 정정
        Map<String, Integer> zeroCounts = munraeSourceCounts();
        zeroCounts.replaceAll((key, value) -> 0);
        Notice corrected = munraeNotice(LocalDate.of(2026, 11, 24), zeroCounts, List.of(
                new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))));
        SyncResult result = importService.apply(completeBatch(corrected, Instant.parse("2026-12-08T04:00:00Z")));

        // Then: 공급 ID 유지, 수량 0·CONFIRMED, 신규 공급 유형은 생기지 않음
        assertThat(result.revised()).isEqualTo(1);
        assertThat(supplyId(announcementId, "GENERAL")).isEqualTo(generalSupplyId);
        assertThat(jdbc.queryForObject(
                """
                        select hms.household_count from housing_model_supply hms
                        join housing_model hm on hm.id = hms.housing_model_id
                        where hms.announcement_id = ? and hms.supply_id = ? and hm.model_key = ?
                        """,
                Integer.class, announcementId, generalSupplyId, "01"))
                .isEqualTo(0);
        assertThat(jdbc.queryForObject(
                """
                        select hms.status from housing_model_supply hms
                        join housing_model hm on hm.id = hms.housing_model_id
                        where hms.announcement_id = ? and hms.supply_id = ? and hm.model_key = ?
                        """,
                String.class, announcementId, generalSupplyId, "01"))
                .isEqualTo("CONFIRMED");
    }

    /**
     * 기존 공급의 원천이 null 또는 키 누락으로 바뀌면 공급 ID는 유지하고 상태만 SOURCE_EMPTY·UNVERIFIED_MAPPING으로 갱신함.
     */
    @Test
    void updatesExistingSupplyQuantitiesWhenSourceBecomesNullOrMissing() {
        // Given
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        Long multiChildSupplyId = supplyId(announcementId, "MULTI_CHILD");

        // When: GENERAL은 명시 null, MULTI_CHILD는 키 제거. 다른 양수 유형은 유지해 공고가 개정되게 함.
        Map<String, Integer> counts = munraeSourceCounts();
        counts.put("SUPLY_HSHLDCO", null);
        counts.remove("MNYCH_HSHLDCO");
        Notice corrected = munraeNotice(LocalDate.of(2026, 11, 24), counts, List.of(
                new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))));
        importService.apply(completeBatch(corrected, Instant.parse("2026-12-08T04:10:00Z")));

        // Then
        assertThat(supplyId(announcementId, "GENERAL")).isEqualTo(generalSupplyId);
        assertThat(supplyId(announcementId, "MULTI_CHILD")).isEqualTo(multiChildSupplyId);
        assertThat(jdbc.queryForObject(
                """
                        select hms.household_count from housing_model_supply hms
                        where hms.announcement_id = ? and hms.supply_id = ?
                        """,
                Integer.class, announcementId, generalSupplyId))
                .isNull();
        assertThat(jdbc.queryForObject(
                """
                        select hms.status from housing_model_supply hms
                        where hms.announcement_id = ? and hms.supply_id = ?
                        """,
                String.class, announcementId, generalSupplyId))
                .isEqualTo("SOURCE_EMPTY");
        assertThat(jdbc.queryForObject(
                """
                        select hms.household_count from housing_model_supply hms
                        where hms.announcement_id = ? and hms.supply_id = ?
                        """,
                Integer.class, announcementId, multiChildSupplyId))
                .isNull();
        assertThat(jdbc.queryForObject(
                """
                        select hms.status from housing_model_supply hms
                        where hms.announcement_id = ? and hms.supply_id = ?
                        """,
                String.class, announcementId, multiChildSupplyId))
                .isEqualTo("UNVERIFIED_MAPPING");
    }

    /**
     * 일정에만 있는 공급 유형은 신규 등록하지 않음. 등록된 공급에만 일정을 연결함.
     */
    @Test
    void doesNotRegisterSupplyTypeFromScheduleAlone() {
        // Given: 원천 수량은 비어 있고, 일정만 GENERAL을 가리킴
        clearAnnouncementTables();
        Notice notice = munraeNotice(
                LocalDate.of(2026, 11, 24),
                Map.of(),
                List.of(new ScheduleSlot(
                        "PRIORITY_1_RECEIPT:LOCAL",
                        "GENERAL",
                        "PRIORITY_1_RECEIPT",
                        "LOCAL",
                        LocalDate.of(2026, 11, 24),
                        LocalDate.of(2026, 11, 24))));

        // When
        importService.apply(completeBatch(notice, Instant.parse("2026-12-08T04:20:00Z")));
        Long announcementId = announcementId();

        // Then: 공급 행 없음, 일정은 저장되지만 supply_id는 null
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_supply where announcement_id = ?",
                Integer.class, announcementId))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select supply_id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL"))
                .isNull();
    }

    /**
     * 신생아 검산 필수 필드가 하나라도 없으면, 나머지 합이 총계와 같아도 NEWBORN을 등록하지 않음.
     */
    @Test
    void doesNotRegisterNewbornWhenAuditFieldMissing() {
        // Given: TRANSR 키를 빼고 나머지 합은 specialHouseholdTotal(59)과 같음
        clearAnnouncementTables();
        Map<String, Integer> counts = munraeSourceCounts();
        counts.remove("TRANSR_INSTT_ENFSN_HSHLDCO");
        Notice notice = munraeNotice(LocalDate.of(2026, 11, 24), counts, List.of(
                new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))));

        // When
        importService.apply(completeBatch(notice, Instant.parse("2026-12-08T04:30:00Z")));
        Long announcementId = announcementId();

        // Then: GENERAL 등은 등록되고 NEWBORN만 없음
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_supply where announcement_id = ? and type = ?",
                Integer.class, announcementId, "GENERAL"))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_supply where announcement_id = ? and type = ?",
                Integer.class, announcementId, "NEWBORN"))
                .isZero();
    }

    /** S06 partialFailure·duplicatePages·outsideScope: 상태 유지. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void incompleteEvidenceKeepsExistingState() {
        // TODO(강영훈, #65): [수집 3] 부분 실패·중복 페이지·범위 밖 입력을 적용한다.

        // Given: 위 테스트의 initial 배치를 적용해 둔다. 이어서 적용할 배치는 모두 공고 목록에서 문래 공고를 뺀다.
        //   (넣어 두면 누락 처리가 잘못돼도 통과한다.)
        //   - partialFailure: outcome PARTIAL(또는 FAILED), 실패한 페이지(succeeded=false)를 증거에 둔다.
        //   - duplicatePages: outcome PARTIAL, receivedRows가 distinctKeys보다 크다.
        //   - outsideScope: outcome COMPLETE이지만 Scope의 기간이 공고일 2026-11-13을 포함하지 않는다.
        // When: 배치마다 apply를 호출한다.
        // Then: 매번 source_status ACTIVE, revision 1, 일정 startsOn 2026-11-24, last_seen_at 그대로이고 missing은 0이다.
        //   행이 삭제되지 않는다. 실패하면 markMissing의 outcome·조회 범위 조건을 본다.

        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /** S06 completeMissing → reappears → dateCorrection. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void completeImportMarksMissingAndRestoresOnReappearance() {
        // TODO(강영훈, #65): [수집 3] 상태·revision과 날짜 정정 후 같은 일정 ID를 확인한다.

        // Given: initial 배치를 적용하고 공고 ID와 1순위 해당지역 일정 ID를 기억한다.
        // When: 아래 배치를 차례로 apply한다. Scope는 initial과 같게 둔다.
        //   - completeMissing: COMPLETE인데 문래 공고가 없다.
        //   - reappears: initial과 같은 내용의 문래 공고가 다시 온다.
        //   - dateCorrection: 같은 일정 키의 날짜를 2026-11-25로 바꾼다. 종료일도 시작일 이상이어야 한다(DB CHECK).
        // Then:
        //   - completeMissing: MISSING_UNCONFIRMED, revision 2, missing 1, notice_fingerprint는 그대로다.
        //   - reappears: ACTIVE, revision 3.
        //   - dateCorrection: ACTIVE, revision 4, startsOn 2026-11-25이고 일정 ID는 처음과 같다.
        //   - 세 단계 모두 공고 ID가 같다.

        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /** S06 partialCancellation·officialCancellation·재등장. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void onlyReviewedEntireCancellationChangesNoticeState() {
        // TODO(강영훈, #65): [수집 3] 부분 취소는 유지, 전체 취소는 CANCELED_CONFIRMED와 근거 저장, 재등장 후에도 유지를 확인한다.

        // Given: s06의 initial → completeMissing → reappears → dateCorrection을 적용해 revision 4를 만든다.
        //   취소 근거는 fixtures/s06.json의 cancellationEvidence 값으로 Cancellation을 만든다.
        // When: 아래 배치를 차례로 apply한다. 공고 내용은 dateCorrection과 같게 둔다(다르면 revision이 따로 오른다).
        //   - partialCancellation: entireNotice=false 근거.
        //   - officialCancellation: entireNotice=true 근거.
        //   - reappearsAfterCancellation: 취소 근거 없이 같은 공고만 다시 보낸다.
        // Then:
        //   - 부분 취소: ACTIVE, revision 4, canceled 0.
        //   - 전체 취소: CANCELED_CONFIRMED, revision 5, canceled 1. cancellation_evidence에 원천 키·officialUrl·
        //     publishedOn·verifiedAt·entireNotice가 저장된다.
        //   - 재등장: CANCELED_CONFIRMED, revision 5 그대로다.
        //   - 상세 API의 cancellationNoticeUrl이 전체 취소의 officialUrl이다.
        //     목록 제외는 [공고 1], 분석 NOTICE_CANCELED는 [자격 2] 테스트에서 확인한다.

        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /**
     * 문래 표본(fixtures/munrae.sql)을 참고한 Notice 1건.
     * 주택형 01과 1순위 해당지역 일정만 넣어 [수집 2] 멱등성·ID 유지를 검증함.
     */
    private static Notice munraeNotice() {
        return munraeNotice(LocalDate.of(2026, 11, 24));
    }

    /**
     * 문래 Notice에서 1순위 해당지역 일정 날짜만 바꾼 변형.
     * 날짜 정정 시 같은 event_key로 ID가 유지되는지 확인할 때 씀.
     */
    private static Notice munraeNotice(LocalDate priority1LocalOn) {
        return munraeNotice(
                priority1LocalOn,
                munraeSourceCounts(),
                List.of(new ScheduleSlot(
                        "PRIORITY_1_RECEIPT:LOCAL",
                        "GENERAL",
                        "PRIORITY_1_RECEIPT",
                        "LOCAL",
                        priority1LocalOn,
                        priority1LocalOn)));
    }

    private static Notice munraeNotice(LocalDate priority1LocalOn, Map<String, Integer> counts,
                                       List<ScheduleSlot> schedules) {
        return new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/"
                        + "%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L, 59, counts)),
                schedules,
                List.of());
    }

    /**
     * 문래 주택형 01의 원천 수량. 신생아 검산 필수 필드(이관기관 강제 포함)를 모두 넣음.
     */
    private static Map<String, Integer> munraeSourceCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("SUPLY_HSHLDCO", 51);
        counts.put("INSTT_RECOMEND_HSHLDCO", 11);
        counts.put("MNYCH_HSHLDCO", 11);
        counts.put("NWWDS_HSHLDCO", 16);
        counts.put("OLD_PARNTS_SUPORT_HSHLDCO", 3);
        counts.put("LFE_FRST_HSHLDCO", 7);
        counts.put("NWBB_HSHLDCO", 11);
        counts.put("TRANSR_INSTT_ENFSN_HSHLDCO", 0);
        return counts;
    }

    private Long announcementId() {
        return jdbc.queryForObject(
                "select id from announcement where source = ? and house_manage_no = ? and notice_no = ?",
                Long.class, "CHEONGYAKHOME", "2026000560", "2026000560");
    }

    private Long supplyId(Long announcementId, String type) {
        return jdbc.queryForObject(
                "select id from announcement_supply where announcement_id = ? and type = ?",
                Long.class, announcementId, type);
    }

    /**
     * COMPLETE 증거와 문래 Notice 1건을 담은 배치를 만듦. cancellations는 비워 #64 경로만 탐.
     */
    private static AnnouncementBatch completeBatch(Notice notice, Instant observedAt) {
        return new AnnouncementBatch(
                "CHEONGYAKHOME",
                new Scope("청약홈-문래-s06", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울")),
                observedAt,
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true))),
                List.of(notice),
                List.of());
    }

    /**
     * 테스트끼리 DB를 공유하므로 공고 그래프와 수집 실행 증거를 비움.
     * FK 때문에 하위 테이블부터 지움.
     */
    private void clearAnnouncementTables() {
        jdbc.update("delete from housing_model_supply");
        jdbc.update("delete from announcement_schedule");
        jdbc.update("delete from housing_model");
        jdbc.update("delete from announcement_supply");
        jdbc.update("delete from notice_complex");
        jdbc.update("delete from announcement");
        jdbc.update("delete from announcement_import_batch");
    }
}
