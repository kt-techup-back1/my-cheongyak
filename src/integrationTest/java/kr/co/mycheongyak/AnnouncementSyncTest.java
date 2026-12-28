package kr.co.mycheongyak;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityResult;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.GochonTestCatalog;
import kr.co.mycheongyak.eligibility.domain.PostTestCatalog;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RegulatedArea;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeMapper;
import kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 공고를 수집·재수집할 때 저장 상태가 어떻게 바뀌는지 확인하는 테스트입니다(담당: 강영훈).
 * 외부 API는 호출하지 않고, {@code AnnouncementImportService.apply}에 넘길 AnnouncementBatch를 테스트에서 직접 만듭니다.
 * <p>용어: COMPLETE는 조회 범위를 끝까지 받은 수집, PARTIAL은 일부만 받은 수집, FAILED는 실패한 수집입니다.
 * "누락"은 COMPLETE에서 안 보이는 기존 공고의 상태(MISSING_UNCONFIRMED)입니다.
 * <p>단계별 시나리오 S06은 {@code fixtures/s06.json}에 있고, 그 기대값은 {@code GuidedFixtureContractTest}가 검사합니다.
 * 빈 DB에서는 ID가 새로 생기므로 s06의 1024·4103 대신 최초 수집에서 생긴 ID를 기억해 비교합니다.
 * 테스트끼리 DB를 함께 쓰므로 시작할 때 announcement와 announcement_import_batch를 비웁니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementSyncTest {
    private static final String SEOUL_OPTIONAL_UNKNOWN_FINGERPRINT =
            "4e06def3a73d89ec8d9ca6161e985bf7c526233e59815100d294adf570dd8a94";
    private static final String GOCHON_OPTIONAL_UNKNOWN_FINGERPRINT =
            "1c02fbd8f6fe3193c654399d842deb5d71dcdfb6d578c4eb7ec7d36eca6f81ca";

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
    AnnouncementQueryService queryService;

    @Autowired
    CheongyakHomeMapper cheongyakHomeMapper;

    @Autowired
    JdbcTemplate jdbc;

    /** 같은 공고를 두 번 수집해도 새 행이 생기지 않고, ID·revision은 그대로이며 마지막 확인 시각만 바뀌는지 확인합니다. */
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

    /** 문래 표본(CHEONGYAKHOME)이 있는 DB에 청약홈 수집기로 재수집해도 중복 행이 생기지 않습니다(#162). */
    @Test
    void cheongyakHomeJobReimportUpdatesExistingMunraeWithoutDuplicate() throws Exception {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long existingId = jdbc.queryForObject(
                "select id from announcement where source = 'CHEONGYAKHOME' and house_manage_no = '2026000560'",
                Long.class);

        var json = new tools.jackson.databind.ObjectMapper();
        var row = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","HOUSE_NM":"해링턴 플레이스 문래(정정)",
                 "SUBSCRPT_AREA_CODE_NM":"서울","RCRIT_PBLANC_DE":"2026-11-13","HOUSE_DTL_SECD":"01",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail","HSSPLY_ADRES":"서울특별시 영등포구 문래동3가"}""");
        var client = org.mockito.Mockito.mock(kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.class);
        org.mockito.Mockito.when(client.fetchAnnouncements(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("서울"), org.mockito.ArgumentMatchers.eq(1)))
                .thenReturn(new kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage(
                        1, true, 1, List.of(row)));
        org.mockito.Mockito.when(client.fetchModels("2026000560", "2026000560", 1))
                .thenReturn(new kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage(
                        1, true, 0, List.of()));

        var job = new AnnouncementSyncJob(client, cheongyakHomeMapper, importService,
                java.time.Clock.fixed(Instant.parse("2026-12-08T01:00:00Z"), java.time.ZoneOffset.UTC));
        job.sync(defaultScope(), List.of());

        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where house_manage_no = '2026000560'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source from announcement where id = ?", String.class, existingId))
                .isEqualTo("CHEONGYAKHOME");
        assertThat(jdbc.queryForObject(
                "select title from announcement where id = ?", String.class, existingId))
                .isEqualTo("해링턴 플레이스 문래(정정)");
    }

    /** 이전 원천값("청약홈")으로 저장된 문래 행도 CHEONGYAKHOME 수집 시 기존 ID를 유지하고 중복이 생기지 않습니다(#162). */
    @Test
    void cheongyakHomeJobReimportKeepsLegacySourceRowIdWithoutDuplicate() throws Exception {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long existingId = jdbc.queryForObject(
                "select id from announcement where source = 'CHEONGYAKHOME' and house_manage_no = '2026000560'",
                Long.class);
        jdbc.update("update announcement set source = '청약홈' where id = ?", existingId);

        var json = new tools.jackson.databind.ObjectMapper();
        var row = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","HOUSE_NM":"해링턴 플레이스 문래(정정)",
                 "SUBSCRPT_AREA_CODE_NM":"서울","RCRIT_PBLANC_DE":"2026-11-13","HOUSE_DTL_SECD":"01",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail","HSSPLY_ADRES":"서울특별시 영등포구 문래동3가"}""");
        var client = org.mockito.Mockito.mock(kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.class);
        org.mockito.Mockito.when(client.fetchAnnouncements(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("서울"), org.mockito.ArgumentMatchers.eq(1)))
                .thenReturn(new kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage(
                        1, true, 1, List.of(row)));
        org.mockito.Mockito.when(client.fetchModels("2026000560", "2026000560", 1))
                .thenReturn(new kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage(
                        1, true, 0, List.of()));

        var job = new AnnouncementSyncJob(client, cheongyakHomeMapper, importService,
                java.time.Clock.fixed(Instant.parse("2026-12-08T01:00:00Z"), java.time.ZoneOffset.UTC));
        job.sync(defaultScope(), List.of());

        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where house_manage_no = '2026000560'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select title from announcement where id = ?", String.class, existingId))
                .isEqualTo("해링턴 플레이스 문래(정정)");
        // 기존 행의 source 값은 그대로 유지되고 별칭 조회로 같은 공고로 취급합니다(#162).
        assertThat(jdbc.queryForObject(
                "select source from announcement where id = ?", String.class, existingId))
                .isEqualTo("청약홈");

        // 이전 원천값("청약홈") 행에 CHEONGYAKHOME 수집 경로로 전체 취소 근거를 전달해도 기존 ID가 유지되며 CANCELED_CONFIRMED가 됩니다(#162).
        Cancellation cancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://www.applyhome.co.kr/cancel-notice",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T02:00:00Z"),
                true);
        job.sync(defaultScope(), List.of(cancellation));

        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where house_manage_no = '2026000560'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, existingId))
                .isEqualTo("CANCELED_CONFIRMED");
    }

    /** #215 고촌센트럴자이(15차)는 주택 세부 분류가 없어 PRIVATE_APT만으로 민영 판정을 시작하지 않는다. */
    @Test
    void optionalSupplyWithoutHousingDetailRemainsUnsupported() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        var row = sample.get("announcement");
        assertThat(row.get("PBLANC_NO").asString()).isEqualTo("2026940275");
        assertThat(row.get("HOUSE_SECD").asString()).isEqualTo("11");
        assertThat(row.has("HOUSE_DTL_SECD")).isFalse();

        var batch = optionalBatch(sample);
        assertThat(batch.announcements()).singleElement()
                .extracting(Notice::housingClassification).isEqualTo("UNKNOWN");
        assertThat(importService.apply(batch)).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        Long general = supplyId(id, "GENERAL");
        var source = queryService.requireEligibilitySource(id, general, null);
        assertThat(source.housingType()).isEqualTo(HousingType.PRIVATE_APT);
        assertThat(source.recruitment()).isEqualTo(new EligibilitySource.Recruitment(
                EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.OPTIONAL_SUPPLY));
        assertThat(source.supplyType()).isEqualTo("GENERAL");
        assertThat(source.housingClassification()).isEqualTo("UNKNOWN");
        assertThat(RuleSetCatalog.supportedRemainingKind(source)).isNull();

        var catalog = new RuleSetCatalog();
        var clock = Clock.fixed(Instant.parse("2026-12-23T00:10:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(queryService, mock(ProfileAnswerReader.class),
                catalog, new EligibilityEvaluator(catalog), clock);
        var result = service.analyzeSupply(new AnalysisIdentity.Member(1L), id, general, null);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.checks()).isEmpty();
    }

    @Test
    void optionalSyncPersistsOnlySeoulAndGyeonggiWithCompleteEvidence(@Autowired AnnouncementSyncQueue queue) {
        clearAnnouncementTables();
        var client = mock(CheongyakHomeClient.class);
        var scope = new Scope("manual-optional", null, null, Set.of("서울", "경기"));
        for (String region : scope.regions()) {
            when(client.fetchAnnouncements(null, null, region, 1))
                    .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        }
        var seoul = optionalSample("optional-2026940273");
        var incheon = optionalSample("optional-2026940007");
        var gyeonggi = optionalSample("remaining-optional");
        var rows = List.of(seoul.get("announcement"), incheon.get("announcement"), gyeonggi.get("announcement"));
        when(client.fetchOptionalAnnouncements(null, null, 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, rows.size(), rows));
        for (var sample : List.of(seoul, gyeonggi)) {
            var row = sample.get("announcement");
            var models = new java.util.ArrayList<JsonNode>();
            sample.get("models").forEach(models::add);
            when(client.fetchOptionalModels(row.get("HOUSE_MANAGE_NO").asString(), row.get("PBLANC_NO").asString(), 1))
                    .thenReturn(new CheongyakHomeClient.RawPage(1, true, models.size(), models));
        }

        var first = Instant.parse("2026-12-26T00:10:00Z");
        assertOptionalSync(queue, client, scope, first, new SyncResult(2, 0, 0, 0, 0));
        var seoulBefore = optionalNoticeState("2026940273");
        var gochonBefore = optionalNoticeState("2026940275");

        assertOptionalSync(queue, client, scope, first.plusSeconds(3600), new SyncResult(0, 0, 2, 0, 0));
        var seoulLatest = assertOnlyLastSeenAdvanced("2026940273", seoulBefore, first);
        var gochonLatest = assertOnlyLastSeenAdvanced("2026940275", gochonBefore, first);

        var olderObservation = first.plusSeconds(1800);
        assertOptionalSync(queue, client, scope, olderObservation, new SyncResult(0, 0, 2, 0, 0));
        assertThat(optionalNoticeState("2026940273")).as("Seoul after older observation").isEqualTo(seoulLatest);
        assertThat(optionalNoticeState("2026940275")).as("Gochon after older observation").isEqualTo(gochonLatest);

        verify(client, times(3)).fetchOptionalAnnouncements(null, null, 1);
        verify(client, times(3)).fetchOptionalModels("2026940273", "2026940273", 1);
        verify(client, times(3)).fetchOptionalModels("2026940275", "2026940275", 1);
    }

    private record OptionalNoticeState(long id, Instant lastSeenAt, Instant updatedAt, long revision,
            String fingerprint) { }

    private OptionalNoticeState optionalNoticeState(String number) {
        return jdbc.queryForObject("""
                select id, last_seen_at, updated_at, revision, notice_fingerprint
                from announcement where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = ?
                """, (rs, index) -> new OptionalNoticeState(rs.getLong("id"),
                rs.getObject("last_seen_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getLong("revision"), rs.getString("notice_fingerprint")), number);
    }

    private OptionalNoticeState assertOnlyLastSeenAdvanced(String number, OptionalNoticeState before,
            Instant first) {
        var after = optionalNoticeState(number);
        assertThat(before.lastSeenAt()).as("first lastSeenAt %s", number).isEqualTo(first);
        assertThat(after.lastSeenAt()).as("lastSeenAt %s", number).isEqualTo(before.lastSeenAt().plusSeconds(3600));
        assertThat(after.id()).as("announcement id %s", number).isEqualTo(before.id());
        assertThat(after.updatedAt()).as("updatedAt %s", number).isEqualTo(before.updatedAt());
        assertThat(after.revision()).as("revision %s", number).isEqualTo(before.revision());
        assertThat(after.fingerprint()).as("noticeFingerprint %s", number).isEqualTo(before.fingerprint());
        return after;
    }

    private void assertOptionalSync(AnnouncementSyncQueue queue, CheongyakHomeClient client, Scope scope,
            Instant observedAt, SyncResult expectedCounts) {
        var clock = Clock.fixed(observedAt, ZoneOffset.UTC);
        var now = OffsetDateTime.now(clock);
        var job = new AnnouncementSyncJob(client, cheongyakHomeMapper, importService, clock);
        long requestId = jdbc.queryForObject("""
                insert into announcement_sync_request (source, status, requested_at)
                values ('APPLYHOME', 'QUEUED', ?) returning id
                """, Long.class, now);
        try {
            var run = queue.start(requestId, Set.of(Stage.APPLYHOME_MAIN, Stage.APPLYHOME_OPTIONAL), now).orElseThrow();
            job.syncWithEvidence(run, Stage.APPLYHOME_MAIN, scope, List.of());
            var result = job.syncWithEvidence(run, Stage.APPLYHOME_OPTIONAL, scope, List.of());
            assertThat(queue.finish(run, now)).hasValue(AnnouncementSyncQueue.Completion.COMPLETED);

            verify(client, never()).fetchOptionalModels(eq("2026940007"), any(), anyInt());
            assertThat(result.counts()).isEqualTo(expectedCounts);
            assertThat(result.outcome()).isEqualTo(Outcome.COMPLETE);
            assertThat(jdbc.query("""
                    select house_manage_no, region from announcement where source = 'CHEONGYAKHOME_OPTIONAL'
                    """, (rs, index) -> List.of(rs.getString(1), rs.getString(2))))
                    .containsExactlyInAnyOrder(List.of("2026940273", "SEOUL"), List.of("2026940275", "GYEONGGI"));
            assertThat(jdbc.queryForObject("""
                    select outcome from announcement_import_batch
                    where id = ? and sync_request_id = ? and sync_stage = 'APPLYHOME_OPTIONAL'
                      and received_row_count = 3 and distinct_source_key_count = 3 and expected_row_count = 3
                    """, String.class, result.importBatchId(), requestId)).isEqualTo("COMPLETE");

            var catalog = new RuleSetCatalog();
            var service = new MemberEligibilityService(queryService, mock(ProfileAnswerReader.class),
                    catalog, new EligibilityEvaluator(catalog), clock);
            assertSyncedOptionalSupplyUnsupported(service, "2026940273", SEOUL_OPTIONAL_UNKNOWN_FINGERPRINT);
            assertSyncedOptionalSupplyUnsupported(service, "2026940275", GOCHON_OPTIONAL_UNKNOWN_FINGERPRINT);
        } finally {
            jdbc.update("update announcement_sync_request set import_batch_id = null where id = ?", requestId);
            jdbc.update("delete from announcement_import_batch where sync_request_id = ?", requestId);
            jdbc.update("delete from announcement_sync_stage where sync_request_id = ?", requestId);
            jdbc.update("delete from announcement_sync_request where id = ?", requestId);
        }
    }

    private static void assertFirstOptionalVersion(EligibilitySource source, String number, String expectedFingerprint) {
        assertThat(source.revision()).as("revision %s", number).isEqualTo(1L);
        assertThat(source.noticeFingerprint()).as("noticeFingerprint %s", number).isEqualTo(expectedFingerprint);
    }

    private void assertSyncedOptionalSupplyUnsupported(MemberEligibilityService service, String number,
            String expectedFingerprint) {
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = ?""", Long.class, number);
        Long general = supplyId(id, "GENERAL");
        var source = queryService.requireEligibilitySource(id, general, null);
        assertFirstOptionalVersion(source, number, expectedFingerprint);
        assertThat(source.housingType()).isEqualTo(HousingType.PRIVATE_APT);
        assertThat(source.recruitment()).isEqualTo(new EligibilitySource.Recruitment(
                EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.OPTIONAL_SUPPLY));
        assertThat(source.supplyType()).isEqualTo("GENERAL");
        assertThat(source.housingClassification()).as("housingClassification %s", number).isEqualTo("UNKNOWN");
        assertThat(RuleSetCatalog.supportedRemainingKind(source)).isNull();

        var decision = service.analyzeSupply(new AnalysisIdentity.Member(1L), id, general, null);
        assertThat(decision.status()).as("status %s", number).isEqualTo("NEEDS_REVIEW");
        assertThat(decision.reason()).as("reason %s", number).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(decision.checks()).isEmpty();
    }

    private JsonNode optionalSample(String name) {
        return new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-" + name + "-sample.json").toFile()).get("optionalSupply");
    }

    @Test
    void incheonOptionalImportStopsBeforeEligibilityOutsideSupportedRegions() {
        clearAnnouncementTables();
        var batch = optionalFixtureBatch("2026940007");
        assertThat(batch.announcements()).singleElement().extracting(Notice::region).isEqualTo("인천");

        assertThat(importService.apply(batch)).isEqualTo(new SyncResult(0, 0, 0, 0, 0));
        assertThat(jdbc.queryForObject("select count(*) from announcement where house_manage_no = ?",
                Long.class, "2026940007")).isZero();
        assertThat(jdbc.queryForObject("select outcome from announcement_import_batch", String.class))
                .isEqualTo("PARTIAL");
    }

    private AnnouncementBatch optionalFixtureBatch(String number) {
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-optional-" + number + "-sample.json").toFile()).get("optionalSupply");
        var row = sample.get("announcement");
        assertThat(row.get("PBLANC_NO").asString()).isEqualTo(number);
        assertThat(row.get("HOUSE_SECD").asString()).isEqualTo("11");
        assertThat(row.has("HOUSE_DTL_SECD")).isFalse();

        var batch = optionalBatch(sample);
        assertThat(batch.announcements()).singleElement()
                .extracting(Notice::housingClassification).isEqualTo("UNKNOWN");
        return batch;
    }

    @Test
    void firstSeoulOptionalImportWithoutHousingDetailRemainsUnsupported() {
        clearAnnouncementTables();
        var batch = optionalFixtureBatch("2026940273");
        assertThat(importService.apply(batch)).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = ?""", Long.class, "2026940273");
        Long general = supplyId(id, "GENERAL");
        var source = queryService.requireEligibilitySource(id, general, null);
        assertThat(source.housingType()).isEqualTo(HousingType.PRIVATE_APT);
        assertThat(source.recruitment()).isEqualTo(new EligibilitySource.Recruitment(
                EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.OPTIONAL_SUPPLY));
        assertThat(source.supplyType()).isEqualTo("GENERAL");
        assertThat(source.housingClassification()).isEqualTo("UNKNOWN");
        assertThat(RuleSetCatalog.supportedRemainingKind(source)).isNull();

        var catalog = new RuleSetCatalog();
        var clock = Clock.fixed(Instant.parse("2026-12-26T00:10:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(queryService, mock(ProfileAnswerReader.class),
                catalog, new EligibilityEvaluator(catalog), clock);
        var result = service.analyzeSupply(new AnalysisIdentity.Member(1L), id, general, null);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.checks()).isEmpty();
        assertFirstOptionalVersion(source, "2026940273", SEOUL_OPTIONAL_UNKNOWN_FINGERPRINT);
    }

    /** #215 고촌 15차 실호출 표본을 빈 DB에 최초 저장한 값이며 민영 분류용 등록 근거로 사용하지 않는다. */
    @Test
    void firstGochonOptionalImportExposesRevisionAndNoticeFingerprint() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");

        assertThat(importService.apply(optionalBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        var source = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);

        assertThat(source.housingClassification()).isEqualTo("UNKNOWN");
        assertFirstOptionalVersion(source, "2026940275", GOCHON_OPTIONAL_UNKNOWN_FINGERPRINT);
    }

    @Test
    void reimportingGochonWithAssumedPrivateClassificationRevisesFingerprint() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        assertThat(sample.get("announcement").has("HOUSE_DTL_SECD")).isFalse();
        var original = optionalBatch(sample);
        assertThat(importService.apply(original)).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        var before = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(before.housingClassification()).isEqualTo("UNKNOWN");
        assertThat(before.revision()).isEqualTo(1L);

        // 실제 표본에 없는 민영 코드를 복사본에만 주입한다. 재수집 지문은 운영 등록 근거가 아니다.
        JsonNode assumed = sample.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) assumed.get("announcement")).put("HOUSE_DTL_SECD", "01");
        var hypothetical = optionalBatch(assumed);
        assertThat(hypothetical.announcements().getFirst()).usingRecursiveComparison()
                .ignoringFields("housingClassification").isEqualTo(original.announcements().getFirst());

        assertThat(importService.apply(hypothetical)).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var after = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(after.housingClassification()).isEqualTo("PRIVATE");
        assertThat(after.revision()).isEqualTo(before.revision() + 1L);
        assertThat(after.noticeFingerprint()).isNotEqualTo(before.noticeFingerprint())
                .isEqualTo("06141c50a1ab87daefbdd039f2587c53d2baf57634f1febccbb7c6964b6a403d");
    }

    @Test
    void repeatedGochonImportWithAssumedPrivateClassificationKeepsRevisionAndFingerprint() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        assertThat(importService.apply(optionalBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        var initial = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(initial.housingClassification()).isEqualTo("UNKNOWN");
        assertThat(initial.revision()).isEqualTo(1L);

        // 실제 표본은 그대로 두고 민영으로 가정한 복사본을 두 번 매핑해 저장한다.
        JsonNode assumed = sample.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) assumed.get("announcement")).put("HOUSE_DTL_SECD", "01");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var revised = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(revised.housingClassification()).isEqualTo("PRIVATE");
        assertThat(revised.revision()).isEqualTo(2L);
        assertThat(revised.noticeFingerprint()).isNotBlank().isNotEqualTo(initial.noticeFingerprint());

        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        var repeated = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(repeated.housingClassification()).isEqualTo("PRIVATE");
        assertThat(repeated.revision()).isEqualTo(revised.revision());
        assertThat(repeated.noticeFingerprint()).isEqualTo(revised.noticeFingerprint());
    }

    @Test
    void registeredGochonReimportDefersForArticle56OnlyAfterNonRegulatedAreaIsConfirmed() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        assertThat(importService.apply(optionalBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        var original = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(original.housingClassification()).isEqualTo("UNKNOWN");

        JsonNode assumed = sample.deepCopy();
        var row = (tools.jackson.databind.node.ObjectNode) assumed.get("announcement");
        row.put("HOUSE_DTL_SECD", "01");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        Long general = supplyId(id, "GENERAL");
        var revised = queryService.requireEligibilitySource(id, general, null);
        assertThat(revised.housingClassification()).isEqualTo("PRIVATE");
        assertThat(revised.revision()).isEqualTo(2L);
        assertThat(revised.noticeFingerprint()).isNotBlank().isNotEqualTo(original.noticeFingerprint());
        var catalog = GochonTestCatalog.create(revised.revision(), revised.noticeFingerprint());
        assertThat(new RuleSetCatalog().remainingRules(revised)).isNull();
        assertThat(catalog.remainingRules(revised)).isNotNull();

        var service = gochonEligibilityService(catalog);
        var member = new AnalysisIdentity.Member(1L);
        var pending = service.analyzeSupply(member, id, general, null);
        assertThat(pending.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(pending.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(pending.checks()).isEmpty();

        // 표본에 없는 두 규제지역 값도 테스트에서만 비지정으로 가정한다.
        row.put("SPECLT_RDN_EARTH_AT", "N");
        row.put("MDAT_TRGET_AREA_SECD", "N");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        var filled = queryService.requireEligibilitySource(id, general, null);
        assertThat(filled.revision()).isEqualTo(revised.revision());
        assertThat(filled.noticeFingerprint()).isEqualTo(revised.noticeFingerprint());
        assertThat(filled.regulatedArea()).isEqualTo(new EligibilitySource.RegulatedArea(
                RegulationStatus.NOT_REGULATED, RegulationStatus.NOT_REGULATED));

        assertGochonArticle56Pending(service.analyzeSupply(member, id, general, null));
    }

    private static void assertGochonArticle56Pending(EligibilityResult result) {
        assertThat(result.noticeRuleSetKey()).isEqualTo("NOTICE:2026940275:REMAIN-OPTIONAL@v1");
        assertThat(result.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL");
        assertThat(result.referenceDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(result.checks()).hasSize(3).anySatisfy(check -> {
            assertThat(check.conditionCode()).isEqualTo("MINIMUM_ADULT_AGE");
            assertThat(check.status()).isEqualTo("MET");
        }).anySatisfy(check -> {
            assertThat(check.conditionCode()).isEqualTo("DOMESTIC_RESIDENCE");
            assertThat(check.status()).isEqualTo("MET");
        }).anySatisfy(check -> {
            assertThat(check.conditionCode()).isEqualTo("SUPPLY_ORDER_RESTRICTION");
            assertThat(check.status()).isEqualTo("UNKNOWN");
            assertThat(check.unknownCause()).isEqualTo("OUT_OF_INPUT_SCOPE");
        });
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
    }

    @Test
    void gochonSpeculativeAreaChangeInvalidatesRegisteredRevisionWithSameFingerprint() {
        assertGochonRegulationChange("SPECLT_RDN_EARTH_AT", new EligibilitySource.RegulatedArea(
                RegulationStatus.REGULATED, RegulationStatus.NOT_REGULATED));
    }

    @Test
    void gochonAdjustmentAreaChangeInvalidatesRegisteredRevisionWithSameFingerprint() {
        assertGochonRegulationChange("MDAT_TRGET_AREA_SECD", new EligibilitySource.RegulatedArea(
                RegulationStatus.NOT_REGULATED, RegulationStatus.REGULATED));
    }

    private void assertGochonRegulationChange(String changedField, EligibilitySource.RegulatedArea expectedArea) {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        assertThat(importService.apply(optionalBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));

        // 실제 표본에 없는 민영 분류와 규제지역 원문은 복사본에서만 가정한다.
        JsonNode assumed = sample.deepCopy();
        var row = (tools.jackson.databind.node.ObjectNode) assumed.get("announcement");
        row.put("HOUSE_DTL_SECD", "01");
        row.put("SPECLT_RDN_EARTH_AT", "N");
        row.put("MDAT_TRGET_AREA_SECD", "N");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        Long general = supplyId(id, "GENERAL");
        var before = queryService.requireEligibilitySource(id, general, null);
        assertThat(before.revision()).isEqualTo(2L);
        assertThat(before.regulatedArea()).isEqualTo(new EligibilitySource.RegulatedArea(
                RegulationStatus.NOT_REGULATED, RegulationStatus.NOT_REGULATED));
        var catalog = GochonTestCatalog.create(before.revision(), before.noticeFingerprint());
        var registered = catalog.remainingRules(before);
        assertThat(registered).isNotNull();
        var service = gochonEligibilityService(catalog);
        var member = new AnalysisIdentity.Member(1L);
        assertThat(service.analyzeSupply(member, id, general, null).reason()).isEqualTo("PARTIAL_RULES");

        row.put(changedField, "Y");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var after = queryService.requireEligibilitySource(id, general, null);
        assertThat(after.regulatedArea()).isEqualTo(expectedArea);
        assertThat(after.revision()).isEqualTo(before.revision() + 1L);
        assertThat(after.noticeFingerprint()).isEqualTo(before.noticeFingerprint());
        assertThat(catalog.remainingRules(after)).isNull();

        var result = service.analyzeSupply(member, id, general, null);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.checks()).isEmpty();

        // 새 revision으로 규칙 선택에 성공해도 고촌 공고의 비규제지역 요건에서 판정이 보류된다.
        var updated = GochonTestCatalog.create(after.revision(), before.noticeFingerprint());
        assertThat(updated.remainingRules(after)).isEqualTo(registered);
        var guarded = gochonEligibilityService(updated).analyzeSupply(member, id, general, null);
        assertThat(guarded.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(guarded.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(guarded.checks()).isEmpty();
        assertThat(guarded.receiptRouteScheduleIds()).isEmpty();

        // 비지정으로 복원해도 최초 비지정 시점과 지정 시점의 등록 근거는 모두 만료된다.
        row.put(changedField, "N");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var restored = queryService.requireEligibilitySource(id, general, null);
        assertThat(restored.regulatedArea()).isEqualTo(before.regulatedArea());
        assertThat(restored.revision()).isEqualTo(after.revision() + 1L);
        assertThat(restored.noticeFingerprint()).isEqualTo(before.noticeFingerprint());
        for (var previous : List.of(catalog, updated)) {
            assertThat(previous.remainingRules(restored)).isNull();
            var stale = gochonEligibilityService(previous).analyzeSupply(member, id, general, null);
            assertThat(stale.status()).isEqualTo("NEEDS_REVIEW");
            assertThat(stale.reason()).isEqualTo("RULE_NOT_VERIFIED");
            assertThat(stale.checks()).isEmpty();
            assertThat(stale.receiptRouteScheduleIds()).isEmpty();
        }

        var renewed = GochonTestCatalog.create(restored.revision(), before.noticeFingerprint());
        assertThat(renewed.remainingRules(restored)).isEqualTo(registered);
        assertGochonArticle56Pending(gochonEligibilityService(renewed).analyzeSupply(member, id, general, null));
    }

    private record RegisteredGochon(JsonNode sample, long id, long general, EligibilitySource original,
                                    EligibilitySource before, RuleSetCatalog catalog) {
    }

    private RegisteredGochon registerPrivateGochon() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        assertThat(sample.get("announcement").has("HOUSE_DTL_SECD")).isFalse();
        assertThat(importService.apply(optionalBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        var original = queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null);
        assertThat(original.housingClassification()).isEqualTo("UNKNOWN");

        // 실수집 표본에는 HOUSE_DTL_SECD가 없다. 복사본의 민영(01)과 국민(03)은 모두 테스트용 합성값이다.
        JsonNode assumed = sample.deepCopy();
        var row = (tools.jackson.databind.node.ObjectNode) assumed.get("announcement");
        row.put("HOUSE_DTL_SECD", "01");
        row.put("SPECLT_RDN_EARTH_AT", "N");
        row.put("MDAT_TRGET_AREA_SECD", "N");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        Long general = supplyId(id, "GENERAL");
        var before = queryService.requireEligibilitySource(id, general, null);
        assertThat(before.housingClassification()).isEqualTo("PRIVATE");
        assertThat(before.revision()).isEqualTo(2L);
        var catalog = GochonTestCatalog.create(before.revision(), before.noticeFingerprint());
        assertThat(catalog.remainingRules(before)).isNotNull();
        var service = gochonEligibilityService(catalog);
        var member = new AnalysisIdentity.Member(1L);
        assertThat(service.analyzeSupply(member, id, general, null).reason()).isEqualTo("PARTIAL_RULES");
        return new RegisteredGochon(assumed, id, general, original, before, catalog);
    }

    @Test
    void missingGochonClassificationPreservesConfirmedPrivateRules() {
        var fixture = registerPrivateGochon();
        var before = fixture.before();
        var row = (tools.jackson.databind.node.ObjectNode) fixture.sample().get("announcement");
        row.remove("HOUSE_DTL_SECD");
        assertThat(importService.apply(optionalBatch(fixture.sample()))).isEqualTo(new SyncResult(0, 0, 1, 0, 0));

        var after = queryService.requireEligibilitySource(fixture.id(), fixture.general(), null);
        assertThat(after.housingClassification()).isEqualTo("PRIVATE");
        assertThat(after.revision()).isEqualTo(2L);
        assertThat(after.noticeFingerprint()).isEqualTo(before.noticeFingerprint());
        assertThat(after.regulatedArea()).isEqualTo(before.regulatedArea());
        assertThat(fixture.catalog().remainingRules(after)).isEqualTo(fixture.catalog().remainingRules(before));
        var result = gochonEligibilityService(fixture.catalog()).analyzeSupply(
                new AnalysisIdentity.Member(1L), fixture.id(), fixture.general(), null);
        assertGochonArticle56Pending(result);
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @Test
    void explicitGochonClassificationChangeBlocksRegisteredPrivateRules() {
        var fixture = registerPrivateGochon();
        var assumed = fixture.sample();
        var row = (tools.jackson.databind.node.ObjectNode) assumed.get("announcement");
        var id = fixture.id();
        var general = fixture.general();
        var before = fixture.before();
        var catalog = fixture.catalog();
        var service = gochonEligibilityService(catalog);
        var member = new AnalysisIdentity.Member(1L);

        row.put("HOUSE_DTL_SECD", "03");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var after = queryService.requireEligibilitySource(id, general, null);
        assertThat(after.housingClassification()).isEqualTo("NATIONAL");
        assertThat(after.regulatedArea()).isEqualTo(before.regulatedArea());
        assertThat(after.revision()).isEqualTo(3L);
        assertThat(after.noticeFingerprint()).isNotEqualTo(before.noticeFingerprint())
                .isNotEqualTo(fixture.original().noticeFingerprint());
        assertThat(RuleSetCatalog.supportedRemainingKind(after)).isNull();
        assertThat(catalog.remainingRules(after)).isNull();

        var result = service.analyzeSupply(member, id, general, null);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();

        // 최신 공고 근거를 다시 등록해도 국민주택은 민영 판정 대상에서 제외한다.
        assertThat(after.officialUrl()).isEqualTo(before.officialUrl());
        assertThat(after.noticeDate()).isEqualTo(before.noticeDate());
        var updated = GochonTestCatalog.create(after.revision(), after.noticeFingerprint());
        assertThat(updated.remainingRules(after)).isNull();

        var guarded = gochonEligibilityService(updated).analyzeSupply(member, id, general, null);
        assertThat(guarded.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(guarded.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(guarded.checks()).isEmpty();
        assertThat(guarded.receiptRouteScheduleIds()).isEmpty();

        // 민영 분류를 복원하면 지문은 같아지지만 이전 revision의 근거는 재사용할 수 없다.
        row.put("HOUSE_DTL_SECD", "01");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var restored = queryService.requireEligibilitySource(id, general, null);
        assertThat(restored.housingClassification()).isEqualTo("PRIVATE");
        assertThat(restored.regulatedArea()).isEqualTo(before.regulatedArea());
        assertThat(restored.officialUrl()).isEqualTo(before.officialUrl());
        assertThat(restored.noticeDate()).isEqualTo(before.noticeDate());
        assertThat(restored.revision()).isEqualTo(4L);
        assertThat(restored.noticeFingerprint()).isEqualTo(before.noticeFingerprint());
        assertThat(catalog.remainingRules(restored)).isNull();

        assertGochonRuleNotVerified(service.analyzeSupply(member, id, general, null));

        var renewed = GochonTestCatalog.create(restored.revision(), before.noticeFingerprint());
        assertThat(renewed.remainingRules(restored)).isEqualTo(catalog.remainingRules(before));
        assertGochonArticle56Pending(gochonEligibilityService(renewed).analyzeSupply(member, id, general, null));
    }

    @Test
    void gochonHouseholdCountCorrectionRequiresNewRevisionAndFingerprint() {
        assertGochonCorrection(sample -> {
            var model = (tools.jackson.databind.node.ObjectNode) sample.get("models").get(0);
            assertThat(model.get("MODEL_NO").asString()).isEqualTo("01");
            model.put("SUPLY_HSHLDCO", 5);
            ((tools.jackson.databind.node.ObjectNode) sample.get("announcement")).put("TOT_SUPLY_HSHLDCO", 10);
        }, 5, LocalDate.of(2026, 12, 23));
    }

    @Test
    void gochonReceiptDeadlineCorrectionRequiresNewRevisionAndFingerprint() {
        assertGochonCorrection(sample -> {
            var row = (tools.jackson.databind.node.ObjectNode) sample.get("announcement");
            row.put("SUBSCRPT_RCEPT_ENDDE", "20261224");
        }, 4, LocalDate.of(2026, 12, 24));
    }

    private void assertGochonCorrection(Consumer<JsonNode> correct, int expectedCount, LocalDate expectedEnd) {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("optionalSupply");
        assertThat(importService.apply(optionalBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));

        // 실제 표본을 보존하고 민영·비규제지역 가정과 정정 내용은 복사본에만 적용한다.
        JsonNode assumed = sample.deepCopy();
        var row = (tools.jackson.databind.node.ObjectNode) assumed.get("announcement");
        row.put("HOUSE_DTL_SECD", "01");
        row.put("SPECLT_RDN_EARTH_AT", "N");
        row.put("MDAT_TRGET_AREA_SECD", "N");
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);
        Long general = supplyId(id, "GENERAL");
        assertGochonStoredTerms(id, general, 4, LocalDate.of(2026, 12, 23));
        var before = queryService.requireEligibilitySource(id, general, null);
        assertThat(before.revision()).isEqualTo(2L);
        var catalog = GochonTestCatalog.create(before.revision(), before.noticeFingerprint());
        var registered = catalog.remainingRules(before);
        assertThat(registered).isNotNull();
        var member = new AnalysisIdentity.Member(1L);
        var service = gochonEligibilityService(catalog);
        assertGochonArticle56Pending(service.analyzeSupply(member, id, general, null));

        JsonNode corrected = assumed.deepCopy();
        correct.accept(corrected);
        assertThat(importService.apply(optionalBatch(corrected))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertGochonStoredTerms(id, general, expectedCount, expectedEnd);
        var after = queryService.requireEligibilitySource(id, general, null);
        assertThat(after.revision()).isEqualTo(before.revision() + 1L);
        assertThat(after.noticeFingerprint()).isNotBlank().isNotEqualTo(before.noticeFingerprint());
        assertThat(catalog.remainingRules(after)).isNull();
        assertGochonRuleNotVerified(service.analyzeSupply(member, id, general, null));

        var revisionOnly = GochonTestCatalog.create(after.revision(), before.noticeFingerprint());
        assertThat(revisionOnly.remainingRules(after)).isNull();
        assertGochonRuleNotVerified(gochonEligibilityService(revisionOnly).analyzeSupply(member, id, general, null));

        var fingerprintOnly = GochonTestCatalog.create(before.revision(), after.noticeFingerprint());
        assertThat(fingerprintOnly.remainingRules(after)).isNull();
        assertGochonRuleNotVerified(gochonEligibilityService(fingerprintOnly).analyzeSupply(member, id, general, null));

        var renewed = GochonTestCatalog.create(after.revision(), after.noticeFingerprint());
        assertThat(renewed.remainingRules(after)).isEqualTo(registered);
        assertGochonArticle56Pending(gochonEligibilityService(renewed).analyzeSupply(member, id, general, null));

        // 정정 전 내용으로 복원해도 이전 revision의 검증 근거는 재사용하지 않는다.
        assertThat(importService.apply(optionalBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertGochonStoredTerms(id, general, 4, LocalDate.of(2026, 12, 23));
        var restored = queryService.requireEligibilitySource(id, general, null);
        assertThat(restored.revision()).isEqualTo(after.revision() + 1L);
        assertThat(restored.noticeFingerprint()).isEqualTo(before.noticeFingerprint());
        for (var previous : List.of(catalog, renewed)) {
            assertThat(previous.remainingRules(restored)).isNull();
            assertGochonRuleNotVerified(gochonEligibilityService(previous).analyzeSupply(member, id, general, null));
        }

        var restoredCatalog = GochonTestCatalog.create(restored.revision(), restored.noticeFingerprint());
        assertThat(restoredCatalog.remainingRules(restored)).isEqualTo(registered);
        assertGochonArticle56Pending(gochonEligibilityService(restoredCatalog).analyzeSupply(member, id, general, null));
    }

    private static void assertGochonRuleNotVerified(EligibilityResult result) {
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    private void assertGochonStoredTerms(long id, long general, int count, LocalDate end) {
        assertThat(jdbc.queryForObject("""
                select hms.household_count from housing_model_supply hms
                join housing_model hm on hm.id = hms.housing_model_id
                where hms.announcement_id = ? and hms.supply_id = ? and hm.model_key = '01'
                """, Integer.class, id, general)).isEqualTo(count);
        assertThat(jdbc.queryForObject("""
                select ends_on from announcement_schedule where announcement_id = ? and event_key = 'RECEIPT'
                """, LocalDate.class, id)).isEqualTo(end);
    }

    private MemberEligibilityService gochonEligibilityService(RuleSetCatalog catalog) {
        return remainingEligibilityService(catalog, gochonDomesticAdult());
    }

    private MemberEligibilityService remainingEligibilityService(RuleSetCatalog catalog, ProfileAnswersSnapshot profile) {
        var profiles = mock(ProfileAnswerReader.class);
        when(profiles.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var clock = Clock.fixed(Instant.parse("2026-12-23T00:10:00Z"), ZoneOffset.UTC);
        return new MemberEligibilityService(queryService, profiles, catalog, new EligibilityEvaluator(catalog), clock);
    }

    private static ProfileAnswersSnapshot gochonDomesticAdult() {
        var date = LocalDate.of(2026, 12, 21);
        var applicant = mock(ProfileAnswersSnapshot.Applicant.class);
        when(applicant.birthDate()).thenReturn(LocalDate.of(1995, 1, 1));
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, date, date, null, date, null, null);
        var residence = new ProfileAnswersSnapshot.Residence("41", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, null, null, null, null);
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.SINGLE, applicant, dates, residence, null,
                null, List.of(), List.of(), List.of());
    }

    /** #215 서울·경기 임의공급 표본 중 등록한 공고에만 검증된 규칙을 적용한다. */
    @Test
    void remainingSupplyKeepsUnverifiedRulePending() {
        clearAnnouncementTables();
        var seoul = optionalSample("optional-2026940273");
        var gochon = optionalSample("remaining-optional");
        // 분류 누락으로 인한 미지원과 규칙 미등록을 구분하기 위해 테스트용 표본에만 민영 분류를 가정한다.
        for (var sample : List.of(seoul, gochon)) {
            var row = (tools.jackson.databind.node.ObjectNode) sample.get("announcement");
            assertThat(row.has("HOUSE_DTL_SECD")).isFalse();
            row.put("HOUSE_DTL_SECD", "01");
        }
        var row = (tools.jackson.databind.node.ObjectNode) gochon.get("announcement");
        row.put("SPECLT_RDN_EARTH_AT", "N");
        row.put("MDAT_TRGET_AREA_SECD", "N");
        var batch = new AnnouncementBatch("CHEONGYAKHOME_OPTIONAL", defaultScope(),
                Instant.parse("2026-12-23T00:10:00Z"),
                new Evidence(Outcome.COMPLETE, 2, 2, 2, "matchCount", List.of(new PageEvidence(1, 2, true))),
                List.of(optionalNotice(seoul), optionalNotice(gochon)), List.of());
        assertThat(importService.apply(batch)).isEqualTo(new SyncResult(2, 0, 0, 0, 0));
        var registered = optionalNoticeState("2026940275");
        var unregistered = optionalNoticeState("2026940273");
        var service = gochonEligibilityService(GochonTestCatalog.create(registered.revision(), registered.fingerprint()));
        var member = new AnalysisIdentity.Member(1L);

        var matched = service.analyzeSupply(member, registered.id(), supplyId(registered.id(), "GENERAL"), null);
        var pending = service.analyzeSupply(member, unregistered.id(), supplyId(unregistered.id(), "GENERAL"), null);

        assertGochonArticle56Pending(matched);
        assertThat(pending.referenceDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(pending.noticeRuleSetKey()).isNull();
        assertThat(pending.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(pending.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(pending.checks()).isEmpty();
        assertThat(pending.receiptRouteScheduleIds()).isEmpty();
    }

    private Notice optionalNotice(JsonNode sample) {
        List<JsonNode> models = new java.util.ArrayList<>();
        sample.get("models").forEach(models::add);
        return cheongyakHomeMapper.toNotice(sample.get("announcement"), models,
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.OPTIONAL_SUPPLY, null, null));
    }

    private AnnouncementBatch optionalBatch(JsonNode sample) {
        var notice = optionalNotice(sample);
        return new AnnouncementBatch("CHEONGYAKHOME_OPTIONAL", defaultScope(),
                Instant.parse("2026-12-23T00:10:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(notice), List.of());
    }

    @Test
    void optionalSupplySummaryOnlyLeavesGeneralEligibilitySchedulesEmpty() {
        clearAnnouncementTables();
        var fixture = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile());
        assertThat(importService.apply(optionalBatch(fixture.get("optionalSupply"))))
                .isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        assertSummaryOnlyReceipt("CHEONGYAKHOME_OPTIONAL", "2026940275", LocalDate.of(2026, 12, 23));
    }

    @Test
    void remainingPostSummaryOnlyLeavesGeneralEligibilitySchedulesEmpty() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("remainingPost");
        assertThat(importService.apply(postBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        assertSummaryOnlyReceipt("CHEONGYAKHOME_REMAINING", "2026910314", LocalDate.of(2026, 12, 15));
    }

    private AnnouncementBatch postBatch(JsonNode sample) {
        List<JsonNode> models = new java.util.ArrayList<>();
        sample.get("models").forEach(models::add);
        var notice = new CheongyakHomeMapper().toNotice(sample.get("announcement"), models,
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.POST_UNRANKED, null, null));
        return new AnnouncementBatch("CHEONGYAKHOME_REMAINING", defaultScope(),
                Instant.parse("2026-12-23T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(notice), List.of());
    }

    @Test
    void postRestrictionUsesOnlyTheRegisteredStoredVersion() {
        clearAnnouncementTables();
        var sample = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile()).get("remainingPost");
        assertThat(sample.get("announcement").has("HOUSE_DTL_SECD")).isFalse();
        assertThat(importService.apply(postBatch(sample))).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        long id = jdbc.queryForObject("""
                select id from announcement where source = 'CHEONGYAKHOME_REMAINING'
                and house_manage_no = '2026910314'""", Long.class);
        var member = new AnalysisIdentity.Member(1L);
        var general = supplyId(id, "GENERAL");
        var original = queryService.requireEligibilitySource(id, general, null);
        assertThat(original.housingClassification()).isEqualTo("UNKNOWN");
        var base = seoulHouseholder(original.noticeDate());
        var applicant = base.applicant();
        when(applicant.hasWinningHistory()).thenReturn(true);
        var date = original.noticeDate();
        var win = new ProfileAnswersSnapshot.Winning(ProfileAnswersSnapshot.WinningOwner.APPLICANT, null,
                new ProfileAnswersSnapshot.WinningFacts(date.minusYears(1), null, null, null, date));
        var profile = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), applicant,
                base.confirmationDates(),
                base.residence(), null, null, List.of(), List.of(), List.of(win));
        var service = remainingEligibilityService(new RuleSetCatalog(), profile);
        var unsupported = service.analyzeSupply(member, id, general, null);
        assertThat(unsupported.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(unsupported.checks()).isEmpty();

        // 원본에 없는 민영 분류만 가정하고 테스트 DB에 저장된 이력으로만 제54조를 등록한다.
        JsonNode assumed = sample.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) assumed.get("announcement")).put("HOUSE_DTL_SECD", "01");
        assertThat(importService.apply(postBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        general = supplyId(id, "GENERAL");
        var stored = queryService.requireEligibilitySource(id, general, null);
        assertThat(stored.housingClassification()).isEqualTo("PRIVATE");
        assertThat(stored.noticeFingerprint()).isNotBlank().isNotEqualTo(original.noticeFingerprint());
        var unregistered = service.analyzeSupply(member, id, general, null);
        assertThat(unregistered.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(unregistered.checks()).filteredOn(c -> "REWINNING_RESTRICTION".equals(c.conditionCode()))
                .singleElement().satisfies(check -> {
                    assertThat(check.status()).isEqualTo("UNKNOWN");
                    assertThat(check.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
                });
        var catalog = PostTestCatalog.cheonwang(RuleSetCatalog.PostRewinning.APPLICABLE,
                stored.revision(), stored.noticeFingerprint());
        var verified = remainingEligibilityService(catalog, profile);
        var rejected = verified.analyzeSupply(member, id, general, null);
        assertThat(rejected.status()).isEqualTo("NOT_MET");
        assertThat(rejected.checks()).filteredOn(c -> "NOT_MET".equals(c.status()))
                .extracting(c -> c.conditionCode()).containsExactly("REWINNING_RESTRICTION");
        assertThat(rejected.receiptRouteScheduleIds()).isEmpty();

        // 접수일 정정 후에는 이전 판정 근거를 재사용하지 않는다.
        ((tools.jackson.databind.node.ObjectNode) assumed.get("announcement")).put("SUBSCRPT_RCEPT_ENDDE", "2026-12-16");
        assertThat(importService.apply(postBatch(assumed))).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        var stale = verified.analyzeSupply(member, id, supplyId(id, "GENERAL"), null);
        assertThat(stale.announcementRevision()).isGreaterThan(stored.revision());
        assertThat(stale.noticeRuleSetKey()).isNull();
        assertThat(stale.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(stale.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(stale.receiptRouteScheduleIds()).isEmpty();
    }

    private void assertSummaryOnlyReceipt(String source, String houseManageNo, LocalDate day) {
        Long id = jdbc.queryForObject("select id from announcement where source = ? and house_manage_no = ?",
                Long.class, source, houseManageNo);
        assertThat(jdbc.queryForList("""
                select event_key from announcement_schedule where announcement_id = ? and type = 'RECEIPT'""",
                String.class, id)).containsExactly("RECEIPT");
        assertThat(jdbc.queryForObject("""
                select id from announcement_schedule
                where announcement_id = ? and event_key = 'RECEIPT' and supply_id is null
                  and starts_on = ? and ends_on = ?""", Long.class, id, day, day)).isPositive();

        var general = supplyId(id, "GENERAL");
        assertThat(queryService.requireEligibilitySource(id, general, null).schedules()).isEmpty();
    }

    private Notice illegalResupplyNotice(JsonNode fixture) {
        var sample = fixture.get("remainingIllegal");
        return new CheongyakHomeMapper().toNotice(sample.get("announcement"), List.of(sample.get("models")),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.ILLEGAL_RESUPPLY, null, null));
    }

    private long importIllegalResupply(JsonNode fixture) {
        var batch = new AnnouncementBatch("CHEONGYAKHOME_REMAINING", defaultScope(),
                Instant.parse("2026-12-23T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(illegalResupplyNotice(fixture)), List.of());
        assertThat(importService.apply(batch)).isEqualTo(new SyncResult(1, 0, 0, 0, 0));

        return jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_REMAINING' and house_manage_no = '2026930047'""", Long.class);
    }

    @Test
    void illegalResupplyArticle56PendingBlocksConfirmedGeneralReceiptForSelectedModel() {
        clearAnnouncementTables();
        var fixture = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile());
        // 실제 표본에 없는 민영 분류만 가정하고 주택형·물량·접수 일정은 원문 그대로 사용한다.
        assertThat(fixture.at("/remainingIllegal/announcement").has("HOUSE_DTL_SECD")).isFalse();
        JsonNode assumed = fixture.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) assumed.at("/remainingIllegal/announcement"))
                .put("HOUSE_DTL_SECD", "01");
        long id = importIllegalResupply(assumed);
        Long general = supplyId(id, "GENERAL");
        Long modelId = jdbc.queryForObject("""
                select id from housing_model where announcement_id = ? and model_key = '01'""", Long.class, id);
        Long receiptId = jdbc.queryForObject("""
                select id from announcement_schedule
                where announcement_id = ? and event_key = 'GENERAL_RECEIPT' and supply_id = ?""",
                Long.class, id, general);
        var source = queryService.requireEligibilitySource(id, general, modelId);
        assertThat(source.housingClassification()).isEqualTo("PRIVATE");
        assertThat(source.model().quantityStatus()).isEqualTo("CONFIRMED");
        assertThat(source.model().householdCount()).isEqualTo(1);
        var day = LocalDate.of(2026, 12, 2);
        assertThat(source.schedules()).containsExactly(
                new EligibilitySource.Schedule(receiptId, "RECEIPT", day, day, null));

        var profiles = mock(ProfileAnswerReader.class);
        var profile = seoulHouseholder(source.noticeDate());
        when(profiles.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var rules = new RuleSetCatalog();
        var clock = Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(queryService, profiles, rules, new EligibilityEvaluator(rules), clock);
        var result = service.analyzeSupply(new AnalysisIdentity.Member(1L), id, general, modelId);

        assertThat(result.housingModelId()).isEqualTo(modelId.toString());
        assertThat(result.checks()).filteredOn(check -> "MET".equals(check.status()))
                .extracting(check -> check.conditionCode()).containsExactlyInAnyOrder(
                        "MINIMUM_ADULT_AGE", "APPLICATION_RESIDENCE", "HOUSEHOLDER", "HOUSEHOLD_HOMELESS",
                        "REWINNING_RESTRICTION", "DISQUALIFIED_WIN");
        var pending = result.checks().stream().filter(check -> !"MET".equals(check.status())).toList();
        assertThat(pending).singleElement().satisfies(check -> {
            assertThat(check.conditionCode()).isEqualTo("SUPPLY_ORDER_RESTRICTION");
            assertThat(check.status()).isEqualTo("UNKNOWN");
            assertThat(check.unknownCause()).isEqualTo("OUT_OF_INPUT_SCOPE");
        });
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    private static ProfileAnswersSnapshot seoulHouseholder(LocalDate date) {
        var applicant = mock(ProfileAnswersSnapshot.Applicant.class);
        when(applicant.birthDate()).thenReturn(LocalDate.of(1995, 1, 1));
        when(applicant.isHouseholder()).thenReturn(true);
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.ownedHomesComplete()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 0);
        when(applicant.ownsHome()).thenReturn(false);
        when(applicant.ownedHomePreviously()).thenReturn(false);
        when(applicant.hasWinningHistory()).thenReturn(false);
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(false);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, date, date, null, date, null, null);
        var residence = new ProfileAnswersSnapshot.Residence("11", "11530", ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, null, null, null, null);
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.SINGLE, applicant, dates, residence, null,
                null, List.of(), List.of(), List.of());
    }

    @Test
    void illegalResupplyEligibilitySourceIncludesOnlyGeneralReceiptOnSameDayAsSummary() {
        clearAnnouncementTables();
        var fixture = new JsonMapper().readTree(java.nio.file.Path.of(
                "fixtures/cheongyakhome-remaining-optional-sample.json").toFile());
        long id = importIllegalResupply(fixture);
        Long general = supplyId(id, "GENERAL");
        var day = LocalDate.of(2026, 12, 2);
        Long summaryId = jdbc.queryForObject("""
                select id from announcement_schedule
                where announcement_id = ? and event_key = 'RECEIPT' and supply_id is null
                  and type = 'RECEIPT' and starts_on = ? and ends_on = ?""", Long.class, id, day, day);
        Long generalId = jdbc.queryForObject("""
                select id from announcement_schedule
                where announcement_id = ? and event_key = 'GENERAL_RECEIPT' and supply_id = ?
                  and type = 'RECEIPT' and starts_on = ? and ends_on = ?""", Long.class, id, general, day, day);
        assertThat(generalId).isNotEqualTo(summaryId);

        var source = queryService.requireEligibilitySource(id, general, null);
        assertThat(source.schedules()).containsExactly(
                new EligibilitySource.Schedule(generalId, "RECEIPT", day, day, null));
        // 일반 접수 일정이 있어도 원본의 주택 분류가 누락된 경우 추천하지 않는다.
        assertThat(source.housingClassification()).isEqualTo("UNKNOWN");
        Long model = jdbc.queryForObject("""
                select id from housing_model where announcement_id = ? and model_key = '01'""", Long.class, id);
        var service = remainingEligibilityService(new RuleSetCatalog(), seoulHouseholder(source.noticeDate()));
        var result = service.analyzeSupply(new AnalysisIdentity.Member(1L), id, general, model);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    /** 실호출 표본(무순위·불법행위 재공급·임의공급)을 저장·재수집하고 일정 유형별 저장과 본청약 분리를 확인합니다(#209). */
    @Test
    void remainingBatchStoresRecruitmentMetadataAndStaysSeparateFromMain() throws Exception {
        clearAnnouncementTables();
        var json = new tools.jackson.databind.ObjectMapper();
        var fixture = json.readTree(java.nio.file.Files.readString(
                java.nio.file.Path.of("fixtures/cheongyakhome-remaining-optional-sample.json")));
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();

        // 1) 무순위(04) + 불법행위 재공급(06) 표본 저장 및 재수집
        var postNode = fixture.get("remainingPost");
        List<tools.jackson.databind.JsonNode> postModels = new java.util.ArrayList<>();
        postNode.get("models").forEach(postModels::add);
        Notice postNotice = mapper.toNotice(postNode.get("announcement"), postModels,
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.POST_UNRANKED, null, null));

        var illegalNode = fixture.get("remainingIllegal");
        Notice illegalNotice = illegalResupplyNotice(fixture);

        var remainingBatch = new AnnouncementBatch("CHEONGYAKHOME_REMAINING", defaultScope(),
                Instant.parse("2026-12-23T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 2, 2, 2, "matchCount", List.of(new PageEvidence(1, 2, true))),
                List.of(postNotice, illegalNotice), List.of());

        assertThat(importService.apply(remainingBatch)).isEqualTo(new SyncResult(2, 0, 0, 0, 0));
        assertThat(importService.apply(remainingBatch)).isEqualTo(new SyncResult(0, 0, 2, 0, 0));

        Long postId = jdbc.queryForObject("""
                        select id from announcement
                        where source = 'CHEONGYAKHOME_REMAINING' and house_manage_no = '2026910314'""",
                Long.class);
        assertThat(jdbc.queryForObject(
                "select recruitment_type || '/' || remaining_supply_kind from announcement where id = ?",
                String.class, postId)).isEqualTo("REMAINING/POST_UNRANKED");
        assertThat(jdbc.queryForObject("select count(*) from housing_model where announcement_id = ?",
                Integer.class, postId)).isEqualTo(2);
        assertThat(jdbc.queryForList(
                "select event_key from announcement_schedule where announcement_id = ? order by event_key",
                String.class, postId)).containsExactly("CONTRACT", "RECEIPT", "WINNER");

        Long illegalId = jdbc.queryForObject("""
                        select id from announcement
                        where source = 'CHEONGYAKHOME_REMAINING' and house_manage_no = '2026930047'""",
                Long.class);
        assertThat(jdbc.queryForObject(
                "select recruitment_type || '/' || remaining_supply_kind from announcement where id = ?",
                String.class, illegalId)).isEqualTo("REMAINING/ILLEGAL_RESUPPLY");
        assertThat(jdbc.queryForList(
                "select event_key from announcement_schedule where announcement_id = ? order by event_key",
                String.class, illegalId)).containsExactly("CONTRACT", "GENERAL_RECEIPT", "RECEIPT", "WINNER");

        // 2) 임의공급(11) 표본 저장 및 재수집 불변 확인
        var optBatch = optionalBatch(fixture.get("optionalSupply"));

        assertThat(importService.apply(optBatch)).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        assertThat(importService.apply(optBatch)).isEqualTo(new SyncResult(0, 0, 1, 0, 0));

        Long optId = jdbc.queryForObject("""
                        select id from announcement
                        where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""",
                Long.class);
        assertThat(jdbc.queryForObject(
                "select recruitment_type || '/' || remaining_supply_kind from announcement where id = ?",
                String.class, optId)).isEqualTo("REMAINING/OPTIONAL_SUPPLY");
        assertThat(jdbc.queryForObject("select count(*) from housing_model where announcement_id = ?",
                Integer.class, optId)).isEqualTo(3);
        assertThat(jdbc.queryForList(
                "select event_key from announcement_schedule where announcement_id = ? order by event_key",
                String.class, optId)).containsExactly("CONTRACT", "RECEIPT", "WINNER");

        // 3) 같은 관리번호의 본청약 배치는 원천이 달라 별도 공고로 저장됩니다.
        Notice mainNotice = mapper.toNotice(postNode.get("announcement"), postModels);
        importService.apply(new AnnouncementBatch("CHEONGYAKHOME", defaultScope(),
                Instant.parse("2026-12-23T01:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(mainNotice), List.of()));
        assertThat(jdbc.queryForObject("""
                        select count(*) from announcement where house_manage_no = '2026910314'""",
                Integer.class)).isEqualTo(2);

        // 4) 재수집 시 접수 시작일이 "미정" 같은 잘못된 형식이면 기존 RECEIPT·GENERAL_RECEIPT 일정이 남습니다(#209).
        var malformedAnn = (tools.jackson.databind.node.ObjectNode) illegalNode.get("announcement").deepCopy();
        malformedAnn.put("SUBSCRPT_RCEPT_BGNDE", "미정");
        malformedAnn.put("GNRL_RCEPT_BGNDE", "미정");
        Notice malformedNotice = mapper.toNotice(malformedAnn, List.of(illegalNode.get("models")),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.ILLEGAL_RESUPPLY, null, null));
        importService.apply(new AnnouncementBatch("CHEONGYAKHOME_REMAINING", defaultScope(),
                Instant.parse("2026-12-23T02:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(malformedNotice), List.of()));
        assertThat(jdbc.queryForList(
                "select event_key from announcement_schedule where announcement_id = ? order by event_key",
                String.class, illegalId)).containsExactly("CONTRACT", "GENERAL_RECEIPT", "RECEIPT", "WINNER");
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where announcement_id = ? and event_key = 'RECEIPT'",
                LocalDate.class, illegalId)).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(jdbc.queryForObject("""
                        select starts_on from announcement_schedule
                        where announcement_id = ? and event_key = 'GENERAL_RECEIPT'""",
                LocalDate.class, illegalId)).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    /** 접수일이 정정되면 revision은 오르고 일정 ID는 그대로인지 확인합니다. ID가 바뀌면 그 일정을 가리키던 데이터가 끊깁니다(#64). */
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

    /** 수집 한 번마다 "어떤 범위를 끝까지 받았는지"가 실행 기록에 남는지 확인합니다(#64). 누락 판정의 근거가 됩니다. */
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

    /** 일반공급 51세대가 0세대로 정정되면 공급을 지우지 않고 수량 0(확정)으로 바꾸는지 확인합니다(#64). */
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

    /** 정정본의 세대수가 비었거나 항목이 빠지면, 0세대로 오해하지 않고 "원천에 값 없음"·"확인 안 됨" 상태로 바꾸는지 확인합니다. */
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

    /** 접수 일정만 있고 세대수가 없는 공급 유형은 새 공급으로 만들지 않는지 확인합니다. */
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

    /** 신생아 특별공급 검산에 필요한 항목이 하나라도 빠지면, 나머지 합이 총계와 같아도 신생아 공급을 등록하지 않는지 확인합니다. */
    @Test
    void doesNotRegisterNewbornWhenAuditFieldMissing() {
        // Given: TRANSR 키를 빼고 나머지 합은 specialHouseholdTotal(59)과 같음
        clearAnnouncementTables();
        Map<String, Integer> counts = munraeSourceCounts();
        counts.remove("TRANSR_INSTT_ENFSN_HSHLDCO");
        Notice notice = munraeNotice(LocalDate.of(2026, 11, 24), counts, 59, List.of(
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

    /** 지역 값이 잘못된 공고 하나 때문에 뒤의 정상 공고까지 저장에 실패하지 않는지 확인합니다. */
    @Test
    void continuesSavingAfterInvalidRegionNotice() {
        clearAnnouncementTables();
        Notice busan = new Notice(
                new SourceKey("2026999999", "2026999999"),
                "부산 오류 공고",
                "부산",
                LocalDate.of(2026, 11, 13),
                "https://example.org/busan",
                "부산광역시",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());
        Notice seoul = munraeNotice();

        SyncResult result = importService.apply(batchWithNotices(
                List.of(busan, seoul),
                Instant.parse("2026-12-08T07:00:00Z"),
                Outcome.COMPLETE));

        assertThat(result.inserted()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where house_manage_no = ?",
                Integer.class, "2026999999"))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select region from announcement where house_manage_no = ?",
                String.class, "2026000560"))
                .isEqualTo("SEOUL");
        // 받기는 다 했어도(COMPLETE) 저장에 실패한 공고가 있으면 실행 기록은 PARTIAL입니다. 누락 오판을 막습니다(#65).
        assertThat(jdbc.queryForObject("select outcome from announcement_import_batch", String.class))
                .isEqualTo("PARTIAL");
    }

    /** 주택형 번호가 중복된 공고가 있어도 뒤의 공고는 저장되고, 중복 주택형은 첫 값만 반영되는지 확인합니다. */
    @Test
    void continuesSavingAfterDuplicateModelNotice() {
        clearAnnouncementTables();
        Model model = new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                Map.of("SUPLY_HSHLDCO", 10));
        Notice duplicateModels = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "중복 모델 공고",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/dup",
                "서울특별시 영등포구",
                "PRIVATE",
                null,
                List.of(model, model),
                List.of(),
                List.of());
        Notice following = new Notice(
                new SourceKey("2026000561", "2026000561"),
                "정상 후속 공고",
                "SEOUL",
                LocalDate.of(2026, 11, 14),
                "https://example.org/ok",
                "서울특별시 영등포구",
                "PRIVATE",
                null,
                List.of(new Model("01", "059.9000A", new BigDecimal("59.9"), 900_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 5))),
                List.of(),
                List.of());

        SyncResult result = importService.apply(batchWithNotices(
                List.of(duplicateModels, following),
                Instant.parse("2026-12-08T07:10:00Z"),
                Outcome.PARTIAL));

        assertThat(result.inserted()).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = (select id from announcement where house_manage_no = ?)",
                Integer.class, "2026000560"))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where house_manage_no = ?",
                Integer.class, "2026000561"))
                .isEqualTo(1);
    }

    /** "서울"·"RANK1" 같은 원천 표기가 DB에는 SEOUL·PRIORITY_1로 통일돼 저장되는지 확인합니다. */
    @Test
    void normalizesKoreanRegionAndRankTypeBeforeStorage() {
        clearAnnouncementTables();
        Notice raw = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "서울",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L, 59, munraeSourceCounts())),
                List.of(new ScheduleSlot(
                        "GENERAL_RANK1_LOCAL",
                        "GENERAL",
                        "RANK1_RECEIPT",
                        "LOCAL",
                        LocalDate.of(2026, 11, 24),
                        LocalDate.of(2026, 11, 24))),
                List.of());

        importService.apply(completeBatch(raw, Instant.parse("2026-12-08T07:50:00Z")));
        Long announcementId = announcementId();

        assertThat(jdbc.queryForObject("select region from announcement where id = ?", String.class, announcementId))
                .isEqualTo("SEOUL");
        assertThat(jdbc.queryForObject(
                """
                        select type from announcement_schedule
                        where announcement_id = ? and event_key = ?
                        """,
                String.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo("PRIORITY_1_RECEIPT");
    }

    /** 청약홈 응답 JSON이 변환을 거쳐 DB까지 올바른 값으로 저장되고, 다시 수집해도 ID·revision이 그대로인지 확인합니다. */
    @Test
    void mapsSourceJsonThroughApplyAndKeepsIdsOnRepeat() {
        clearAnnouncementTables();
        JsonMapper json = JsonMapper.builder().build();
        JsonNode announcement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "해링턴 플레이스 문래",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "PBLANC_URL": "https://example.org/munrae",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 27-1번지 일원",
                  "HOUSE_DTL_SECD": "01",
                  "GNRL_RNK1_CRSPAREA_RCPTDE": "2026-11-24",
                  "GNRL_RNK1_CRSPAREA_ENDDE": "2026-11-24",
                  "GNRL_RNK2_CRSPAREA_RCPTDE": "2026-11-25",
                  "GNRL_RNK2_CRSPAREA_ENDDE": "2026-11-25"
                }
                """);
        JsonNode model = json.readTree("""
                {
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9409A",
                  "LTTOT_TOP_AMOUNT": "182700",
                  "SPSPLY_HSHLDCO": 59,
                  "SUPLY_HSHLDCO": 51,
                  "INSTT_RECOMEND_HSHLDCO": 11,
                  "MNYCH_HSHLDCO": 11,
                  "NWWDS_HSHLDCO": 16,
                  "OLD_PARNTS_SUPORT_HSHLDCO": 3,
                  "LFE_FRST_HSHLDCO": 7,
                  "NWBB_HSHLDCO": 11,
                  "TRANSR_INSTT_ENFSN_HSHLDCO": 0
                }
                """);
        Notice mapped = cheongyakHomeMapper.toNotice(announcement, List.of(model));
        assertThat(mapped.region()).isEqualTo("SEOUL");
        assertThat(mapped.housingAreaCodes()).isNull();
        assertThat(mapped.schedules())
                .anySatisfy(slot -> {
                    assertThat(slot.key()).isEqualTo("GENERAL_RANK1_LOCAL");
                    assertThat(slot.type()).isEqualTo("PRIORITY_1_RECEIPT");
                    assertThat(slot.supplyType()).isEqualTo("GENERAL");
                })
                .anySatisfy(slot -> {
                    assertThat(slot.key()).isEqualTo("GENERAL_RANK2_LOCAL");
                    assertThat(slot.type()).isEqualTo("PRIORITY_2_RECEIPT");
                });

        SyncResult first = importService.apply(completeBatch(mapped, Instant.parse("2026-12-08T08:00:00Z")));
        Long announcementId = announcementId();
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        Long rank1ScheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");

        SyncResult second = importService.apply(completeBatch(mapped, Instant.parse("2026-12-08T09:00:00Z")));

        assertThat(first.inserted()).isEqualTo(1);
        assertThat(second.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select region from announcement where id = ?", String.class, announcementId))
                .isEqualTo("SEOUL");
        assertThat(jdbc.queryForObject(
                "select type from announcement_schedule where id = ?", String.class, rank1ScheduleId))
                .isEqualTo("PRIORITY_1_RECEIPT");
        assertThat(jdbc.queryForObject(
                "select supply_id from announcement_schedule where id = ?", Long.class, rank1ScheduleId))
                .isEqualTo(generalSupplyId);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(rank1ScheduleId);
    }

    /** 정정본에서 없어진 일정만 삭제되고 남은 일정은 ID를 유지하며, revision은 한 번만 오르는지 확인합니다. */
    @Test
    void removesDroppedScheduleOnCorrectionAndKeepsRemainingId() {
        clearAnnouncementTables();
        ScheduleSlot scheduleA = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        ScheduleSlot scheduleB = new ScheduleSlot(
                "GENERAL_RANK1_OTHER_AREA", "GENERAL", "PRIORITY_1_RECEIPT", "OTHER_AREA",
                LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 25));
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 59, List.of(scheduleA, scheduleB)),
                Instant.parse("2026-12-08T08:10:00Z")));
        Long announcementId = announcementId();
        Long scheduleAId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(2);

        ScheduleSlot correctedA = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 26));
        SyncResult revised = importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 26), munraeSourceCounts(), 59, List.of(correctedA)),
                Instant.parse("2026-12-08T08:20:00Z")));

        assertThat(revised.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(scheduleAId);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where id = ?", LocalDate.class, scheduleAId))
                .isEqualTo(LocalDate.of(2026, 11, 26));
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ? and event_key = ?",
                Integer.class, announcementId, "GENERAL_RANK1_OTHER_AREA"))
                .isZero();

        SyncResult unchanged = importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 26), munraeSourceCounts(), 59, List.of(correctedA)),
                Instant.parse("2026-12-08T08:30:00Z")));
        assertThat(unchanged.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
    }

    /** 원천 날짜를 읽지 못한 것뿐인데 기존 일정이 삭제되는 오류를 예방합니다. */
    @Test
    void keepsScheduleWhenSourceDateParseFails() {
        clearAnnouncementTables();
        ScheduleSlot scheduleA = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 59, List.of(scheduleA)),
                Instant.parse("2026-12-08T08:40:00Z")));
        Long announcementId = announcementId();
        Long scheduleAId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");

        Notice parseFailed = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L, 59, munraeSourceCounts())),
                List.of(),
                List.of(new MissingField("GNRL_RNK1_CRSPAREA_RCPTDE", "날짜 형식을 해석할 수 없습니다: bad")));
        importService.apply(completeBatch(parseFailed, Instant.parse("2026-12-08T08:50:00Z")));

        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(scheduleAId);
    }

    /** 일부만 받은 수집에서 종료일이 비었거나 못 읽어도, 이미 저장한 종료일을 지우지 않는지 확인합니다. */
    @Test
    void preservesScheduleEndDateOnPartialUnparseableEnd() {
        clearAnnouncementTables();
        JsonMapper json = JsonMapper.builder().build();
        JsonNode initialAnnouncement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "해링턴 플레이스 문래",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "PBLANC_URL": "https://example.org/munrae",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 27-1번지 일원",
                  "HOUSE_DTL_SECD": "01",
                  "GNRL_RNK1_CRSPAREA_RCPTDE": "2026-11-24",
                  "GNRL_RNK1_CRSPAREA_ENDDE": "2026-11-24"
                }
                """);
        JsonNode model = json.readTree("""
                {
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9409A",
                  "LTTOT_TOP_AMOUNT": "182700",
                  "SPSPLY_HSHLDCO": 59,
                  "SUPLY_HSHLDCO": 51,
                  "INSTT_RECOMEND_HSHLDCO": 11,
                  "MNYCH_HSHLDCO": 11,
                  "NWWDS_HSHLDCO": 16,
                  "OLD_PARNTS_SUPORT_HSHLDCO": 3,
                  "LFE_FRST_HSHLDCO": 7,
                  "NWBB_HSHLDCO": 11,
                  "TRANSR_INSTT_ENFSN_HSHLDCO": 0
                }
                """);
        importService.apply(completeBatch(
                cheongyakHomeMapper.toNotice(initialAnnouncement, List.of(model)),
                Instant.parse("2026-12-08T08:55:00Z")));
        Long announcementId = announcementId();
        Long scheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");
        assertThat(jdbc.queryForObject(
                "select ends_on from announcement_schedule where id = ?", LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 24));

        JsonNode partialAnnouncement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "해링턴 플레이스 문래 정정",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "PBLANC_URL": "https://example.org/munrae",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 27-1번지 일원",
                  "HOUSE_DTL_SECD": "01",
                  "GNRL_RNK1_CRSPAREA_RCPTDE": "2026-11-24",
                  "GNRL_RNK1_CRSPAREA_ENDDE": "not-a-date"
                }
                """);
        Notice partial = cheongyakHomeMapper.toNotice(partialAnnouncement, List.of(model));
        assertThat(partial.schedules()).noneMatch(slot -> "GENERAL_RANK1_LOCAL".equals(slot.key()));
        importService.apply(batchWithNotices(
                List.of(partial), Instant.parse("2026-12-08T08:56:00Z"), Outcome.PARTIAL));

        assertThat(jdbc.queryForObject(
                "select ends_on from announcement_schedule where id = ?", LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where id = ?", Integer.class, scheduleId))
                .isEqualTo(1);
    }

    /** 끝까지 받은 정정본에서 빠진 주택형은 삭제되고, 다시 수집해도 되살아나지 않는지 확인합니다. */
    @Test
    void removesDroppedHousingModelOnCompleteCorrection() {
        clearAnnouncementTables();
        Map<String, Integer> countsA = Map.of("SUPLY_HSHLDCO", 10);
        Map<String, Integer> countsB = Map.of("SUPLY_HSHLDCO", 33);
        Notice bothModels = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, countsB)),
                List.of(),
                List.of());
        importService.apply(completeBatch(bothModels, Instant.parse("2026-12-08T11:00:00Z")));
        Long announcementId = announcementId();
        Long modelAId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_key = ?",
                Long.class, announcementId, "01");
        Long modelBId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_key = ?",
                Long.class, announcementId, "02");
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        assertThat(jdbc.queryForObject(
                """
                        select household_count from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                Integer.class, announcementId, modelBId, generalSupplyId))
                .isEqualTo(33);

        Notice onlyA = new Notice(
                bothModels.key(),
                bothModels.title(),
                bothModels.region(),
                bothModels.noticeDate(),
                bothModels.officialUrl(),
                bothModels.sourceAddress(),
                bothModels.housingClassification(),
                bothModels.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA)),
                List.of(),
                List.of());
        SyncResult firstCorrection = importService.apply(completeBatch(onlyA, Instant.parse("2026-12-08T11:10:00Z")));
        assertThat(firstCorrection.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ? and model_key = ?",
                Integer.class, announcementId, "02"))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model_supply where announcement_id = ? and housing_model_id = ?",
                Integer.class, announcementId, modelBId))
                .isZero();
        assertThat(jdbc.queryForObject(
                """
                        select household_count from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                Integer.class, announcementId, modelAId, generalSupplyId))
                .isEqualTo(10);
        assertThat(jdbc.queryForObject(
                """
                        select status from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                String.class, announcementId, modelAId, generalSupplyId))
                .isEqualTo("CONFIRMED");
        var detail = queryService.getAnnouncement(announcementId);
        var detailModels = detail.complexes().stream()
                .flatMap(complex -> complex.housingModels().stream())
                .toList();
        assertThat(detailModels).extracting(model -> model.name()).containsExactly("084.9409A");
        assertThat(detailModels.getFirst().supplyQuantities())
                .anySatisfy(quantity -> {
                    assertThat(quantity.supplyId()).isEqualTo(generalSupplyId.toString());
                    assertThat(quantity.householdCount()).isEqualTo(10);
                    assertThat(quantity.status()).isEqualTo("CONFIRMED");
                });
        assertThat(queryService.requireEligibilitySource(announcementId, generalSupplyId, modelAId).model()
                .householdCount())
                .isEqualTo(10);
        assertThatThrownBy(() -> queryService.requireEligibilitySource(announcementId, generalSupplyId, modelBId))
                .isInstanceOf(ApiException.class);

        SyncResult secondCorrection = importService.apply(completeBatch(onlyA, Instant.parse("2026-12-08T11:20:00Z")));
        assertThat(secondCorrection.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select model_key from housing_model where announcement_id = ?",
                String.class, announcementId))
                .isEqualTo("01");
    }

    /** 일부만 받은 수집에서 안 보이는 주택형은 지우지 않고 revision도 올리지 않는지 확인합니다. */
    @Test
    void preservesHousingModelWhenPartialOmitsIt() {
        clearAnnouncementTables();
        Map<String, Integer> countsA = Map.of("SUPLY_HSHLDCO", 10);
        Map<String, Integer> countsB = Map.of("SUPLY_HSHLDCO", 33);
        Notice bothModels = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, countsB)),
                List.of(),
                List.of());
        importService.apply(completeBatch(bothModels, Instant.parse("2026-12-08T12:00:00Z")));
        Long announcementId = announcementId();
        Long modelBId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_key = ?",
                Long.class, announcementId, "02");

        Notice partialOnlyA = new Notice(
                bothModels.key(),
                bothModels.title(),
                bothModels.region(),
                bothModels.noticeDate(),
                bothModels.officialUrl(),
                bothModels.sourceAddress(),
                bothModels.housingClassification(),
                bothModels.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA)),
                List.of(),
                List.of());
        SyncResult partial = importService.apply(batchWithNotices(
                List.of(partialOnlyA), Instant.parse("2026-12-08T12:10:00Z"), Outcome.PARTIAL));

        assertThat(partial.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ? and model_key = ?",
                Integer.class, announcementId, "02"))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                """
                        select household_count from housing_model_supply
                        where announcement_id = ? and housing_model_id = ?
                        """,
                Integer.class, announcementId, modelBId))
                .isEqualTo(33);
    }

    /** 일부 수집 때문에 남겨 둔 주택형도, 이후 끝까지 받은 수집에 없으면 삭제되는지 확인합니다. */
    @Test
    void deletesPreservedHousingModelWhenLaterCompleteOmitsIt() {
        clearAnnouncementTables();
        Map<String, Integer> countsA = Map.of("SUPLY_HSHLDCO", 10);
        Map<String, Integer> countsB = Map.of("SUPLY_HSHLDCO", 33);
        Notice bothModels = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, countsB)),
                List.of(),
                List.of());
        importService.apply(completeBatch(bothModels, Instant.parse("2026-12-08T12:20:00Z")));
        Long announcementId = announcementId();

        Notice partialOnlyA = new Notice(
                bothModels.key(),
                bothModels.title(),
                bothModels.region(),
                bothModels.noticeDate(),
                bothModels.officialUrl(),
                bothModels.sourceAddress(),
                bothModels.housingClassification(),
                bothModels.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA)),
                List.of(),
                List.of());
        assertThat(importService.apply(batchWithNotices(
                List.of(partialOnlyA), Instant.parse("2026-12-08T12:30:00Z"), Outcome.PARTIAL)).unchanged())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(2);

        SyncResult completeOnlyA = importService.apply(completeBatch(
                partialOnlyA, Instant.parse("2026-12-08T12:40:00Z")));
        assertThat(completeOnlyA.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select model_key from housing_model where announcement_id = ?",
                String.class, announcementId))
                .isEqualTo("01");
    }

    /**
     * 전체(A·B) → 일부(A) → 실패 → 전체(A) → 같은 전체 순으로 수집합니다.
     * B는 일부·실패 동안 남고 마지막 전체 수집에서 삭제되며, 그 뒤 재수집은 "변경 없음"이어야 합니다.
     */
    @Test
    void removesPreservedHousingModelAfterPartialFailedThenComplete() {
        clearAnnouncementTables();
        Map<String, Integer> countsA = Map.of("SUPLY_HSHLDCO", 51);
        Map<String, Integer> countsB = Map.of("SUPLY_HSHLDCO", 33);
        Notice both = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, countsB)),
                List.of(),
                List.of());
        Notice onlyA = new Notice(
                both.key(), both.title(), both.region(), both.noticeDate(), both.officialUrl(),
                both.sourceAddress(), both.housingClassification(), both.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA)),
                List.of(), List.of());

        importService.apply(completeBatch(both, Instant.parse("2026-12-08T13:00:00Z")));
        Long announcementId = announcementId();
        assertThat(importService.apply(batchWithNotices(
                List.of(onlyA), Instant.parse("2026-12-08T13:10:00Z"), Outcome.PARTIAL)).unchanged())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);

        importService.apply(batchWithNotices(
                List.of(), Instant.parse("2026-12-08T13:20:00Z"), Outcome.FAILED));
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(2);

        assertThat(importService.apply(completeBatch(onlyA, Instant.parse("2026-12-08T13:30:00Z"))).revised())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);

        assertThat(importService.apply(completeBatch(onlyA, Instant.parse("2026-12-08T13:40:00Z"))).unchanged())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
    }

    /** 일반공급이 0→51세대로 바뀌면, 남겨 둔 접수 일정이 ID·기간을 유지한 채 새 공급에 연결되는지 확인합니다. */
    @Test
    void linksPreservedScheduleToNewSupplyOnPartialQuantityIncrease() {
        clearAnnouncementTables();
        Map<String, Integer> zeroCounts = new LinkedHashMap<>();
        zeroCounts.put("SUPLY_HSHLDCO", 0);
        ScheduleSlot localRank1 = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        Notice initial = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, zeroCounts)),
                List.of(localRank1),
                List.of());
        importService.apply(completeBatch(initial, Instant.parse("2026-12-08T14:00:00Z")));
        Long announcementId = announcementId();
        Long scheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");
        assertThat(jdbc.queryForObject(
                "select supply_id from announcement_schedule where id = ?", Long.class, scheduleId))
                .isNull();

        Map<String, Integer> positiveCounts = Map.of("SUPLY_HSHLDCO", 51);
        Notice partialWithoutSchedule = new Notice(
                initial.key(), initial.title(), initial.region(), initial.noticeDate(),
                initial.officialUrl(), initial.sourceAddress(), initial.housingClassification(),
                initial.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, positiveCounts)),
                List.of(), List.of());
        SyncResult revised = importService.apply(batchWithNotices(
                List.of(partialWithoutSchedule), Instant.parse("2026-12-08T14:10:00Z"), Outcome.PARTIAL));
        assertThat(revised.revised()).isEqualTo(1);
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(scheduleId);
        assertThat(jdbc.queryForObject(
                "select supply_id from announcement_schedule where id = ?", Long.class, scheduleId))
                .isEqualTo(generalSupplyId);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where id = ?",
                LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(queryService.requireEligibilitySource(announcementId, generalSupplyId, null).schedules())
                .isNotEmpty();

        SyncResult sameAgain = importService.apply(batchWithNotices(
                List.of(partialWithoutSchedule), Instant.parse("2026-12-08T14:20:00Z"), Outcome.PARTIAL));
        assertThat(sameAgain.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
    }

    /** 같은 공고가 제목만 다르게 두 번 들어온 배치를 반복해도 revision이 계속 오르지 않는지 확인합니다. */
    @Test
    void doesNotKeepRevisingWhenDuplicateKeysRepeat() {
        clearAnnouncementTables();
        Notice titleA = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "제목A",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(), List.of());
        Notice titleB = new Notice(
                titleA.key(), "제목B", titleA.region(), titleA.noticeDate(), titleA.officialUrl(),
                titleA.sourceAddress(), titleA.housingClassification(), titleA.housingAreaCodes(),
                titleA.models(), titleA.schedules(), titleA.missingFields());

        SyncResult first = importService.apply(batchWithNotices(
                List.of(titleA, titleB), Instant.parse("2026-12-08T15:00:00Z"), Outcome.PARTIAL));
        assertThat(first.inserted()).isEqualTo(1);
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject("select title from announcement where id = ?", String.class, announcementId))
                .isEqualTo("제목B");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);

        SyncResult second = importService.apply(batchWithNotices(
                List.of(titleA, titleB), Instant.parse("2026-12-08T15:10:00Z"), Outcome.PARTIAL));
        assertThat(second.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select title from announcement where id = ?", String.class, announcementId))
                .isEqualTo("제목B");
    }

    /**
     * 잘못된 세대수, 빈 값, 빠진 항목을 구분해 사유를 남기는지 확인합니다.
     * "1,2" 같은 표기를 12세대로 확정해 버리는 것을 막습니다.
     */
    @Test
    void preservesInvalidQuantityReasonsAndNewbornDeferral() {
        clearAnnouncementTables();
        var json = JsonMapper.builder().build();
        JsonNode announcement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "수량 보류 공고",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "PBLANC_URL": "https://example.org/munrae",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 27-1번지 일원",
                  "HOUSE_DTL_SECD": "01"
                }
                """);
        JsonNode invalidModel = json.readTree("""
                {
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9409A",
                  "LTTOT_TOP_AMOUNT": "100000",
                  "SPSPLY_HSHLDCO": 48,
                  "SUPLY_HSHLDCO": "oops",
                  "NWBB_HSHLDCO": 11,
                  "MNYCH_HSHLDCO": "1,2"
                }
                """);
        Notice invalidNotice = cheongyakHomeMapper.toNotice(announcement, List.of(invalidModel));
        assertThat(invalidNotice.models().getFirst().sourceSupplyCounts().containsKey("SUPLY_HSHLDCO")).isFalse();
        assertThat(invalidNotice.models().getFirst().sourceSupplyCounts().containsKey("MNYCH_HSHLDCO")).isFalse();
        assertThat(invalidNotice.missingFields())
                .anyMatch(f -> "models[01].SUPLY_HSHLDCO".equals(f.field()))
                .anyMatch(f -> "models[01].MNYCH_HSHLDCO".equals(f.field()));

        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), Map.of("SUPLY_HSHLDCO", 51), 0, List.of()),
                Instant.parse("2026-12-08T16:00:00Z")));
        Long announcementId = announcementId();
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        Long modelId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ?", Long.class, announcementId);

        importService.apply(completeBatch(invalidNotice, Instant.parse("2026-12-08T16:05:00Z")));
        assertThat(jdbc.queryForObject(
                """
                        select status from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                String.class, announcementId, modelId, generalSupplyId))
                .isEqualTo("UNVERIFIED_MAPPING");
        assertThat(queryService.getAnnouncement(announcementId).missingFields())
                .anyMatch(f -> f.field().contains("SUPLY_HSHLDCO"))
                .anyMatch(f -> f.field().contains("MNYCH_HSHLDCO"))
                .anyMatch(f -> f.cause() != null && f.cause().contains("신생아"));

        Map<String, Integer> nullCounts = new LinkedHashMap<>();
        nullCounts.put("SUPLY_HSHLDCO", null);
        Notice explicitNull = new Notice(
                invalidNotice.key(), invalidNotice.title(), invalidNotice.region(), invalidNotice.noticeDate(),
                invalidNotice.officialUrl(), invalidNotice.sourceAddress(), invalidNotice.housingClassification(),
                invalidNotice.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, nullCounts)),
                List.of(), List.of());
        importService.apply(completeBatch(explicitNull, Instant.parse("2026-12-08T16:10:00Z")));
        assertThat(jdbc.queryForObject(
                """
                        select status from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                String.class, announcementId, modelId, generalSupplyId))
                .isEqualTo("SOURCE_EMPTY");

        Notice keyMissing = new Notice(
                invalidNotice.key(), invalidNotice.title(), invalidNotice.region(), invalidNotice.noticeDate(),
                invalidNotice.officialUrl(), invalidNotice.sourceAddress(), invalidNotice.housingClassification(),
                invalidNotice.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, Map.of())),
                List.of(), List.of());
        importService.apply(completeBatch(keyMissing, Instant.parse("2026-12-08T16:15:00Z")));
        assertThat(jdbc.queryForObject(
                """
                        select status from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                String.class, announcementId, modelId, generalSupplyId))
                .isEqualTo("UNVERIFIED_MAPPING");
    }

    /**
     * 주택형 순서만 바뀐 재수집은 revision을 올리지 않는지,
     * 주소 없는 정정 뒤 주택형이 하나도 없는 자동 생성 단지가 상세에 남지 않는지 확인합니다.
     */
    @Test
    void keepsRevisionWhenModelOrderChangesAndClearsEmptyAutoComplex() {
        clearAnnouncementTables();
        var missingA = new MissingField("models[01].LTTOT_TOP_AMOUNT", "분양 최고가를 숫자로 해석할 수 없음: 가격미정");
        Notice orderAb = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), null, 0, Map.of("SUPLY_HSHLDCO", 10)),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0,
                                Map.of("SUPLY_HSHLDCO", 33))),
                List.of(),
                List.of(missingA));
        Notice orderBa = new Notice(
                orderAb.key(), orderAb.title(), orderAb.region(), orderAb.noticeDate(),
                orderAb.officialUrl(), orderAb.sourceAddress(), orderAb.housingClassification(),
                orderAb.housingAreaCodes(),
                List.of(
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0,
                                Map.of("SUPLY_HSHLDCO", 33)),
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), null, 0, Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of(missingA));
        importService.apply(completeBatch(orderAb, Instant.parse("2026-12-08T17:00:00Z")));
        Long announcementId = announcementId();
        assertThat(importService.apply(completeBatch(orderBa, Instant.parse("2026-12-08T17:10:00Z"))).unchanged())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from notice_complex where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);

        Notice noAddress = new Notice(
                orderAb.key(), orderAb.title(), orderAb.region(), orderAb.noticeDate(),
                orderAb.officialUrl(), null, orderAb.housingClassification(),
                orderAb.housingAreaCodes(), orderBa.models(), List.of(), List.of(missingA));
        assertThat(importService.apply(completeBatch(noAddress, Instant.parse("2026-12-08T17:20:00Z"))).revised())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from notice_complex where announcement_id = ?",
                Integer.class, announcementId))
                .isZero();
        assertThat(queryService.getAnnouncement(announcementId).complexes()).isEmpty();
    }

    /** 세대수 데이터를 읽지 못하면 그 수집을 "일부"로 기록하고 기존 주택형을 지우지 않는지 확인합니다. */
    @Test
    void preservesExistingModelsWhenQuantityMappingForcesPartial() {
        clearAnnouncementTables();
        Map<String, Integer> countsA = Map.of("SUPLY_HSHLDCO", 51);
        Map<String, Integer> countsB = Map.of("SUPLY_HSHLDCO", 33);
        Notice both = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, countsA),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, countsB)),
                List.of(), List.of());
        importService.apply(completeBatch(both, Instant.parse("2026-12-08T19:00:00Z")));
        Long announcementId = announcementId();

        var json = JsonMapper.builder().build();
        JsonNode announcement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "해링턴 플레이스 문래",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "PBLANC_URL": "https://example.org/munrae",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 27-1번지 일원",
                  "HOUSE_DTL_SECD": "01"
                }
                """);
        JsonNode onlyAWithBadQty = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9409A",
                  "LTTOT_TOP_AMOUNT": "100000",
                  "SUPLY_HSHLDCO": {}
                }
                """);
        Notice mapped = cheongyakHomeMapper.toNotice(announcement, List.of(onlyAWithBadQty));
        assertThat(AnnouncementSyncJob.hasQuantityMappingFailure(mapped)).isTrue();

        // SyncJob이 수량 매핑 실패를 PARTIAL로 내리는 경로는 FlowTest에서 검증하고,
        // 여기서는 PARTIAL 적용 시 기존 주택형이 삭제되지 않는 저장 쪽을 확인함.
        importService.apply(batchWithNotices(
                List.of(mapped), Instant.parse("2026-12-08T19:05:00Z"), Outcome.PARTIAL));
        assertThat(jdbc.queryForObject(
                "select outcome from announcement_import_batch order by id desc limit 1", String.class))
                .isEqualTo("PARTIAL");
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(2);
    }

    /** 주소 있음 → 주소 없는 일부 수집 → 전체 수집 순서에서 빈 자동 생성 단지가 정리되는지 확인합니다. */
    @Test
    void clearsEmptyAutoComplexOnCompleteAfterAddresslessPartial() {
        clearAnnouncementTables();
        Notice withAddress = munraeNotice(LocalDate.of(2026, 11, 24), Map.of("SUPLY_HSHLDCO", 10), 0, List.of());
        importService.apply(completeBatch(withAddress, Instant.parse("2026-12-08T19:10:00Z")));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject(
                "select count(*) from notice_complex where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);

        Notice noAddress = new Notice(
                withAddress.key(), withAddress.title(), withAddress.region(), withAddress.noticeDate(),
                withAddress.officialUrl(), null, withAddress.housingClassification(),
                withAddress.housingAreaCodes(), withAddress.models(), List.of(), List.of());
        assertThat(importService.apply(batchWithNotices(
                List.of(noAddress), Instant.parse("2026-12-08T19:20:00Z"), Outcome.PARTIAL)).revised())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from notice_complex where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);

        Long beforeCleanup = jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId);
        // 주택형 내용 비교값(지문)은 같아도 상세에 보이는 단지 목록이 바뀌므로 revision을 올립니다.
        assertThat(importService.apply(completeBatch(noAddress, Instant.parse("2026-12-08T19:30:00Z"))).revised())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from notice_complex where announcement_id = ?",
                Integer.class, announcementId))
                .isZero();
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(beforeCleanup + 1);
        assertThat(queryService.getAnnouncement(announcementId).complexes()).isEmpty();
    }

    /**
     * 남겨 둔 주택형 B에도 전체 수집 때 0세대 정보가 생기는지,
     * 사람이 확인한(VERIFIED) 단지가 자동 단지로 바뀌거나 삭제되지 않는지 확인합니다.
     */
    @Test
    void createsZeroQuantityForPreservedModelOnCompleteAndKeepsVerifiedComplex() {
        clearAnnouncementTables();
        Map<String, Integer> zero = Map.of("SUPLY_HSHLDCO", 0);
        Notice bothZero = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, zero),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, zero)),
                List.of(), List.of());
        importService.apply(completeBatch(bothZero, Instant.parse("2026-12-08T19:40:00Z")));
        Long announcementId = announcementId();
        Long complexId = jdbc.queryForObject(
                "select id from notice_complex where announcement_id = ?", Long.class, announcementId);
        jdbc.update("update notice_complex set association_status = ? where id = ?", "VERIFIED", complexId);

        Notice partialA = new Notice(
                bothZero.key(), bothZero.title(), bothZero.region(), bothZero.noticeDate(),
                bothZero.officialUrl(), bothZero.sourceAddress(), bothZero.housingClassification(),
                bothZero.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 51))),
                List.of(), List.of());
        importService.apply(batchWithNotices(
                List.of(partialA), Instant.parse("2026-12-08T19:50:00Z"), Outcome.PARTIAL));
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        Long modelBId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_key = ?",
                Long.class, announcementId, "02");
        assertThat(jdbc.queryForObject(
                """
                        select count(*) from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                Integer.class, announcementId, modelBId, generalSupplyId))
                .isZero();

        Notice completeBoth = new Notice(
                bothZero.key(), bothZero.title(), bothZero.region(), bothZero.noticeDate(),
                bothZero.officialUrl(), bothZero.sourceAddress(), bothZero.housingClassification(),
                bothZero.housingAreaCodes(),
                List.of(
                        new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                                Map.of("SUPLY_HSHLDCO", 51)),
                        new Model("02", "084.9409B", new BigDecimal("84.9409"), 1_100_000_000L, 0, zero)),
                List.of(), List.of());
        importService.apply(completeBatch(completeBoth, Instant.parse("2026-12-08T20:00:00Z")));
        assertThat(jdbc.queryForObject(
                """
                        select household_count from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                Integer.class, announcementId, modelBId, generalSupplyId))
                .isZero();
        assertThat(jdbc.queryForObject(
                """
                        select status from housing_model_supply
                        where announcement_id = ? and housing_model_id = ? and supply_id = ?
                        """,
                String.class, announcementId, modelBId, generalSupplyId))
                .isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject(
                "select association_status from notice_complex where id = ?", String.class, complexId))
                .isEqualTo("VERIFIED");
        assertThat(queryService.getAnnouncement(announcementId).complexes())
                .anySatisfy(complex -> assertThat(complex.associationStatus()).isEqualTo("VERIFIED"));
    }

    /** 일정 종료일을 읽지 못해 일정이 빠진 전체 수집에서도, 남겨 둔 일정이 새 공급에 연결되는지 확인합니다. */
    @Test
    void linksPreservedScheduleWhenCompleteOmitsSlotForParseFailure() {
        clearAnnouncementTables();
        Map<String, Integer> zeroCounts = new LinkedHashMap<>();
        zeroCounts.put("SUPLY_HSHLDCO", 0);
        ScheduleSlot localRank1 = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        Notice initial = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, zeroCounts)),
                List.of(localRank1), List.of());
        importService.apply(completeBatch(initial, Instant.parse("2026-12-08T20:10:00Z")));
        Long announcementId = announcementId();
        Long scheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");

        Notice parseFailedEnd = new Notice(
                initial.key(), initial.title(), initial.region(), initial.noticeDate(),
                initial.officialUrl(), initial.sourceAddress(), initial.housingClassification(),
                initial.housingAreaCodes(),
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 51))),
                List.of(),
                List.of(new MissingField("GNRL_RNK1_CRSPAREA_ENDDE", "날짜 형식을 해석할 수 없습니다: broken")));
        assertThat(importService.apply(completeBatch(parseFailedEnd, Instant.parse("2026-12-08T20:20:00Z"))).revised())
                .isEqualTo(1);
        Long generalSupplyId = supplyId(announcementId, "GENERAL");
        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(scheduleId);
        assertThat(jdbc.queryForObject(
                "select supply_id from announcement_schedule where id = ?", Long.class, scheduleId))
                .isEqualTo(generalSupplyId);
        assertThat(queryService.requireEligibilitySource(announcementId, generalSupplyId, null).schedules())
                .isNotEmpty();
    }

    /**
     * 특별공급 총계만 있고 세부 수가 없는 국민주택 공고는 그 공고만 보류(사유 기록, 기존 데이터 유지)하고,
     * 수집 전체는 "전체 완료"로 남는지 확인합니다.
     */
    @Test
    void recordsSpecialTotalOnlyDeferralPerNoticeWithoutBatchPartial() {
        clearAnnouncementTables();
        Map<String, Integer> totalOnly = specialDetailCounts(0, 0, 0, 0, 0, 0, 0);
        totalOnly.put("SUPLY_HSHLDCO", 0);
        Notice nationalTotalOnly = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "신혼희망타운 총계만",
                "GYEONGGI",
                LocalDate.of(2026, 3, 1),
                "https://example.org/hope",
                "경기도 성남시",
                "NATIONAL",
                null,
                List.of(new Model("01", "059A", new BigDecimal("59.0"), 300_000_000L, 120, totalOnly)),
                List.of(), List.of());
        SyncResult first = importService.apply(completeBatch(nationalTotalOnly, Instant.parse("2026-12-08T21:00:00Z")));
        assertThat(first.inserted()).isEqualTo(1);
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject("select outcome from announcement_import_batch", String.class))
                .isEqualTo("COMPLETE");
        assertThat(queryService.getAnnouncement(announcementId).missingFields())
                .anyMatch(f -> f.field().contains("SPSPLY_HSHLDCO") && f.cause().contains("특별공급 총세대"));
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_supply where announcement_id = ?",
                Integer.class, announcementId))
                .isZero();

        Map<String, Integer> matching = specialDetailCounts(10, 20, 30, 5, 15, 0, 40);
        matching.put("SUPLY_HSHLDCO", 0);
        Notice matched = new Notice(
                new SourceKey("2026000561", "2026000561"),
                "세부 합 일치",
                "GYEONGGI",
                LocalDate.of(2026, 3, 1),
                "https://example.org/ok",
                "경기도 수원시",
                "NATIONAL",
                null,
                List.of(new Model("01", "059A", new BigDecimal("59.0"), 300_000_000L, 120, matching)),
                List.of(), List.of());
        importService.apply(completeBatch(matched, Instant.parse("2026-12-08T21:10:00Z")));
        Long matchedId = jdbc.queryForObject(
                "select id from announcement where house_manage_no = ?", Long.class, "2026000561");
        assertThat(queryService.getAnnouncement(matchedId).missingFields())
                .noneMatch(f -> f.cause() != null && f.cause().contains("특별공급 총세대"));
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_supply where announcement_id = ?",
                Integer.class, matchedId))
                .isGreaterThan(0);

        Map<String, Integer> withGeneral = Map.of("SUPLY_HSHLDCO", 51);
        Notice existing = new Notice(
                new SourceKey("2026000562", "2026000562"),
                "정정 전 일반공급",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/before",
                "서울특별시 영등포구",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084A", new BigDecimal("84.0"), 1_000_000_000L, 0, withGeneral),
                        new Model("02", "084B", new BigDecimal("84.0"), 1_100_000_000L, 0, withGeneral)),
                List.of(), List.of());
        importService.apply(completeBatch(existing, Instant.parse("2026-12-08T21:20:00Z")));
        Long revisedId = jdbc.queryForObject(
                "select id from announcement where house_manage_no = ?", Long.class, "2026000562");
        Notice correctedToTotalOnly = new Notice(
                existing.key(), existing.title(), existing.region(), existing.noticeDate(),
                existing.officialUrl(), existing.sourceAddress(), existing.housingClassification(),
                existing.housingAreaCodes(),
                List.of(new Model("01", "084A", new BigDecimal("84.0"), 1_000_000_000L, 80, totalOnly)),
                List.of(), List.of());
        importService.apply(completeBatch(correctedToTotalOnly, Instant.parse("2026-12-08T21:30:00Z")));
        assertThat(jdbc.queryForObject(
                "select outcome from announcement_import_batch order by id desc limit 1", String.class))
                .isEqualTo("COMPLETE");
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, revisedId))
                .isEqualTo(2);
        assertThat(queryService.getAnnouncement(revisedId).missingFields())
                .anyMatch(f -> f.field().contains("SPSPLY_HSHLDCO"));
    }

    /** 한 배치에 정상 공고와 총계 불일치 공고가 섞이면, 정상 공고만 빠진 주택형을 삭제하는지 확인합니다. */
    @Test
    void completeBatchDeletesOnlyOnNormalNoticeWhenSpecialTotalMismatchSharesBatch() {
        clearAnnouncementTables();
        Map<String, Integer> general = Map.of("SUPLY_HSHLDCO", 51);
        Notice normalBoth = new Notice(
                new SourceKey("2026000700", "2026000700"),
                "정상 정정 대상",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/normal",
                "서울특별시 영등포구",
                "PRIVATE",
                null,
                List.of(
                        new Model("01", "084A", new BigDecimal("84.0"), 1_000_000_000L, 0, general),
                        new Model("02", "084B", new BigDecimal("84.0"), 1_100_000_000L, 0, general)),
                List.of(), List.of());
        Map<String, Integer> totalOnly = specialDetailCounts(0, 0, 0, 0, 0, 0, 0);
        totalOnly.put("SUPLY_HSHLDCO", 0);
        Notice mismatchBoth = new Notice(
                new SourceKey("2026000701", "2026000701"),
                "총계 불일치 대상",
                "GYEONGGI",
                LocalDate.of(2026, 3, 1),
                "https://example.org/mismatch",
                "경기도 성남시",
                "NATIONAL",
                null,
                List.of(
                        new Model("01", "059A", new BigDecimal("59.0"), 300_000_000L, 0, general),
                        new Model("02", "059B", new BigDecimal("59.0"), 310_000_000L, 0, general)),
                List.of(), List.of());
        importService.apply(batchWithNotices(
                List.of(normalBoth, mismatchBoth), Instant.parse("2026-12-08T21:40:00Z"), Outcome.COMPLETE));
        Long normalId = jdbc.queryForObject(
                "select id from announcement where house_manage_no = ?", Long.class, "2026000700");
        Long mismatchId = jdbc.queryForObject(
                "select id from announcement where house_manage_no = ?", Long.class, "2026000701");

        Notice normalOnlyA = new Notice(
                normalBoth.key(), normalBoth.title(), normalBoth.region(), normalBoth.noticeDate(),
                normalBoth.officialUrl(), normalBoth.sourceAddress(), normalBoth.housingClassification(),
                normalBoth.housingAreaCodes(),
                List.of(new Model("01", "084A", new BigDecimal("84.0"), 1_000_000_000L, 0, general)),
                List.of(), List.of());
        Notice mismatchTotalOnly = new Notice(
                mismatchBoth.key(), mismatchBoth.title(), mismatchBoth.region(), mismatchBoth.noticeDate(),
                mismatchBoth.officialUrl(), mismatchBoth.sourceAddress(), mismatchBoth.housingClassification(),
                mismatchBoth.housingAreaCodes(),
                List.of(new Model("01", "059A", new BigDecimal("59.0"), 300_000_000L, 120, totalOnly)),
                List.of(), List.of());
        importService.apply(batchWithNotices(
                List.of(normalOnlyA, mismatchTotalOnly), Instant.parse("2026-12-08T21:50:00Z"), Outcome.COMPLETE));

        assertThat(jdbc.queryForObject(
                "select outcome from announcement_import_batch order by id desc limit 1", String.class))
                .isEqualTo("COMPLETE");
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, normalId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select model_key from housing_model where announcement_id = ?",
                String.class, normalId))
                .isEqualTo("01");
        assertThat(jdbc.queryForObject(
                "select count(*) from housing_model where announcement_id = ?",
                Integer.class, mismatchId))
                .isEqualTo(2);
        assertThat(queryService.getAnnouncement(mismatchId).missingFields())
                .anyMatch(f -> f.field().contains("SPSPLY_HSHLDCO"));
    }

    /** 신생아 특별공급을 확정하지 못한 이유(빈 항목·합계 불일치)가 공고의 missingFields에 남는지 확인합니다. */
    @Test
    void recordsNewbornDeferralForNullAuditFieldAndSumMismatch() {
        clearAnnouncementTables();
        Map<String, Integer> nullAudit = munraeSourceCounts();
        nullAudit.put("INSTT_RECOMEND_HSHLDCO", null);
        Notice nullFieldNotice = munraeNotice(LocalDate.of(2026, 11, 24), nullAudit, 59, List.of());
        importService.apply(completeBatch(nullFieldNotice, Instant.parse("2026-12-08T20:30:00Z")));
        Long announcementId = announcementId();
        assertThat(queryService.getAnnouncement(announcementId).missingFields())
                .anyMatch(f -> f.field().contains("INSTT_RECOMEND_HSHLDCO")
                        && f.cause().contains("비어"));

        Map<String, Integer> mismatch = munraeSourceCounts();
        mismatch.put("NWBB_HSHLDCO", 11);
        Notice mismatchNotice = munraeNotice(LocalDate.of(2026, 11, 24), mismatch, 99, List.of());
        importService.apply(completeBatch(mismatchNotice, Instant.parse("2026-12-08T20:40:00Z")));
        assertThat(queryService.getAnnouncement(announcementId).missingFields())
                .anyMatch(f -> f.cause() != null && f.cause().contains("합계"));
    }

    /** 늦게 도착한 옛 수집 결과가 최신 내용을 덮어쓰지 않는지 확인합니다. */
    @Test
    void rejectsStaleObservationAgainstNewerLastSeen() {
        clearAnnouncementTables();
        Notice first = munraeNotice();
        Notice newerTitle = new Notice(
                first.key(), "최신 제목", first.region(), first.noticeDate(), first.officialUrl(),
                first.sourceAddress(), first.housingClassification(), first.housingAreaCodes(),
                first.models(), first.schedules(), first.missingFields());
        importService.apply(completeBatch(newerTitle, Instant.parse("2026-12-08T18:10:00Z")));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject("select title from announcement where id = ?", String.class, announcementId))
                .isEqualTo("최신 제목");
        long revision = jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId);

        Notice olderTitle = new Notice(
                first.key(), "오래된 제목", first.region(), first.noticeDate(), first.officialUrl(),
                first.sourceAddress(), first.housingClassification(), first.housingAreaCodes(),
                first.models(), first.schedules(), first.missingFields());
        SyncResult stale = importService.apply(completeBatch(olderTitle, Instant.parse("2026-12-08T18:00:00Z")));
        assertThat(stale.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select title from announcement where id = ?", String.class, announcementId))
                .isEqualTo("최신 제목");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(revision);
    }

    /** 누락 처리 뒤에 도착한 중간 시각(누락 처리보다 과거)의 관측이 공고를 되살리지 않는지 확인합니다(#249). */
    @Test
    void lateBatchBeforeMissingDoesNotResurrectAnnouncement() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();

        SyncResult missingResult = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T05:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));
        assertThat(missingResult).isEqualTo(new SyncResult(0, 0, 0, 1, 0));
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);

        // T1(00:00) < T2(03:00) < T3(05:00): T2 배치가 늦게 도착해도 누락 상태를 되돌리지 않습니다.
        SyncResult late = importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T03:00:00Z")));
        assertThat(late.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select updated_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isEqualTo(OffsetDateTime.parse("2026-12-08T05:00:00Z"));
        assertThat(jdbc.queryForObject(
                "select last_seen_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isEqualTo(OffsetDateTime.parse("2026-12-08T00:00:00Z"));

        // 누락 처리보다 늦은 관측은 기존대로 ACTIVE로 재등장합니다.
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T05:10:00Z")));
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(3L);
    }

    /** 공급에 연결되지 않은 일반공급 일정이 일부 수집에서 빠져도 revision이 오르지 않는지 확인합니다. */
    @Test
    void keepsRevisionWhenPartialOmitsUnlinkedGeneralSchedule() {
        clearAnnouncementTables();
        Map<String, Integer> zeroCounts = new LinkedHashMap<>();
        zeroCounts.put("SUPLY_HSHLDCO", 0);
        Notice withUnlinkedSchedule = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/munrae",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0, zeroCounts)),
                List.of(new ScheduleSlot(
                        "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))),
                List.of());
        importService.apply(completeBatch(withUnlinkedSchedule, Instant.parse("2026-12-08T11:30:00Z")));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject(
                "select supply_id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isNull();
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);

        Notice partialWithoutSchedule = new Notice(
                withUnlinkedSchedule.key(),
                withUnlinkedSchedule.title(),
                withUnlinkedSchedule.region(),
                withUnlinkedSchedule.noticeDate(),
                withUnlinkedSchedule.officialUrl(),
                withUnlinkedSchedule.sourceAddress(),
                withUnlinkedSchedule.housingClassification(),
                withUnlinkedSchedule.housingAreaCodes(),
                withUnlinkedSchedule.models(),
                List.of(),
                List.of());
        SyncResult partial = importService.apply(batchWithNotices(
                List.of(partialWithoutSchedule), Instant.parse("2026-12-08T11:40:00Z"), Outcome.PARTIAL));

        assertThat(partial.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ? and event_key = ?",
                Integer.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(1);
    }

    /** 일부 수집 때 남겨 둔 일정도, 이후 전체 수집에 없으면 삭제되는지 확인합니다. */
    @Test
    void deletesPreservedScheduleWhenLaterCompleteOmitsIt() {
        clearAnnouncementTables();
        ScheduleSlot scheduleA = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 59, List.of(scheduleA)),
                Instant.parse("2026-12-08T10:00:00Z")));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);

        Notice partialWithoutSchedule = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래 PARTIAL",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/"
                        + "%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L, 59, munraeSourceCounts())),
                List.of(),
                List.of());
        SyncResult partialResult = importService.apply(batchWithNotices(
                List.of(partialWithoutSchedule), Instant.parse("2026-12-08T10:10:00Z"), Outcome.PARTIAL));
        assertThat(partialResult.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ?",
                Integer.class, announcementId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);

        Notice completeWithoutSchedule = new Notice(
                partialWithoutSchedule.key(),
                partialWithoutSchedule.title(),
                partialWithoutSchedule.region(),
                partialWithoutSchedule.noticeDate(),
                partialWithoutSchedule.officialUrl(),
                partialWithoutSchedule.sourceAddress(),
                partialWithoutSchedule.housingClassification(),
                partialWithoutSchedule.housingAreaCodes(),
                partialWithoutSchedule.models(),
                List.of(),
                List.of());
        SyncResult completeResult = importService.apply(completeBatch(
                completeWithoutSchedule, Instant.parse("2026-12-08T10:20:00Z")));

        assertThat(completeResult.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_schedule where announcement_id = ?",
                Integer.class, announcementId))
                .isZero();
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(3L);
    }

    /** 일부 수집에 시작일만 있으면, 새 시작일과 옛 종료일을 섞지 않고 기존 기간을 유지하는지 확인합니다. */
    @Test
    void preservesExistingSchedulePairOnPartialIncompletePeriod() {
        clearAnnouncementTables();
        ScheduleSlot scheduleA = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 59, List.of(scheduleA)),
                Instant.parse("2026-12-08T10:30:00Z")));
        Long announcementId = announcementId();
        Long scheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");

        Notice partialIncomplete = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래 기간 불완전",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/"
                        + "%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L, 59, munraeSourceCounts())),
                List.of(new ScheduleSlot(
                        "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 25), null)),
                List.of());
        SyncResult result = importService.apply(batchWithNotices(
                List.of(partialIncomplete), Instant.parse("2026-12-08T10:40:00Z"), Outcome.PARTIAL));

        assertThat(result.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where id = ?", LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(jdbc.queryForObject(
                "select ends_on from announcement_schedule where id = ?", LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
    }

    /** 일부 수집에 시작·종료일 항목이 아예 없어도 기존 일정을 삭제하지 않는지 확인합니다. */
    @Test
    void preservesScheduleWhenPartialOmitsDateKeys() {
        clearAnnouncementTables();
        ScheduleSlot scheduleA = new ScheduleSlot(
                "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24));
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 59, List.of(scheduleA)),
                Instant.parse("2026-12-08T08:57:00Z")));
        Long announcementId = announcementId();
        Long scheduleAId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL");

        Notice withoutSchedule = munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 59, List.of());
        // 제목을 바꿔 지문이 달라지게 함(개정 경로에서 syncSchedules 실행).
        withoutSchedule = new Notice(
                withoutSchedule.key(),
                withoutSchedule.title() + " PARTIAL",
                withoutSchedule.region(),
                withoutSchedule.noticeDate(),
                withoutSchedule.officialUrl(),
                withoutSchedule.sourceAddress(),
                withoutSchedule.housingClassification(),
                withoutSchedule.housingAreaCodes(),
                withoutSchedule.models(),
                List.of(),
                List.of());
        importService.apply(batchWithNotices(
                List.of(withoutSchedule), Instant.parse("2026-12-08T08:58:00Z"), Outcome.PARTIAL));

        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "GENERAL_RANK1_LOCAL"))
                .isEqualTo(scheduleAId);
    }

    /** 신생아 공급 0세대가 확정된 공고를 정정해도 0(확정)과 공급·주택형 ID가 유지되는지 확인합니다. */
    @Test
    void preservesExistingNewbornExplicitZeroOnCorrection() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T09:00:00Z")));
        Long announcementId = announcementId();
        Long newbornSupplyId = supplyId(announcementId, "NEWBORN");
        Long modelId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_key = ?",
                Long.class, announcementId, "01");
        assertThat(jdbc.queryForObject(
                """
                        select household_count from housing_model_supply
                        where announcement_id = ? and supply_id = ? and housing_model_id = ?
                        """,
                Integer.class, announcementId, newbornSupplyId, modelId))
                .isEqualTo(11);

        Map<String, Integer> correctedCounts = munraeSourceCounts();
        correctedCounts.put("NWBB_HSHLDCO", 0);
        Notice corrected = munraeNotice(LocalDate.of(2026, 11, 24), correctedCounts, 48, List.of(
                new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))));
        importService.apply(completeBatch(corrected, Instant.parse("2026-12-08T09:10:00Z")));

        assertThat(supplyId(announcementId, "NEWBORN")).isEqualTo(newbornSupplyId);
        assertThat(jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_key = ?",
                Long.class, announcementId, "01"))
                .isEqualTo(modelId);
        assertThat(jdbc.queryForObject(
                """
                        select household_count from housing_model_supply
                        where announcement_id = ? and supply_id = ? and housing_model_id = ?
                        """,
                Integer.class, announcementId, newbornSupplyId, modelId))
                .isEqualTo(0);
        assertThat(jdbc.queryForObject(
                """
                        select status from housing_model_supply
                        where announcement_id = ? and supply_id = ? and housing_model_id = ?
                        """,
                String.class, announcementId, newbornSupplyId, modelId))
                .isEqualTo("CONFIRMED");
    }

    /** 처음부터 신생아 세대수가 0이면 신생아 공급을 만들지 않는지 확인합니다. */
    @Test
    void doesNotRegisterNewbornWhenInitialCountIsZero() {
        clearAnnouncementTables();
        Map<String, Integer> counts = munraeSourceCounts();
        counts.put("NWBB_HSHLDCO", 0);
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), counts, 48, List.of(
                        new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24)))),
                Instant.parse("2026-12-08T09:20:00Z")));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement_supply where announcement_id = ? and type = ?",
                Integer.class, announcementId, "NEWBORN"))
                .isZero();
    }

    /** 신생아 값이 비었거나 빠졌거나 합계가 안 맞으면 "0세대 확정"으로 바꾸지 않는지 확인합니다. */
    @Test
    void doesNotConfirmExistingNewbornForNullMissingOrSumMismatch() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T09:30:00Z")));
        Long announcementId = announcementId();
        Long newbornSupplyId = supplyId(announcementId, "NEWBORN");

        Map<String, Integer> nullCounts = munraeSourceCounts();
        nullCounts.put("NWBB_HSHLDCO", null);
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), nullCounts, 48, List.of(
                        new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24)))),
                Instant.parse("2026-12-08T09:31:00Z")));
        assertThat(jdbc.queryForObject(
                "select status from housing_model_supply where announcement_id = ? and supply_id = ?",
                String.class, announcementId, newbornSupplyId))
                .isEqualTo("SOURCE_EMPTY");
        assertThat(jdbc.queryForObject(
                "select household_count from housing_model_supply where announcement_id = ? and supply_id = ?",
                Integer.class, announcementId, newbornSupplyId))
                .isNull();

        Map<String, Integer> missingCounts = munraeSourceCounts();
        missingCounts.remove("NWBB_HSHLDCO");
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), missingCounts, 48, List.of(
                        new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24)))),
                Instant.parse("2026-12-08T09:32:00Z")));
        assertThat(jdbc.queryForObject(
                "select status from housing_model_supply where announcement_id = ? and supply_id = ?",
                String.class, announcementId, newbornSupplyId))
                .isEqualTo("UNVERIFIED_MAPPING");

        Map<String, Integer> mismatchCounts = munraeSourceCounts();
        mismatchCounts.put("NWBB_HSHLDCO", 0);
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 24), mismatchCounts, 59, List.of(
                        new ScheduleSlot("PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                                LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24)))),
                Instant.parse("2026-12-08T09:33:00Z")));
        assertThat(jdbc.queryForObject(
                "select status from housing_model_supply where announcement_id = ? and supply_id = ?",
                String.class, announcementId, newbornSupplyId))
                .isEqualTo("UNVERIFIED_MAPPING");
        assertThat(jdbc.queryForObject(
                "select household_count from housing_model_supply where announcement_id = ? and supply_id = ?",
                Integer.class, announcementId, newbornSupplyId))
                .isNull();
    }

    /** 수집이 중간에 끊겼거나 중복·범위 밖 데이터가 있으면, 안 보이는 공고를 "누락"으로 바꾸지 않는지 확인합니다(S06). */
    @Test
    void incompleteEvidenceKeepsExistingState() {
        // Given: initial 배치를 적용해 둔다. 이어서 적용할 배치는 모두 공고 목록에서 문래 공고를 뺀다.
        clearAnnouncementTables();
        Instant initialAt = Instant.parse("2026-12-08T00:00:00Z");
        importService.apply(completeBatch(munraeNotice(), initialAt));
        Long announcementId = announcementId();
        OffsetDateTime lastSeenAt = jdbc.queryForObject(
                "select last_seen_at from announcement where id = ?", OffsetDateTime.class, announcementId);
        String fingerprint = jdbc.queryForObject(
                "select notice_fingerprint from announcement where id = ?", String.class, announcementId);

        AnnouncementBatch partialFailure = emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T04:00:00Z"),
                new Evidence(Outcome.PARTIAL, 0, 0, 1, "matchCount",
                        List.of(new PageEvidence(1, 0, false))));
        AnnouncementBatch duplicatePages = emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T04:10:00Z"),
                new Evidence(Outcome.PARTIAL, 2, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 2, true))));
        AnnouncementBatch outsideScope = emptyAnnouncementsBatch(
                new Scope("청약홈-문래-범위밖", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), Set.of("서울")),
                Instant.parse("2026-12-08T04:20:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true))));

        // When
        SyncResult partialResult = importService.apply(partialFailure);
        SyncResult duplicateResult = importService.apply(duplicatePages);
        SyncResult outsideResult = importService.apply(outsideScope);

        // Then: ACTIVE·revision·last_seen·일정 유지, missing 0
        assertThat(partialResult.missing()).isZero();
        assertThat(duplicateResult.missing()).isZero();
        assertThat(outsideResult.missing()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select last_seen_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isEqualTo(lastSeenAt);
        assertThat(jdbc.queryForObject(
                "select notice_fingerprint from announcement where id = ?", String.class, announcementId))
                .isEqualTo(fingerprint);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where announcement_id = ? and event_key = ?",
                LocalDate.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL"))
                .isEqualTo(LocalDate.of(2026, 11, 24));
        assertThat(jdbc.queryForObject("select count(*) from announcement", Integer.class)).isEqualTo(1);
    }

    /** 기존 공고가 있는 범위에서 정상 응답으로 0건이 오면 누락으로 확정하지 않고 상태를 유지하는지 확인합니다(#418). */
    @Test
    void emptyCompleteResponseKeepsExistingNoticeActive() {
        // Given: 범위 안에 ACTIVE 공고가 있다.
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));

        // When: 페이지는 성공했지만 기대 건수와 받은 건수가 모두 0이다.
        var result = importService.applyWithEvidence(zeroRowBatch(Instant.parse("2026-12-08T05:00:00Z")));

        // Then: 상태·revision이 그대로이고, 실행 기록은 COMPLETE로 남지 않는다.
        assertThat(result.counts()).isEqualTo(new SyncResult(0, 0, 0, 0, 0));
        assertThat(result.outcome()).isEqualTo(Outcome.PARTIAL);
        assertStoredState(announcementId(), "ACTIVE", 1L);
        assertThat(jdbc.queryForObject(
                "select outcome from announcement_import_batch where id = ?", String.class, result.importBatchId()))
                .isEqualTo("PARTIAL");

        // 다음 정상 수집에서는 변경 없는 공고로 이어진다.
        assertThat(importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T06:00:00Z"))))
                .isEqualTo(new SyncResult(0, 0, 1, 0, 0));
    }

    /** 범위 안에 공고가 없으면 0건 응답은 정상 수집으로 끝나는지 확인합니다(#418). */
    @Test
    void emptyCompleteResponseWithoutStoredNoticeStaysComplete() {
        clearAnnouncementTables();

        var result = importService.applyWithEvidence(zeroRowBatch(Instant.parse("2026-12-08T05:00:00Z")));

        assertThat(result.outcome()).isEqualTo(Outcome.COMPLETE);
        assertThat(result.counts()).isEqualTo(new SyncResult(0, 0, 0, 0, 0));
    }

    /** 지역별 요청 중 서울만 0건이어도 서울의 기존 공고를 누락 처리하지 않는지 확인합니다(#418). */
    @Test
    void emptyResponseForOneRequestedRegionKeepsThatRegionActive() throws Exception {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long munraeId = announcementId();
        var row = new tools.jackson.databind.ObjectMapper().readTree("""
                {"HOUSE_MANAGE_NO":"2026000777","PBLANC_NO":"2026000777","HOUSE_NM":"경기 공고",
                 "SUBSCRPT_AREA_CODE_NM":"경기","RCRIT_PBLANC_DE":"2026-11-13","HOUSE_DTL_SECD":"01",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail","HSSPLY_ADRES":"경기도 수원시"}""");
        var client = org.mockito.Mockito.mock(kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.class);
        var emptyPage = new kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage(
                1, true, 0, List.of());
        org.mockito.Mockito.when(client.fetchAnnouncements(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("서울"), org.mockito.ArgumentMatchers.eq(1))).thenReturn(emptyPage);
        org.mockito.Mockito.when(client.fetchAnnouncements(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("경기"), org.mockito.ArgumentMatchers.eq(1)))
                .thenReturn(new kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage(
                        1, true, 1, List.of(row)));
        org.mockito.Mockito.when(client.fetchModels("2026000777", "2026000777", 1)).thenReturn(emptyPage);
        var job = new AnnouncementSyncJob(client, cheongyakHomeMapper, importService,
                java.time.Clock.fixed(Instant.parse("2026-12-08T01:00:00Z"), java.time.ZoneOffset.UTC));

        var result = job.syncWithEvidence(new Scope("청약홈-서울경기", LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 12, 1), Set.of("서울", "경기")), List.of());

        assertThat(result.counts().inserted()).isEqualTo(1);
        assertThat(result.counts().missing()).isZero();
        assertThat(result.outcome()).isEqualTo(Outcome.PARTIAL);
        assertStoredState(munraeId, "ACTIVE", 1L);
    }

    /** 수집 실패를 "공고가 사라짐"으로 처리하지 않는지 확인합니다. */
    @Test
    void failedOutcomeKeepsExistingState() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();

        SyncResult result = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T04:30:00Z"),
                new Evidence(Outcome.FAILED, 0, 0, null, null,
                        List.of(new PageEvidence(1, 0, false)))));

        assertThat(result.missing()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
    }

    /** 서울만 조회한 수집에서 다른 지역 공고를 누락으로 바꾸지 않는지 확인합니다. */
    @Test
    void regionFilterMismatchKeepsActiveNotice() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();

        SyncResult result = importService.apply(emptyAnnouncementsBatch(
                new Scope("청약홈-경기만", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("경기")),
                Instant.parse("2026-12-08T04:40:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        assertThat(result.missing()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
    }

    /** 이미 누락 상태인 공고가 다음 수집에서도 없을 때 revision을 또 올리지 않는지 확인합니다. */
    @Test
    void alreadyMissingNoticeIsNotRevisedAgain() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();
        importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T05:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        SyncResult secondMissing = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T05:05:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        assertThat(secondMissing.missing()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
    }

    /** 취소 확정 공고가 원천에서 빠져도 "누락"으로 되돌리지 않는지 확인합니다. */
    @Test
    void canceledNoticeIsNotMarkedMissingOnCompleteImport() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Notice notice = munraeNotice();
        importService.apply(batchWithCancellations(
                notice,
                Instant.parse("2026-12-08T06:10:00Z"),
                List.of(new Cancellation(
                        new SourceKey("2026000560", "2026000560"),
                        "https://example.org/fixtures/cancellation",
                        LocalDate.of(2026, 12, 8),
                        Instant.parse("2026-12-08T15:00:00Z"),
                        true))));
        Long announcementId = announcementId();
        long revisionAfterCancel = jdbc.queryForObject(
                "select revision from announcement where id = ?", Long.class, announcementId);

        SyncResult result = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T07:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        assertThat(result.missing()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(revisionAfterCancel);
    }

    /** 누락 상태 공고는 목록에 다시 나타나지 않아도 공식 전체 취소 근거만으로 취소 확정되는지 확인합니다. */
    @Test
    void cancelsMissingNoticeWithoutReappearance() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T05:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("MISSING_UNCONFIRMED");

        SyncResult result = importService.apply(new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                Instant.parse("2026-12-08T06:10:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true))),
                List.of(),
                List.of(new Cancellation(
                        new SourceKey("2026000560", "2026000560"),
                        "https://example.org/fixtures/cancellation",
                        LocalDate.of(2026, 12, 8),
                        Instant.parse("2026-12-08T15:00:00Z"),
                        true))));

        assertThat(result.missing()).isZero();
        assertThat(result.canceled()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(3L);
    }

    /** 전체 수집에서 빠지면 "누락(미확인)", 다시 나타나면 정상으로 돌아오는지 확인합니다(S06). */
    @Test
    void completeImportMarksMissingAndRestoresOnReappearance() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();
        Long scheduleId = jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL");
        String fingerprint = jdbc.queryForObject(
                "select notice_fingerprint from announcement where id = ?", String.class, announcementId);

        SyncResult missingResult = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T05:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));
        assertThat(missingResult).isEqualTo(new SyncResult(0, 0, 0, 1, 0));
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select notice_fingerprint from announcement where id = ?", String.class, announcementId))
                .isEqualTo(fingerprint);

        SyncResult reappearsResult = importService.apply(completeBatch(
                munraeNotice(), Instant.parse("2026-12-08T05:10:00Z")));
        assertThat(reappearsResult.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(3L);

        SyncResult correctionResult = importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 25)), Instant.parse("2026-12-08T05:20:00Z")));
        assertThat(correctionResult).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(4L);
        assertThat(jdbc.queryForObject(
                "select starts_on from announcement_schedule where id = ?", LocalDate.class, scheduleId))
                .isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(jdbc.queryForObject(
                "select id from announcement_schedule where announcement_id = ? and event_key = ?",
                Long.class, announcementId, "PRIORITY_1_RECEIPT:LOCAL"))
                .isEqualTo(scheduleId);

        assertThat(announcementId()).isEqualTo(announcementId);
    }

    /** 부분 취소로는 상태가 바뀌지 않고, 검토된 전체 취소만 "취소 확정"이 되는지 확인합니다(S06). */
    @Test
    void onlyReviewedEntireCancellationChangesNoticeState() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T05:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T05:10:00Z")));
        importService.apply(completeBatch(
                munraeNotice(LocalDate.of(2026, 11, 25)), Instant.parse("2026-12-08T05:20:00Z")));
        Long announcementId = announcementId();
        Notice corrected = munraeNotice(LocalDate.of(2026, 11, 25));

        Cancellation partialCancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/partial-cancellation",
                LocalDate.of(2026, 12, 7),
                Instant.parse("2026-12-07T15:00:00Z"),
                false);
        Cancellation officialCancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);

        SyncResult partialResult = importService.apply(batchWithCancellations(
                corrected, Instant.parse("2026-12-08T06:00:00Z"), List.of(partialCancellation)));
        assertThat(partialResult.canceled()).isZero();
        assertThat(partialResult.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(4L);

        SyncResult officialResult = importService.apply(batchWithCancellations(
                corrected, Instant.parse("2026-12-08T06:10:00Z"), List.of(officialCancellation)));
        assertThat(officialResult.canceled()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(5L);
        var json = JsonMapper.builder().build();
        var evidence = json.readTree(jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, announcementId));
        assertThat(evidence.get("key").get("houseManageNo").asString()).isEqualTo("2026000560");
        assertThat(evidence.get("key").get("noticeNo").asString()).isEqualTo("2026000560");
        assertThat(evidence.get("officialUrl").asString()).isEqualTo("https://example.org/fixtures/cancellation");
        assertThat(evidence.get("publishedOn").asString()).isEqualTo("2026-12-08");
        assertThat(evidence.get("verifiedAt").asString()).isEqualTo("2026-12-08T15:00:00Z");
        assertThat(evidence.get("entireNotice").asBoolean()).isTrue();

        SyncResult reappearsAfterCancel = importService.apply(completeBatch(
                corrected, Instant.parse("2026-12-08T06:20:00Z")));
        assertThat(reappearsAfterCancel.unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(5L);

        assertThat(queryService.getAnnouncement(announcementId).cancellationNoticeUrl())
                .isEqualTo("https://example.org/fixtures/cancellation");
    }

    /** DB 저장 실패가 있었던 수집은 "일부"로 낮추고, 빠진 기존 공고를 누락 처리하지 않는지 확인합니다(#65). */
    @Test
    void saveFailurePartialDoesNotMarkExistingNoticeMissing() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();

        Notice invalidRegion = new Notice(
                new SourceKey("2026999999", "2026999999"),
                "부산 오류 공고",
                "부산",
                LocalDate.of(2026, 11, 13),
                "https://example.org/busan",
                "부산광역시",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());

        SyncResult result = importService.apply(batchWithNotices(
                List.of(invalidRegion), Instant.parse("2026-12-08T08:00:00Z"), Outcome.COMPLETE));

        assertThat(result.missing()).isZero();
        assertThat(jdbc.queryForObject("select outcome from announcement_import_batch order by id desc limit 1",
                String.class))
                .isEqualTo("PARTIAL");
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
    }

    /** 같은 범위의 두 공고 중 이번에 안 온 공고만 누락 처리하는지 확인합니다. */
    @Test
    void marksOnlyAbsentSiblingMissingOnCompleteImport() {
        clearAnnouncementTables();
        Notice sibling = new Notice(
                new SourceKey("2026000999", "2026000999"),
                "형제 공고",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/sibling",
                "서울특별시 영등포구",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());
        importService.apply(batchWithNotices(
                List.of(munraeNotice(), sibling), Instant.parse("2026-12-08T00:00:00Z"), Outcome.COMPLETE));
        Long munraeId = announcementId();
        Long siblingId = jdbc.queryForObject(
                "select id from announcement where house_manage_no = ?", Long.class, "2026000999");

        SyncResult result = importService.apply(completeBatch(
                sibling, Instant.parse("2026-12-08T09:00:00Z")));

        assertThat(result.missing()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, munraeId))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, siblingId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, munraeId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, siblingId))
                .isEqualTo(1L);
    }

    /** 잘못된 취소 URL 하나 때문에 뒤의 정상 취소까지 처리되지 않는 오류를 예방합니다. */
    @Test
    void invalidCancellationUrlDoesNotBlockFollowingCancellation() {
        clearAnnouncementTables();
        Notice noticeA = munraeNotice();
        Notice noticeB = siblingNotice();
        importService.apply(batchWithNotices(
                List.of(noticeA, noticeB), Instant.parse("2026-12-08T00:00:00Z"), Outcome.COMPLETE));
        Long idA = announcementId();
        Long idB = jdbc.queryForObject(
                "select id from announcement where house_manage_no = ?", Long.class, "2026000999");

        SyncResult result = importService.apply(new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                Instant.parse("2026-12-08T11:00:00Z"),
                new Evidence(Outcome.COMPLETE, 2, 2, 2, "matchCount",
                        List.of(new PageEvidence(1, 2, true))),
                List.of(noticeA, noticeB),
                List.of(
                        new Cancellation(
                                new SourceKey("2026000560", "2026000560"),
                                "ftp://example.org/a",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:00:00Z"),
                                true),
                        new Cancellation(
                                new SourceKey("2026000560", "2026000560"),
                                "https://",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:01:00Z"),
                                true),
                        new Cancellation(
                                new SourceKey("2026000560", "2026000560"),
                                "https://example.org/bad path",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:02:00Z"),
                                true),
                        new Cancellation(
                                new SourceKey("2026000999", "2026000999"),
                                "HTTPS://example.org/fixtures/cancellation-b",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:03:00Z"),
                                true))));

        assertThat(result.canceled()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, idA))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, idA))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select cancellation_evidence from announcement where id = ?", String.class, idA))
                .isNull();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, idB))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, idB))
                .isEqualTo(2L);
        assertThat(queryService.getAnnouncement(idB).cancellationNoticeUrl())
                .isEqualTo("HTTPS://example.org/fixtures/cancellation-b");
    }

    /** 늦게 처리된 옛 배치가 그 이후에 확인된 공고를 누락 처리하지 않는지 확인합니다. */
    @Test
    void delayedCompleteBatchDoesNotMarkNewerNoticeMissing() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T10:00:00Z")));
        Long announcementId = announcementId();

        SyncResult result = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T09:50:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        assertThat(result.missing()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select last_seen_at from announcement where id = ?", OffsetDateTime.class, announcementId))
                .isEqualTo(OffsetDateTime.parse("2026-12-08T10:00:00Z"));
    }

    /** 공식 취소는 늦게 도착해도 적용되는지 확인합니다. 누락 판정과 달리 시각 비교로 버리지 않습니다. */
    @Test
    void delayedCancellationStillAppliesAfterNewerSighting() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T10:00:00Z")));
        Long announcementId = announcementId();
        Notice notice = munraeNotice();

        SyncResult result = importService.apply(batchWithCancellations(
                notice,
                Instant.parse("2026-12-08T09:50:00Z"),
                List.of(new Cancellation(
                        new SourceKey("2026000560", "2026000560"),
                        "https://example.org/fixtures/cancellation",
                        LocalDate.of(2026, 12, 8),
                        Instant.parse("2026-12-08T09:40:00Z"),
                        true))));

        assertThat(result.canceled()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);
    }

    /** 취소된 공고의 내용이 바뀌어 다시 와도 취소 상태는 유지하고 revision만 올리는지 확인합니다. */
    @Test
    void canceledNoticeContentChangeKeepsCanceledAndRevises() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        importService.apply(batchWithCancellations(
                munraeNotice(),
                Instant.parse("2026-12-08T06:10:00Z"),
                List.of(new Cancellation(
                        new SourceKey("2026000560", "2026000560"),
                        "https://example.org/fixtures/cancellation",
                        LocalDate.of(2026, 12, 8),
                        Instant.parse("2026-12-08T15:00:00Z"),
                        true))));
        Long announcementId = announcementId();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(2L);

        Notice retitled = new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래(정정)",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/"
                        + "%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L,
                        59, munraeSourceCounts())),
                List.of(new ScheduleSlot(
                        "PRIORITY_1_RECEIPT:LOCAL",
                        "GENERAL",
                        "PRIORITY_1_RECEIPT",
                        "LOCAL",
                        LocalDate.of(2026, 11, 24),
                        LocalDate.of(2026, 11, 24))),
                List.of());

        SyncResult result = importService.apply(completeBatch(
                retitled, Instant.parse("2026-12-08T07:00:00Z")));

        assertThat(result.revised()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(3L);
        assertThat(jdbc.queryForObject(
                "select title from announcement where id = ?", String.class, announcementId))
                .isEqualTo("해링턴 플레이스 문래(정정)");
        assertThat(queryService.getAnnouncement(announcementId).cancellationNoticeUrl())
                .isEqualTo("https://example.org/fixtures/cancellation");
    }

    /** 조회 기간의 첫날·마지막 날 공고는 누락 판정 대상이고, 하루 벗어난 공고는 아닌지 확인합니다. */
    @Test
    void markMissingUsesInclusiveScopeDateBoundaries() {
        clearAnnouncementTables();
        Notice onFrom = new Notice(
                new SourceKey("2026000101", "2026000101"),
                "시작일 공고",
                "SEOUL",
                LocalDate.of(2026, 11, 1),
                "https://example.org/from",
                "서울특별시",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());
        Notice onTo = new Notice(
                new SourceKey("2026000102", "2026000102"),
                "종료일 공고",
                "SEOUL",
                LocalDate.of(2026, 12, 1),
                "https://example.org/to",
                "서울특별시",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());
        Notice outside = new Notice(
                new SourceKey("2026000103", "2026000103"),
                "범위밖 공고",
                "SEOUL",
                LocalDate.of(2026, 12, 2),
                "https://example.org/out",
                "서울특별시",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());
        importService.apply(batchWithNotices(
                List.of(onFrom, onTo, outside), Instant.parse("2026-12-08T00:00:00Z"), Outcome.COMPLETE));

        // outside는 기본 Scope(11-01~12-01) 밖이라 첫 COMPLETE에도 누락되지 않음. 빈 COMPLETE로 onFrom·onTo만 누락.
        SyncResult result = importService.apply(emptyAnnouncementsBatch(
                defaultScope(),
                Instant.parse("2026-12-08T12:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        assertThat(result.missing()).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where house_manage_no = ?",
                String.class, "2026000101"))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where house_manage_no = ?",
                String.class, "2026000102"))
                .isEqualTo("MISSING_UNCONFIRMED");
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where house_manage_no = ?",
                String.class, "2026000103"))
                .isEqualTo("ACTIVE");
    }

    /** 지역 조건 없이 수집했으면 모든 지역의 공고를 누락 판정 대상으로 삼는지 확인합니다. */
    @Test
    void emptyRegionScopeMarksMissingRegardlessOfRegion() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();

        SyncResult result = importService.apply(emptyAnnouncementsBatch(
                new Scope("청약홈-전국", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of()),
                Instant.parse("2026-12-08T12:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true)))));

        assertThat(result.missing()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("MISSING_UNCONFIRMED");
    }

    /** 근거가 부족한 취소나 부분 취소는 저장 단계에서도 공고 상태를 바꾸지 않는지 확인합니다. */
    @Test
    void incompleteCancellationEvidenceKeepsActiveOnApply() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        Long announcementId = announcementId();
        Notice notice = munraeNotice();

        SyncResult result = importService.apply(batchWithCancellations(
                notice,
                Instant.parse("2026-12-08T10:00:00Z"),
                List.of(
                        new Cancellation(
                                new SourceKey("2026000560", "2026000560"),
                                "https://example.org/fixtures/partial-cancellation",
                                LocalDate.of(2026, 12, 7),
                                Instant.parse("2026-12-07T15:00:00Z"),
                                false),
                        new Cancellation(
                                new SourceKey("2026000560", "2026000560"),
                                "https://example.org/fixtures/cancellation",
                                LocalDate.of(2026, 12, 8),
                                null,
                                true),
                        new Cancellation(
                                new SourceKey("  ", "2026000560"),
                                "https://example.org/fixtures/cancellation",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:00:00Z"),
                                true))));

        assertThat(result.canceled()).isZero();
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, announcementId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select cancellation_evidence from announcement where id = ?", String.class, announcementId))
                .isNull();
    }

    /** 청약홈 응답의 규제지역 값이 저장되어 단건·후보 자격 분석 입력까지 전달되고, 재수집해도 그대로인지 확인합니다(#330). */
    @Test
    void deliversRegulatedAreaFromSourceJsonToEligibilitySource() {
        clearAnnouncementTables();
        JsonMapper json = JsonMapper.builder().build();
        JsonNode row = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "규제지역 확인용 공고",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "HOUSE_DTL_SECD": "01",
                  "SPECLT_RDN_EARTH_AT": "Y",
                  "MDAT_TRGET_AREA_SECD": "N"
                }
                """);
        JsonNode model = json.readTree("""
                {"MODEL_NO": "01", "HOUSE_TY": "084.9409A", "LTTOT_TOP_AMOUNT": "182700", "SUPLY_HSHLDCO": 51}
                """);
        Notice mapped = cheongyakHomeMapper.toNotice(row, List.of(model));

        importService.apply(completeBatch(mapped, Instant.parse("2026-12-08T00:00:00Z")));
        SyncResult repeated = importService.apply(completeBatch(mapped, Instant.parse("2026-12-08T01:00:00Z")));

        assertThat(repeated).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        assertStoredRegulation("Y", "N", 1L);
        assertDeliveredRegulation(RegulationStatus.REGULATED, RegulationStatus.NOT_REGULATED);
    }

    /** 이미 저장된 공고에 규제 값이 처음 채워질 때는 값만 저장하고 revision·수정 시각을 올리지 않는지 확인합니다(#330). */
    @Test
    void firstRegulatedAreaFillKeepsRevision() {
        clearAnnouncementTables();
        importService.apply(completeBatch(munraeNotice(), Instant.parse("2026-12-08T00:00:00Z")));
        assertStoredRegulation(null, null, 1L);
        assertDeliveredRegulation(RegulationStatus.UNKNOWN, RegulationStatus.UNKNOWN);

        SyncResult filled = importService.apply(completeBatch(regulated("Y", "Y"), Instant.parse("2026-12-08T01:00:00Z")));

        assertThat(filled).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        assertStoredRegulation("Y", "Y", 1L);
        assertThat(jdbc.queryForObject("select updated_at from announcement where id = ?",
                OffsetDateTime.class, announcementId())).isEqualTo(OffsetDateTime.parse("2026-12-08T00:00:00Z"));
        assertDeliveredRegulation(RegulationStatus.REGULATED, RegulationStatus.REGULATED);
    }

    /** 저장된 규제 값이 다른 값으로 바뀌면 지문은 그대로 두고 revision과 수정 시각을 한 번만 올리는지 확인합니다(#330). */
    @Test
    void changedRegulatedAreaRevisesOnce() {
        clearAnnouncementTables();
        importService.apply(completeBatch(regulated("Y", "Y"), Instant.parse("2026-12-08T00:00:00Z")));
        String fingerprint = jdbc.queryForObject("select notice_fingerprint from announcement", String.class);

        SyncResult changed = importService.apply(completeBatch(regulated("N", "Y"), Instant.parse("2026-12-08T01:00:00Z")));
        SyncResult repeated = importService.apply(completeBatch(regulated("N", "Y"), Instant.parse("2026-12-08T02:00:00Z")));

        assertThat(changed).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertThat(repeated).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        assertStoredRegulation("N", "Y", 2L);
        assertThat(jdbc.queryForObject("select updated_at from announcement", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.parse("2026-12-08T01:00:00Z"));
        assertThat(jdbc.queryForObject("select notice_fingerprint from announcement", String.class))
                .isEqualTo(fingerprint);
        assertDeliveredRegulation(RegulationStatus.NOT_REGULATED, RegulationStatus.REGULATED);
    }

    /** 명세에 없는 코드로 바뀌면 옛 판단을 유지하거나 "규제 아님"으로 바꾸지 않고 UNKNOWN으로 전달하는지 확인합니다(#330). */
    @Test
    void unknownRegulatedAreaCodeIsDeliveredAsUnknown() {
        clearAnnouncementTables();
        importService.apply(completeBatch(regulated("Y", "Y"), Instant.parse("2026-12-08T00:00:00Z")));

        importService.apply(completeBatch(regulated("Y", "S"), Instant.parse("2026-12-08T01:00:00Z")));

        assertStoredRegulation("Y", "S", 2L);
        assertDeliveredRegulation(RegulationStatus.REGULATED, RegulationStatus.UNKNOWN);
    }

    /** 규제 값이 빠진 응답은 수집 결과와 관계없이 저장된 값을 지우지 않고, 온 값만 반영하는지 확인합니다(#330). */
    @ParameterizedTest
    @EnumSource(Outcome.class)
    void missingRegulatedAreaKeepsStoredValues(Outcome outcome) {
        clearAnnouncementTables();
        importService.apply(completeBatch(regulated("Y", "Y"), Instant.parse("2026-12-08T00:00:00Z")));

        SyncResult allMissing = importService.apply(batchWithNotices(
                List.of(munraeNotice()), Instant.parse("2026-12-08T01:00:00Z"), outcome));
        assertThat(allMissing.unchanged()).isEqualTo(1);
        assertStoredRegulation("Y", "Y", 1L);

        importService.apply(batchWithNotices(
                List.of(regulated(null, "N")), Instant.parse("2026-12-08T02:00:00Z"), outcome));
        assertStoredRegulation("Y", "N", 2L);
    }

    /** 지역명 정규화·특별공급 보류 사유 추가로 공고를 다시 만드는 경로에서도 규제 값이 사라지지 않는지 확인합니다(#330). */
    @ParameterizedTest
    @EnumSource(Outcome.class)
    void regulatedAreaSurvivesNoticeRebuild(Outcome outcome) {
        clearAnnouncementTables();
        Notice base = munraeNotice(LocalDate.of(2026, 11, 24), munraeSourceCounts(), 60, List.of());
        Notice notice = new Notice(base.key(), base.title(), "서울", base.noticeDate(), base.officialUrl(),
                base.sourceAddress(), base.housingClassification(), base.housingAreaCodes(), base.models(),
                base.schedules(), base.missingFields(), base.recruitment(), base.complexes(), new RegulatedArea("Y", "N"));

        importService.apply(completeBatch(base, Instant.parse("2026-12-08T00:00:00Z")));
        SyncResult filled = importService.apply(batchWithNotices(
                List.of(notice), Instant.parse("2026-12-08T01:00:00Z"), outcome));

        assertThat(filled.unchanged()).isEqualTo(1);
        assertStoredRegulation("Y", "N", 1L);
    }

    /** 다른 내용 정정과 규제 값 변경이 함께 와도 revision은 한 번만 오르는지 확인합니다(#330). */
    @Test
    void contentAndRegulatedAreaChangeTogetherReviseOnce() {
        clearAnnouncementTables();
        importService.apply(completeBatch(regulated("Y", "Y"), Instant.parse("2026-12-08T00:00:00Z")));

        importService.apply(completeBatch(withRegulatedArea(munraeNotice(LocalDate.of(2026, 11, 26)), "N", "N"),
                Instant.parse("2026-12-08T01:00:00Z")));

        assertStoredRegulation("N", "N", 2L);
    }

    /** 늦게 도착한 과거 배치가 규제 값을 덮거나 채우지 않는지, 누락 처리 뒤에도 같은지 확인합니다(#249, #330). */
    @Test
    void staleBatchDoesNotTouchRegulatedArea() {
        clearAnnouncementTables();
        importService.apply(completeBatch(regulated("Y", null), Instant.parse("2026-12-08T02:00:00Z")));

        importService.apply(completeBatch(regulated("N", "N"), Instant.parse("2026-12-08T01:00:00Z")));
        assertStoredRegulation("Y", null, 1L);

        importService.apply(emptyAnnouncementsBatch(defaultScope(), Instant.parse("2026-12-08T05:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true)))));
        importService.apply(completeBatch(regulated("N", "N"), Instant.parse("2026-12-08T03:00:00Z")));
        assertStoredRegulation("Y", null, 2L);
    }

    private static Notice regulated(String speculativeOverheated, String adjustmentArea) {
        return withRegulatedArea(munraeNotice(), speculativeOverheated, adjustmentArea);
    }

    private static Notice withRegulatedArea(Notice notice, String speculativeOverheated, String adjustmentArea) {
        return new Notice(notice.key(), notice.title(), notice.region(), notice.noticeDate(), notice.officialUrl(),
                notice.sourceAddress(), notice.housingClassification(), notice.housingAreaCodes(), notice.models(),
                notice.schedules(), notice.missingFields(), notice.recruitment(), notice.complexes(),
                new RegulatedArea(speculativeOverheated, adjustmentArea));
    }

    private void assertStoredRegulation(String speculativeOverheated, String adjustmentArea, long revision) {
        Map<String, Object> row = jdbc.queryForMap(
                "select speculative_overheated, adjustment_area, revision from announcement where id = ?", announcementId());
        assertThat(row).containsEntry("speculative_overheated", speculativeOverheated)
                .containsEntry("adjustment_area", adjustmentArea).containsEntry("revision", revision);
    }

    /** 단건 조회와 후보 일괄 조회가 같은 규제 정보를 넘기는지 함께 확인합니다. */
    private void assertDeliveredRegulation(RegulationStatus speculativeOverheated, RegulationStatus adjustmentArea) {
        Long id = announcementId();
        var expected = new EligibilitySource.RegulatedArea(speculativeOverheated, adjustmentArea);
        assertThat(queryService.requireEligibilitySource(id, supplyId(id, "GENERAL"), null).regulatedArea())
                .isEqualTo(expected);
        assertThat(queryService.findActiveCandidates(id - 1, 1)).singleElement().satisfies(candidate ->
                assertThat(candidate.eligibilitySources()).isNotEmpty()
                        .allSatisfy(source -> assertThat(source.regulatedArea()).isEqualTo(expected)));
    }

    /** 문래 표본(fixtures/munrae.sql) 공고 1건. 주택형 01과 1순위 해당지역 일정만 넣어, 재수집해도 ID가 유지되는지 볼 때 씁니다. */
    private static Notice munraeNotice() {
        return munraeNotice(LocalDate.of(2026, 11, 24));
    }

    /** 문래 공고에서 1순위 해당지역 일정 날짜만 바꾼 것. 날짜가 정정돼도 일정 ID가 유지되는지 볼 때 씁니다. */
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
        return munraeNotice(priority1LocalOn, counts, 59, schedules);
    }

    private static Notice munraeNotice(LocalDate priority1LocalOn, Map<String, Integer> counts,
                                       Integer specialHouseholdTotal, List<ScheduleSlot> schedules) {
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
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L,
                        specialHouseholdTotal, counts)),
                schedules,
                List.of());
    }

    /** 문래 주택형 01의 세대수 원본. 신생아 검산에 필요한 항목을 모두 넣었습니다(이관기관 추천 포함). */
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

    private static Map<String, Integer> specialDetailCounts(int firstTime, int newlywed, int multiChild,
                                                            int elderly, int institution, int relocated,
                                                            int newborn) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("LFE_FRST_HSHLDCO", firstTime);
        counts.put("NWWDS_HSHLDCO", newlywed);
        counts.put("MNYCH_HSHLDCO", multiChild);
        counts.put("OLD_PARNTS_SUPORT_HSHLDCO", elderly);
        counts.put("INSTT_RECOMEND_HSHLDCO", institution);
        counts.put("TRANSR_INSTT_ENFSN_HSHLDCO", relocated);
        counts.put("NWBB_HSHLDCO", newborn);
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
     * COMPLETE 증거와 문래 Notice 1건을 담은 배치를 만듦.
     */
    private static AnnouncementBatch completeBatch(Notice notice, Instant observedAt) {
        return batchWithNotices(List.of(notice), observedAt, Outcome.COMPLETE);
    }

    private static AnnouncementBatch batchWithNotices(List<Notice> notices, Instant observedAt, Outcome outcome) {
        int count = notices.size();
        return new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                observedAt,
                new Evidence(outcome, count, count, count, "matchCount",
                        List.of(new PageEvidence(1, count, true))),
                notices,
                List.of());
    }

    private static Notice siblingNotice() {
        return new Notice(
                new SourceKey("2026000999", "2026000999"),
                "형제 공고",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/sibling",
                "서울특별시 영등포구",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_000_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 10))),
                List.of(),
                List.of());
    }

    /** 페이지는 성공했지만 한 행도 받지 못한 배치(#418). */
    private static AnnouncementBatch zeroRowBatch(Instant observedAt) {
        return emptyAnnouncementsBatch(defaultScope(), observedAt,
                new Evidence(Outcome.COMPLETE, 0, 0, 0, "matchCount", List.of(new PageEvidence(1, 0, true))));
    }

    private void assertStoredState(Long id, String status, long revision) {
        assertThat(jdbc.queryForMap("select source_status, revision from announcement where id = ?", id))
                .containsEntry("source_status", status).containsEntry("revision", revision);
    }

    /**
     * 공고 목록은 비우고 증거·범위만 담은 배치. 누락 판정·부분 실패 시나리오에 씀.
     * 누락을 기대하면 증거의 수신 건수를 1 이상으로 둡니다. 0건이면 누락 판정을 보류하기 때문입니다(#418).
     */
    private static AnnouncementBatch emptyAnnouncementsBatch(Scope scope, Instant observedAt, Evidence evidence) {
        return new AnnouncementBatch("CHEONGYAKHOME", scope, observedAt, evidence, List.of(), List.of());
    }

    /** 같은 공고 내용에 취소 근거만 추가한 배치. */
    private static AnnouncementBatch batchWithCancellations(Notice notice, Instant observedAt,
                                                            List<Cancellation> cancellations) {
        return new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                observedAt,
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true))),
                List.of(notice),
                cancellations);
    }

    private static Scope defaultScope() {
        return new Scope("청약홈-문래-s06", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울"));
    }

    /**
     * 문래가 아닌 국민주택·경기 PROVINCE 공고(수원당수지구 B-3블록, 2026000648) 위에서도
     * 재수집 불변 → PROVINCE 일정 정정(가상 변경일) → 전체 취소 확정(가상 URL) 및 재등장 차단이 동작하는지 확인합니다(#239).
     */
    @Test
    void nonMunraeNationalProvinceNoticeSupportsSyntheticCorrectionAndCancellation() {
        clearAnnouncementTables();
        Notice initial = suwonDangsuNotice(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 29));
        Scope gyeonggiScope = new Scope(
                "청약홈-수원당수-239", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("경기"));

        SyncResult first = importService.apply(completeBatch("CHEONGYAKHOME", gyeonggiScope, initial,
                Instant.parse("2026-12-26T00:00:00Z")));
        SyncResult repeat = importService.apply(completeBatch("CHEONGYAKHOME", gyeonggiScope, initial,
                Instant.parse("2026-12-26T01:00:00Z")));
        assertThat(first).isEqualTo(new SyncResult(1, 0, 0, 0, 0));
        assertThat(repeat).isEqualTo(new SyncResult(0, 0, 1, 0, 0));

        Long id = jdbc.queryForObject(
                "select id from announcement where source = 'CHEONGYAKHOME' and house_manage_no = '2026000648'",
                Long.class);
        assertThat(jdbc.queryForObject(
                "select housing_classification from announcement where id = ?", String.class, id))
                .isEqualTo("NATIONAL");
        assertThat(jdbc.queryForList(
                "select event_key from announcement_schedule where announcement_id = ? order by event_key",
                String.class, id))
                .contains("GENERAL_RANK1_PROVINCE");

        // 가상 정정 입력: 1순위 기타경기(PROVINCE) 접수 종료일이 하루 연장된 정정 배치를 적용한다.
        Notice corrected = suwonDangsuNotice(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 30));
        SyncResult revised = importService.apply(completeBatch("CHEONGYAKHOME", gyeonggiScope, corrected,
                Instant.parse("2026-12-26T02:00:00Z")));
        assertThat(revised).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("""
                select ends_on from announcement_schedule
                where announcement_id = ? and event_key = 'GENERAL_RANK1_PROVINCE'""",
                LocalDate.class, id))
                .isEqualTo(LocalDate.of(2026, 12, 30));

        // 가상 전체 취소 입력(실제 전체 취소 공고문 미확보로 example.org 사용): 취소 확정 후 재등장해도 복구되지 않는다.
        Cancellation cancel = new Cancellation(
                new SourceKey("2026000648", "2026000648"),
                "https://example.org/fixtures/synthetic-cancellation/2026000648",
                LocalDate.of(2026, 12, 26),
                Instant.parse("2026-12-26T03:00:00Z"),
                true);
        SyncResult canceled = importService.apply(new AnnouncementBatch(
                "CHEONGYAKHOME", gyeonggiScope, Instant.parse("2026-12-26T03:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(corrected), List.of(cancel)));
        assertThat(canceled).isEqualTo(new SyncResult(0, 0, 1, 0, 1));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id))
                .isEqualTo("CANCELED_CONFIRMED");

        SyncResult afterCancel = importService.apply(completeBatch("CHEONGYAKHOME", gyeonggiScope, corrected,
                Instant.parse("2026-12-26T04:00:00Z")));
        assertThat(afterCancel).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id))
                .isEqualTo("CANCELED_CONFIRMED");
    }

    /**
     * 문래가 아닌 임의공급 공고(고촌센트럴자이 15차, 2026940275) 위에서도
     * 접수일 정정(가상 변경일)과 전체 취소 확정(가상 URL) 및 재등장 차단이 동작하는지 확인합니다(#239).
     */
    @Test
    void nonMunraeOptionalSupplyNoticeSupportsSyntheticCorrectionAndCancellation() {
        clearAnnouncementTables();
        Notice initial = gochonOptionalNotice(LocalDate.of(2026, 12, 23));
        Scope optionalScope = new Scope(
                "청약홈-고촌임의-239", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("경기"));

        SyncResult first = importService.apply(completeBatch("CHEONGYAKHOME_OPTIONAL", optionalScope, initial,
                Instant.parse("2026-12-23T00:00:00Z")));
        assertThat(first).isEqualTo(new SyncResult(1, 0, 0, 0, 0));

        Long id = jdbc.queryForObject("""
                select id from announcement
                where source = 'CHEONGYAKHOME_OPTIONAL' and house_manage_no = '2026940275'""", Long.class);

        // 가상 정정 입력: 1일 접수일이 하루 뒤로 바뀐 배치를 적용한다.
        Notice corrected = gochonOptionalNotice(LocalDate.of(2026, 12, 24));
        SyncResult revised = importService.apply(completeBatch("CHEONGYAKHOME_OPTIONAL", optionalScope, corrected,
                Instant.parse("2026-12-23T01:00:00Z")));
        assertThat(revised).isEqualTo(new SyncResult(0, 1, 0, 0, 0));
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("""
                select starts_on from announcement_schedule
                where announcement_id = ? and event_key = 'RECEIPT'""",
                LocalDate.class, id))
                .isEqualTo(LocalDate.of(2026, 12, 24));

        // 가상 전체 취소 입력: 취소 확정 시 CANCELED_CONFIRMED로 전환되고 재수집 시 유지된다.
        Cancellation cancel = new Cancellation(
                new SourceKey("2026940275", "2026940275"),
                "https://example.org/fixtures/synthetic-cancellation/2026940275",
                LocalDate.of(2026, 12, 23),
                Instant.parse("2026-12-23T02:00:00Z"),
                true);
        SyncResult canceled = importService.apply(new AnnouncementBatch(
                "CHEONGYAKHOME_OPTIONAL", optionalScope, Instant.parse("2026-12-23T02:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(corrected), List.of(cancel)));
        assertThat(canceled).isEqualTo(new SyncResult(0, 0, 1, 0, 1));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id))
                .isEqualTo("CANCELED_CONFIRMED");

        SyncResult afterCancel = importService.apply(completeBatch("CHEONGYAKHOME_OPTIONAL", optionalScope, corrected,
                Instant.parse("2026-12-23T03:00:00Z")));
        assertThat(afterCancel).isEqualTo(new SyncResult(0, 0, 1, 0, 0));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id))
                .isEqualTo("CANCELED_CONFIRMED");
    }

    /** 수원당수지구 B-3블록 공공분양주택(2026000648, 국민·경기·PROVINCE) 테스트 빌더(#239). */
    private static Notice suwonDangsuNotice(LocalDate rank1StartsOn, LocalDate rank1EndsOn) {
        return new Notice(
                new SourceKey("2026000648", "2026000648"),
                "수원당수지구 B-3블록 공공분양주택",
                "GYEONGGI",
                LocalDate.of(2026, 12, 18),
                "https://www.applyhome.co.kr/ai/aia/selectAPTLttotPblancDetail.do?houseManageNo=2026000648&pblancNo=2026000648",
                "경기도 수원시 권선구 금곡동, 당수동 일원 수원당수 공공주택지구 내 B-3블록",
                "NATIONAL",
                null,
                List.of(new Model("01", "059.0000A", new BigDecimal("59.0000"), 508_010_000L, 109,
                        Map.of("SUPLY_HSHLDCO", 37))),
                List.of(
                        new ScheduleSlot("GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                                rank1StartsOn, rank1EndsOn),
                        new ScheduleSlot("GENERAL_RANK1_PROVINCE", "GENERAL", "PRIORITY_1_RECEIPT", "PROVINCE",
                                rank1StartsOn, rank1EndsOn),
                        new ScheduleSlot("GENERAL_RANK1_OTHER_AREA", "GENERAL", "PRIORITY_1_RECEIPT", "OTHER_AREA",
                                rank1StartsOn, rank1EndsOn),
                        new ScheduleSlot("WINNER", null, "WINNER", null,
                                LocalDate.of(2027, 1, 14), LocalDate.of(2027, 1, 14))),
                List.of());
    }

    /** 고촌센트럴자이(15차)(2026940275, 임의공급·경기 김포·1일 접수) 테스트 빌더(#239). */
    private static Notice gochonOptionalNotice(LocalDate receiptOn) {
        return new Notice(
                new SourceKey("2026940275", "2026940275"),
                "고촌센트럴자이(15차)",
                "GYEONGGI",
                LocalDate.of(2026, 12, 21),
                "https://www.applyhome.co.kr/ai/aia/selectAPTRemndrLttotPblancDetailView.do?houseManageNo=2026940275&pblancNo=2026940275",
                "경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL",
                "UNKNOWN",
                null,
                List.of(new Model("01", "084.9109A", new BigDecimal("84.9109"), 758_400_000L, null,
                        Map.of("SUPLY_HSHLDCO", 4))),
                List.of(
                        new ScheduleSlot("RECEIPT", null, "RECEIPT", null, receiptOn, receiptOn),
                        new ScheduleSlot("WINNER", null, "WINNER", null,
                                LocalDate.of(2026, 12, 29), LocalDate.of(2026, 12, 29))),
                List.of(),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.OPTIONAL_SUPPLY, null, null));
    }

    private static AnnouncementBatch completeBatch(String source, Scope scope, Notice notice, Instant observedAt) {
        return new AnnouncementBatch(
                source,
                scope,
                observedAt,
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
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
