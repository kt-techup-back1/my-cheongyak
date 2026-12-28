package kr.co.mycheongyak;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.PrimarySource;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.lh.LhAnnouncementSyncJob;
import kr.co.mycheongyak.integration.lh.LhClient;
import kr.co.mycheongyak.integration.lh.LhMapper;
import kr.co.mycheongyak.integration.lhpresubscription.LhPresubscriptionClient;
import kr.co.mycheongyak.integration.lhpresubscription.LhPresubscriptionMapper;
import kr.co.mycheongyak.integration.lhpresubscription.LhPresubscriptionSyncJob;
import kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue;
import kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue.Completion;
import kr.co.mycheongyak.integration.sync.application.LhPresubscriptionCollector;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.Source;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.SyncRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * LH 공고 통합 수집과 계보·승격·수동 수집 큐의 PostgreSQL 통합 테스트(#189).
 *
 * <p>외부 LH API는 로컬 {@link HttpServer} 대역으로 대체해 비밀 키 없이 종단 저장·증거·보존 동작을 검증한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
class LhAnnouncementSyncIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final HttpServer LH_STUB = startLhStub();
    private static final AtomicReference<String> LIST_RESPONSE = new AtomicReference<>("");
    private static final AtomicReference<String> DETAIL_RESPONSE = new AtomicReference<>("");
    private static final AtomicReference<String> SUPPLY_RESPONSE = new AtomicReference<>("");
    private static final String EMPTY_GYEONGGI_LIST = """
            [
              {"dsSch": [{"SS_CODE": "Y", "ALL_CNT": "0"}]},
              {"dsList": []}
            ]
            """;
    private static final AtomicBoolean FAIL_DETAIL = new AtomicBoolean(false);
    private static final AtomicInteger DETAIL_CALLS = new AtomicInteger(0);
    private static final AtomicInteger SUPPLY_CALLS = new AtomicInteger(0);
    private static final AtomicLong LIST_DELAY_MILLIS = new AtomicLong(0);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("my-cheongyak.lh.base-url", () -> "http://127.0.0.1:" + LH_STUB.getAddress().getPort());
        registry.add("my-cheongyak.lh.service-key", () -> "fake-key");
    }

    @AfterAll
    static void stopStub() {
        LH_STUB.stop(0);
    }

    @Autowired
    LhAnnouncementSyncJob lhSyncJob;

    @Autowired
    ManualAnnouncementSyncService manualSyncService;

    @Autowired
    AnnouncementSyncQueue queue;

    @Autowired
    AnnouncementImportService importer;

    @Autowired
    AnnouncementLineageService lineage;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transaction;

    @BeforeEach
    void resetState() {
        FAIL_DETAIL.set(false);
        LIST_DELAY_MILLIS.set(0);
        DETAIL_CALLS.set(0);
        SUPPLY_CALLS.set(0);
        LIST_RESPONSE.set(singleResidentialList("2026000010", "서울 공공임대 샘플", "06", "국민임대"));
        DETAIL_RESPONSE.set(defaultDetailBody());
        SUPPLY_RESPONSE.set(defaultSupplyBody());
        jdbc.execute("""
                TRUNCATE TABLE member_interest,
                               announcement_schedule,
                               announcement_supply,
                               housing_model,
                               announcement_import_batch,
                               announcement_sync_stage,
                               announcement_sync_request,
                               announcement
                RESTART IDENTITY CASCADE
                """);
    }

    /** 1. 진행 중 요청에 같은 원천을 재요청하면 409 충돌이 발생한다. */
    @Test
    void duplicateInFlightSyncRequestReturnsConflict() {
        long adminId = createMember();
        OffsetDateTime now = OffsetDateTime.now();

        long firstRequestId = queue.enqueue(Source.MYHOME, adminId, now).orElseThrow();
        assertThat(firstRequestId).isPositive();

        assertThatThrownBy(() -> manualSyncService.request(adminId, new SyncRequest(Source.MYHOME)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).status())
                .isEqualTo(HttpStatus.CONFLICT.value());
    }

    /** 2. 같은 LH 원천을 재수집해도 공고와 하위 행 수·ID가 증가하지 않는다. */
    @Test
    void repeatedLhSyncKeepsAnnouncementAndChildRowCounts() {
        Scope scope = new Scope("LH-통합테스트", null, null, Set.of("서울"));

        RecordedSync first = lhSyncJob.syncWithEvidence(scope, List.of());
        Long announcementId = jdbc.queryForObject(
                "select id from announcement where source = 'LH' and house_manage_no = '2026000010'",
                Long.class);
        List<Long> modelIds = jdbc.queryForList(
                "select id from housing_model where announcement_id = ? order by id",
                Long.class, announcementId);
        List<Long> scheduleIds = jdbc.queryForList(
                "select id from announcement_schedule where announcement_id = ? order by id",
                Long.class, announcementId);

        RecordedSync second = lhSyncJob.syncWithEvidence(scope, List.of());

        assertThat(first.counts().inserted()).isEqualTo(1);
        assertThat(second.counts().inserted()).isZero();
        assertThat(second.counts().unchanged()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForList(
                "select id from housing_model where announcement_id = ? order by id",
                Long.class, announcementId)).isEqualTo(modelIds);
        assertThat(jdbc.queryForList(
                "select id from announcement_schedule where announcement_id = ? order by id",
                Long.class, announcementId)).isEqualTo(scheduleIds);
    }

    /** 3. LH 상세 오류가 나면 PARTIAL 근거로 실패 기록되고 기존 공고는 보존된다. */
    @Test
    void lhEnrichmentFailureRecordsPartialAndPreservesExistingNotice() {
        Scope scope = new Scope("LH-장애테스트", null, null, Set.of("서울"));
        lhSyncJob.syncWithEvidence(scope, List.of());
        Long originalId = jdbc.queryForObject(
                "select id from announcement where source = 'LH' and house_manage_no = '2026000010'",
                Long.class);

        FAIL_DETAIL.set(true);
        OffsetDateTime now = OffsetDateTime.now();
        long adminId = createMember();
        ManualImportRun run = queue.start(
                queue.enqueue(Source.MYHOME, adminId, now).orElseThrow(),
                Set.of(Stage.LH_NEW),
                now).orElseThrow();

        RecordedSync partial = lhSyncJob.syncWithEvidence(run, scope, List.of());
        Completion completion = queue.finish(run, now).orElseThrow();

        assertThat(partial.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(completion).isEqualTo(Completion.FAILED);
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where id = ?", Long.class, originalId))
                .isEqualTo(1L);
    }

    /** 4. 동일 지구·공고일의 서로 다른 공급유형(공공분양 vs 행복주택) 불확실 후보는 자동 통합하지 않는다. */
    @Test
    void ambiguousLhCandidateDoesNotReplaceOriginalNotice() {
        Notice publicSale = new Notice(
                new SourceKey("MYHOME-1001", "MYHOME-1001"),
                "하남교산 A1 공공분양",
                "GYEONGGI",
                LocalDate.of(2026, 11, 1),
                "https://example.com/myhome/1001",
                "경기도 하남시 천현동",
                "UNKNOWN",
                null,
                List.of(),
                List.of(),
                List.of());
        Notice lhHappyRental = new Notice(
                new SourceKey("2026009999", "GYEONGGI"),
                "하남교산 A1 행복주택",
                "GYEONGGI",
                LocalDate.of(2026, 11, 1),
                "https://example.com/lh/9999",
                "경기도 하남시 천현동",
                "UNKNOWN",
                null,
                List.of(),
                List.of(),
                List.of());

        importer.apply(completeBatch("CHEONGYAKHOME", "청약홈-후보분리", publicSale));
        importer.apply(completeBatch("LH", "LH-후보분리", lhHappyRental));

        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForList("select source from announcement order by source", String.class))
                .containsExactly("CHEONGYAKHOME", "LH");
    }

    /** 5. LH 선수집 뒤 청약홈으로 확정 승격하고 같은 LH 공고를 재수집해도 1건과 기존 ID·즐겨찾기가 유지된다. */
    @Test
    void promotedLhKeepsExistingIdAndDependentRecords() {
        Scope scope = new Scope("LH-승격테스트", null, null, Set.of("서울"));
        lhSyncJob.syncWithEvidence(scope, List.of());
        Long lhId = jdbc.queryForObject(
                "select id from announcement where source = 'LH' and house_manage_no = '2026000010'",
                Long.class);
        long memberId = createMember();
        jdbc.update("""
                INSERT INTO member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                VALUES (?, ?, 'INTERESTED', true, now())
                """, memberId, lhId);

        transaction.executeWithoutResult(status -> lineage.promoteConfirmedLh(
                lhId,
                "SEOUL",
                "2026000010",
                PrimarySource.CHEONGYAKHOME,
                new SourceKey("2026000560", "2026000560")));

        // 승격 이후 같은 LH 공고를 다시 수집해도 중복 행이 생기지 않아야 한다.
        lhSyncJob.syncWithEvidence(scope, List.of());

        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select source from announcement where id = ?", String.class, lhId))
                .isEqualTo("CHEONGYAKHOME");
        assertThat(jdbc.queryForObject("select house_manage_no from announcement where id = ?", String.class, lhId))
                .isEqualTo("2026000560");
        assertThat(jdbc.queryForObject(
                "select count(*) from member_interest where member_id = ? and announcement_id = ? and bookmarked = true",
                Long.class, memberId, lhId)).isEqualTo(1L);
    }

    /** 6. 다단계 정정은 허용하되 순환 계보 연결은 409로 거부한다. */
    @Test
    void multiStepAndCyclicLineagePreventsCycle() {
        long firstId = insertSimpleNotice("LH", "PAN-A", "SEOUL");
        long secondId = insertSimpleNotice("LH", "PAN-B", "SEOUL");
        long thirdId = insertSimpleNotice("LH", "PAN-C", "SEOUL");

        assertThat(lineage.link("LH", "SEOUL", firstId, secondId)).isTrue();
        assertThat(lineage.link("LH", "SEOUL", secondId, thirdId)).isTrue();
        assertThat(lineage.findAncestry(thirdId)).containsExactly(firstId, secondId, thirdId);

        assertThatThrownBy(() -> lineage.link("LH", "SEOUL", thirdId, firstId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).status())
                .isEqualTo(HttpStatus.CONFLICT.value());
    }

    /** 7. 비주거(상가·가정어린이집) 공고는 상세/공급 조회도 하지 않고 DB에 저장하지 않는다. */
    @Test
    void nonResidentialNoticesAreNotStored() {
        LIST_RESPONSE.set("""
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsList": [
                    {"ALL_CNT": "3", "PAN_ID": "2026000010", "PAN_NM": "서울 국민임대", "CNP_CD_NM": "서울특별시",
                     "UPP_AIS_TP_CD": "06", "AIS_TP_CD": "07", "AIS_TP_CD_NM": "국민임대",
                     "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03", "PAN_DT": "20261101"},
                    {"ALL_CNT": "3", "PAN_ID": "2026000011", "PAN_NM": "단지 내 상가", "CNP_CD_NM": "서울특별시",
                     "UPP_AIS_TP_CD": "22", "AIS_TP_CD": "22", "AIS_TP_CD_NM": "상가",
                     "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03", "PAN_DT": "20261101"},
                    {"ALL_CNT": "3", "PAN_ID": "2026000012", "PAN_NM": "단지 내 가정어린이집", "CNP_CD_NM": "서울특별시",
                     "UPP_AIS_TP_CD": "06", "AIS_TP_CD": "07", "AIS_TP_CD_NM": "가정어린이집",
                     "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03", "PAN_DT": "20261101"}
                  ]}
                ]
                """);

        Scope scope = new Scope("LH-비주거필터", null, null, Set.of("서울"));
        RecordedSync sync = lhSyncJob.syncWithEvidence(scope, List.of());

        assertThat(sync.counts().inserted()).isEqualTo(1);
        assertThat(DETAIL_CALLS.get()).isEqualTo(1);
        assertThat(SUPPLY_CALLS.get()).isEqualTo(1);
        assertThat(jdbc.queryForList("select house_manage_no from announcement", String.class))
                .containsExactly("2026000010");
    }

    /** 8. MYHOME 수동 수집이 정상 완료되면 등록 단계가 LH_NEW뿐이고 최종 상태가 COMPLETED가 된다. */
    @Test
    void myHomeManualSyncFinishesCompleted() throws InterruptedException {
        long adminId = createMember();

        manualSyncService.request(adminId, new SyncRequest(Source.MYHOME));

        assertThat(awaitSyncStatus()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForList("select stage from announcement_sync_stage", String.class))
                .containsExactly("LH_NEW");
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where source = 'LH'", Long.class)).isEqualTo(1L);
    }

    /** 정상 응답으로 0건이 오면 LH 일반 공고의 상태와 revision을 유지한다(#418). */
    @Test
    void emptyLhResponseKeepsExistingNoticeActive() {
        Scope scope = new Scope("LH-빈응답", null, null, Set.of("서울"));
        lhSyncJob.syncWithEvidence(scope, List.of());

        LIST_RESPONSE.set(EMPTY_GYEONGGI_LIST);
        RecordedSync sync = lhSyncJob.syncWithEvidence(scope, List.of());

        assertThat(sync.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(sync.counts().missing()).isZero();
        assertThat(jdbc.queryForMap("select source_status, revision from announcement"))
                .containsEntry("source_status", "ACTIVE").containsEntry("revision", 1L);
    }

    /** 서울만 0건이고 경기는 행이 온 LH 수집에서도 서울 공고를 유지한다(#418). */
    @Test
    void emptyLhRegionKeepsThatRegionActive() {
        insertSimpleNotice("LH", "2026000055", "SEOUL");
        var client = mock(LhClient.class);
        when(client.fetchAnnouncements(any(), eq(LhClient.RegionCode.SEOUL), any(), any(), any(), eq(1)))
                .thenReturn(new LhClient.RawPage(1, true, 0, List.of()));
        when(client.fetchAnnouncements(any(), eq(LhClient.RegionCode.GYEONGGI), any(), any(), any(), eq(1)))
                .thenReturn(new LhClient.RawPage(1, true, 1, List.of(new ObjectMapper().readTree(
                        "{\"PAN_ID\":\"1\",\"UPP_AIS_TP_CD\":\"01\",\"AIS_TP_CD_NM\":\"토지\"}"))));
        var job = new LhAnnouncementSyncJob(client, mock(LhMapper.class), importer, Clock.systemUTC());

        RecordedSync sync = job.syncWithEvidence(
                new Scope("LH-지역빈응답", null, null, Set.of("서울", "경기")), List.of());

        assertThat(sync.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(jdbc.queryForMap("select source_status, revision from announcement"))
                .containsEntry("source_status", "ACTIVE").containsEntry("revision", 1L);
    }

    /** 정상 응답으로 0건이 오면 LH 사전청약 공고의 상태와 revision을 유지한다(#418). */
    @Test
    void emptyPresubscriptionResponseKeepsExistingNoticeActive() {
        insertSimpleNotice("LH_PRESUBSCRIPTION", "2026000066", "SEOUL");
        var client = mock(LhPresubscriptionClient.class);
        when(client.fetchAnnouncements(any(), any(), eq(1)))
                .thenReturn(new LhClient.RawPage(1, true, 0, List.of()));
        var job = new LhPresubscriptionSyncJob(client, mock(LhPresubscriptionMapper.class), importer,
                Clock.systemUTC());

        RecordedSync sync = job.syncWithEvidence(new Scope("LH-사전청약-빈응답", LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 12, 1), Set.of("서울")), List.of());

        assertThat(sync.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(jdbc.queryForMap("select source_status, revision from announcement"))
                .containsEntry("source_status", "ACTIVE").containsEntry("revision", 1L);
    }

    /** 9. 유형 코드(UPP_AIS_TP_CD)만 빠진 재수집은 PARTIAL로 기록되고 기존 공고는 ACTIVE로 유지된다. */
    @Test
    void unreadableUpperTypeKeepsExistingNoticeActive() {
        Scope scope = new Scope("LH-유형불명테스트", null, null, Set.of("서울"));
        lhSyncJob.syncWithEvidence(scope, List.of());
        Long announcementId = jdbc.queryForObject(
                "select id from announcement where source = 'LH' and house_manage_no = '2026000010'",
                Long.class);

        LIST_RESPONSE.set("""
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsList": [
                    {"ALL_CNT": "1", "PAN_ID": "2026000010", "PAN_NM": "서울 공공임대 샘플", "CNP_CD_NM": "서울특별시",
                     "AIS_TP_CD": "07", "AIS_TP_CD_NM": "국민임대",
                     "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03", "PAN_DT": "20261101"}
                  ]}
                ]
                """);
        DETAIL_CALLS.set(0);
        SUPPLY_CALLS.set(0);

        RecordedSync sync = lhSyncJob.syncWithEvidence(scope, List.of());

        assertThat(sync.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(DETAIL_CALLS.get()).isZero();
        assertThat(SUPPLY_CALLS.get()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where id = ?", String.class, announcementId))
                .isEqualTo("ACTIVE");
    }

    /** 10. 데이터셋 형식이 깨진 재수집은 PARTIAL로 기존 일정·주택형이 보존되고, 정상 빈 배열은 COMPLETE로 비운다. */
    @Test
    void malformedDetailOrSupplyPreservesExistingChildren() {
        Scope scope = new Scope("LH-형식오류테스트", null, null, Set.of("서울"));
        lhSyncJob.syncWithEvidence(scope, List.of());
        Long announcementId = jdbc.queryForObject(
                "select id from announcement where source = 'LH' and house_manage_no = '2026000010'",
                Long.class);
        List<Long> modelIds = childIds("housing_model", announcementId);
        List<Long> scheduleIds = childIds("announcement_schedule", announcementId);

        DETAIL_RESPONSE.set("""
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsSbd": [{"LGDN_ADR": "서울특별시 노원구 공릉동", "LGDN_DTL_ADR": "101"}]},
                  {"dsSplScdl": {"SBSC_ACP_ST_DT": "2026.11.10"}}
                ]
                """);
        RecordedSync malformedDetail = lhSyncJob.syncWithEvidence(scope, List.of());
        assertThat(malformedDetail.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(childIds("housing_model", announcementId)).isEqualTo(modelIds);
        assertThat(childIds("announcement_schedule", announcementId)).isEqualTo(scheduleIds);

        DETAIL_RESPONSE.set(defaultDetailBody());
        SUPPLY_RESPONSE.set("""
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsList01": {"HTY_NM": "36A"}}
                ]
                """);
        RecordedSync malformedSupply = lhSyncJob.syncWithEvidence(scope, List.of());
        assertThat(malformedSupply.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(childIds("housing_model", announcementId)).isEqualTo(modelIds);
        assertThat(childIds("announcement_schedule", announcementId)).isEqualTo(scheduleIds);

        DETAIL_RESPONSE.set("""
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsSbd": [{"LGDN_ADR": "서울특별시 노원구 공릉동", "LGDN_DTL_ADR": "101"}]},
                  {"dsSplScdl": []}
                ]
                """);
        SUPPLY_RESPONSE.set("""
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsList01": []}
                ]
                """);
        RecordedSync empty = lhSyncJob.syncWithEvidence(scope, List.of());
        assertThat(empty.outcome()).isEqualTo(Outcome.COMPLETE);
        assertThat(childIds("housing_model", announcementId)).isEmpty();
        assertThat(childIds("announcement_schedule", announcementId)).isEmpty();
    }

    /** 11. LH 응답이 늦어도 수동 수집 접수(등록·실행권 획득)는 수집 완료를 기다리지 않는다. */
    @Test
    void slowLhResponseDoesNotDelayManualSyncAcceptance() throws InterruptedException {
        LIST_DELAY_MILLIS.set(3000);
        long adminId = createMember();

        long startedNanos = System.nanoTime();
        manualSyncService.request(adminId, new SyncRequest(Source.MYHOME));
        long elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000;

        assertThat(elapsedMillis).isLessThan(2000);
        assertThat(awaitSyncStatus()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where source = 'LH'", Long.class)).isEqualTo(1L);
    }

    /** 12. 프로세스 종료로 QUEUED에 남은 요청은 복구 실행으로 완료 상태가 된다. */
    @Test
    void queuedRequestLeftBehindIsRecovered() throws InterruptedException {
        long adminId = createMember();
        long requestId = queue.enqueue(Source.MYHOME, adminId, OffsetDateTime.now()).orElseThrow();
        assertThat(jdbc.queryForObject(
                "select status from announcement_sync_request where id = ?", String.class, requestId))
                .isEqualTo("QUEUED");

        assertThat(manualSyncService.recoverQueued()).isEqualTo(1);

        assertThat(jdbc.queryForObject(
                "select status from announcement_sync_request where id = ?", String.class, requestId))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForList(
                "select stage from announcement_sync_stage where sync_request_id = ?", String.class, requestId))
                .containsExactly("LH_NEW");
        assertThat(jdbc.queryForObject(
                "select count(*) from announcement where source = 'LH'", Long.class)).isEqualTo(1L);
    }

    /** 13. 기동 직전에 RUNNING에 고착된 요청을 정리하면 같은 원천의 새 수동 수집 요청이 정상 완료된다. */
    @Test
    void staleRunningRequestIsClearedAndAllowsNewRequest() {
        long adminId = createMember();
        OffsetDateTime startupAt = OffsetDateTime.parse("2026-12-18T00:00:00Z");
        AtomicReference<Instant> current = new AtomicReference<>(startupAt.toInstant());
        ManualAnnouncementSyncService service = startupCleanupService(current);

        OffsetDateTime beforeStartup = startupAt.minusSeconds(1);
        long stuckId = queue.enqueue(Source.MYHOME, adminId, beforeStartup).orElseThrow();
        queue.start(stuckId, Set.of(Stage.LH_NEW), beforeStartup).orElseThrow();

        current.set(startupAt.plusSeconds(1).toInstant());
        assertThatThrownBy(() -> service.request(adminId, new SyncRequest(Source.MYHOME)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).status())
                .isEqualTo(HttpStatus.CONFLICT.value());

        assertThat(service.failStaleRunning()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select status from announcement_sync_request where id = ?", String.class, stuckId))
                .isEqualTo("FAILED");

        service.request(adminId, new SyncRequest(Source.MYHOME));
        Long newRequestId = jdbc.queryForObject(
                "select id from announcement_sync_request where id <> ? order by id desc limit 1",
                Long.class, stuckId);
        assertThat(jdbc.queryForObject(
                "select status from announcement_sync_request where id = ?", String.class, newRequestId))
                .isEqualTo("COMPLETED");
    }

    /** 14. 이 인스턴스 기동 직후에 시작한 RUNNING 요청은 정리 대상에서 보존된다. */
    @Test
    void runningRequestStartedAfterStartupIsPreserved() {
        long adminId = createMember();
        OffsetDateTime startupAt = OffsetDateTime.parse("2026-12-18T00:00:00Z");
        AtomicReference<Instant> current = new AtomicReference<>(startupAt.toInstant());
        ManualAnnouncementSyncService service = startupCleanupService(current);

        OffsetDateTime afterStartup = startupAt.plusSeconds(1);
        long requestId = queue.enqueue(Source.MYHOME, adminId, afterStartup).orElseThrow();
        queue.start(requestId, Set.of(Stage.LH_NEW), afterStartup).orElseThrow();

        current.set(startupAt.plusSeconds(2).toInstant());
        assertThat(service.failStaleRunning()).isZero();
        assertThat(jdbc.queryForObject(
                "select status from announcement_sync_request where id = ?", String.class, requestId))
                .isEqualTo("RUNNING");
    }

    /** 15. 기동 시각과 같은 시각에 시작한 RUNNING 요청은 정리 대상에서 보존된다. */
    @Test
    void runningRequestStartedAtStartupIsPreserved() {
        long adminId = createMember();
        OffsetDateTime startupAt = OffsetDateTime.parse("2026-12-18T00:00:00Z");
        AtomicReference<Instant> current = new AtomicReference<>(startupAt.toInstant());
        ManualAnnouncementSyncService service = startupCleanupService(current);

        long requestId = queue.enqueue(Source.MYHOME, adminId, startupAt).orElseThrow();
        queue.start(requestId, Set.of(Stage.LH_NEW), startupAt).orElseThrow();

        current.set(startupAt.plusSeconds(1).toInstant());
        assertThat(service.failStaleRunning()).isZero();
        assertThat(jdbc.queryForObject(
                "select status from announcement_sync_request where id = ?", String.class, requestId))
                .isEqualTo("RUNNING");
    }

    /** MYHOME 경로만 확인하므로 청약홈 job은 대역을 씁니다. */
    private ManualAnnouncementSyncService startupCleanupService(AtomicReference<Instant> current) {
        return new ManualAnnouncementSyncService(
                queue, mock(AnnouncementSyncJob.class), lhSyncJob, mock(LhPresubscriptionCollector.class),
                mutableClock(current), Runnable::run);
    }

    private static Clock mutableClock(AtomicReference<Instant> current) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return current.get();
            }
        };
    }

    private String awaitSyncStatus() throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(15);
        while (Instant.now().isBefore(deadline)) {
            String status = jdbc.queryForObject(
                    "select status from announcement_sync_request", String.class);
            if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
                return status;
            }
            Thread.sleep(50);
        }
        return jdbc.queryForObject("select status from announcement_sync_request", String.class);
    }

    private List<Long> childIds(String table, Long announcementId) {
        return jdbc.queryForList(
                "select id from " + table + " where announcement_id = ? order by id",
                Long.class, announcementId);
    }

    private long insertSimpleNotice(String source, String panId, String region) {
        Notice notice = new Notice(
                new SourceKey(panId, region),
                "샘플 공고 " + panId,
                region,
                LocalDate.of(2026, 11, 1),
                "https://example.com/" + panId,
                "서울특별시 강남구",
                "UNKNOWN",
                null,
                List.of(),
                List.of(),
                List.of());
        importer.apply(completeBatch(source, "scope-" + panId, notice));
        return jdbc.queryForObject(
                "select id from announcement where source = ? and house_manage_no = ?",
                Long.class, source, panId);
    }

    private AnnouncementBatch completeBatch(String source, String scopeKey, Notice notice) {
        Scope scope = new Scope(scopeKey, null, null, Set.of("SEOUL", "GYEONGGI"));
        Evidence evidence = new Evidence(Outcome.COMPLETE, 1, 1, 1, "TEST", List.of());
        return new AnnouncementBatch(source, scope, Instant.now(), evidence, List.of(notice), List.of());
    }

    private long createMember() {
        return jdbc.queryForObject(
                "INSERT INTO member (created_at, updated_at) VALUES (now(), now()) RETURNING id",
                Long.class);
    }

    private static String singleResidentialList(String panId, String title, String upperType, String typeName) {
        return """
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsList": [
                    {"ALL_CNT": "1", "PAN_ID": "%s", "PAN_NM": "%s", "CNP_CD_NM": "서울특별시",
                     "UPP_AIS_TP_CD": "%s", "AIS_TP_CD": "07", "AIS_TP_CD_NM": "%s",
                     "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03",
                     "PAN_DT": "20261101", "DTL_URL": "https://apply.lh.or.kr/sample/%s"}
                  ]}
                ]
                """.formatted(panId, title, upperType, typeName, panId);
    }

    private static String defaultDetailBody() {
        return """
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsSbd": [{"LGDN_ADR": "서울특별시 노원구 공릉동", "LGDN_DTL_ADR": "101"}]},
                  {"dsSplScdl": [
                    {"HS_SBSC_ACP_TRG_CD_NM": "1순위", "SBSC_ACP_ST_DT": "2026.11.10",
                     "SBSC_ACP_CLSG_DT": "2026.11.11", "PZWR_ANC_DT": "2026.11.20"}
                  ]}
                ]
                """;
    }

    private static String defaultSupplyBody() {
        return """
                [
                  {"dsSch": [{"SS_CODE": "Y"}]},
                  {"dsList01": [
                    {"HTY_NM": "36A", "RSDN_DDO_AR": "36.50", "TOT_HSH_CNT": "100"}
                  ]}
                ]
                """;
    }

    private static HttpServer startLhStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/lhLeaseNoticeInfo1/lhLeaseNoticeInfo1", exchange -> {
                String query = exchange.getRequestURI().getQuery();
                boolean gyeonggi = query != null && query.contains("CNP_CD=41");
                long delayMillis = LIST_DELAY_MILLIS.get();
                if (delayMillis > 0 && !gyeonggi) {
                    try {
                        Thread.sleep(delayMillis);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                respondJson(exchange, 200, gyeonggi ? EMPTY_GYEONGGI_LIST : LIST_RESPONSE.get());
            });
            server.createContext("/lhLeaseNoticeDtlInfo1/getLeaseNoticeDtlInfo1", exchange -> {
                DETAIL_CALLS.incrementAndGet();
                if (FAIL_DETAIL.get()) {
                    respondJson(exchange, 500, "{\"error\":\"stub-failure\"}");
                    return;
                }
                respondJson(exchange, 200, DETAIL_RESPONSE.get());
            });
            server.createContext("/lhLeaseNoticeSplInfo1/getLeaseNoticeSplInfo1", exchange -> {
                SUPPLY_CALLS.incrementAndGet();
                respondJson(exchange, 200, SUPPLY_RESPONSE.get());
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException("LH 대역 서버 시작 실패", ex);
        }
    }

    private static void respondJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
