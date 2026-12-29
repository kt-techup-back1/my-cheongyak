package kr.co.mycheongyak;

import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.Source;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.SyncRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** 수동 수집 원천 LH·LH_PRESUBSCRIPTION의 접수·중복 차단·기동 복구를 PostgreSQL과 LH 대역 서버로 확인합니다(#258). */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
class ManualSyncSourceIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final HttpServer LH_STUB = startLhStub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("my-cheongyak.lh.base-url", () -> "http://127.0.0.1:" + LH_STUB.getAddress().getPort());
        registry.add("my-cheongyak.lh.service-key", () -> "fake-key");
    }

    @Autowired
    ManualAnnouncementSyncService manualSync;

    @Autowired
    AnnouncementSyncQueue queue;

    @Autowired
    JdbcTemplate jdbc;

    private long admin;

    @BeforeEach
    void resetState() {
        jdbc.execute("""
                TRUNCATE TABLE announcement_import_batch, announcement_sync_stage, announcement_sync_request, announcement
                RESTART IDENTITY CASCADE
                """);
        admin = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
    }

    @AfterAll
    static void stopStub() {
        LH_STUB.stop(0);
    }

    /** 원천마다 자기 단계만 실행하고 자기 원천 이름으로 공고를 저장합니다. */
    @ParameterizedTest
    @CsvSource({"LH, LH_NEW, LH", "LH_PRESUBSCRIPTION, LH_PRESUBSCRIPTION, LH_PRESUBSCRIPTION", "MYHOME, LH_NEW, LH"})
    void requestRunsOnlyItsOwnCollection(Source source, String stage, String storedSource) {
        manualSync.request(admin, new SyncRequest(source));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(statusOf(1)).isEqualTo("COMPLETED"));
        assertThat(jdbc.queryForObject("select source from announcement_sync_request", String.class))
                .isEqualTo(source.name());
        assertThat(jdbc.queryForList("select stage from announcement_sync_stage", String.class)).containsExactly(stage);
        assertThat(jdbc.queryForList("select source from announcement", String.class)).containsExactly(storedSource);
        assertThat(jdbc.queryForObject("select sync_stage from announcement_import_batch", String.class))
                .isEqualTo(stage);
    }

    /** 같은 원천은 진행 중 1건만 받고, 서로 다른 수집은 함께 접수합니다. */
    @Test
    void eachSourceAllowsOneActiveRequestIndependently() {
        for (Source source : Set.of(Source.APPLYHOME, Source.LH, Source.LH_PRESUBSCRIPTION)) {
            assertThat(queue.enqueue(source, admin, OffsetDateTime.now())).as(source.name()).isPresent();
        }
        for (Source source : Source.values()) {
            assertConflict(source);
        }
    }

    /** MYHOME과 LH는 같은 LH 일반 수집이라 하나가 진행 중이면 다른 하나도 409이고, 끝나면 접수됩니다. */
    @ParameterizedTest
    @CsvSource({"MYHOME, LH", "LH, MYHOME"})
    void myHomeAndLhShareOneActiveSlot(Source active, Source other) {
        OffsetDateTime now = OffsetDateTime.now();
        long activeId = queue.enqueue(active, admin, now).orElseThrow();
        assertConflict(other);
        queue.start(activeId, Set.of(Stage.LH_NEW), now).orElseThrow();
        assertConflict(other);

        assertThat(queue.fail(activeId, now)).isTrue();

        assertThat(queue.enqueue(other, admin, now)).isPresent();
    }

    /** 프로세스 종료로 QUEUED에 남은 요청을 원천에 맞는 단계로 다시 실행합니다. */
    @ParameterizedTest
    @CsvSource({"LH, LH_NEW", "LH_PRESUBSCRIPTION, LH_PRESUBSCRIPTION"})
    void queuedRequestIsRecoveredWithItsOwnStage(Source source, String stage) {
        long requestId = queue.enqueue(source, admin, OffsetDateTime.now()).orElseThrow();

        assertThat(manualSync.recoverQueued()).isEqualTo(1);

        assertThat(statusOf(requestId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForList("select stage from announcement_sync_stage", String.class)).containsExactly(stage);
    }

    /** 기동 전에 시작해 RUNNING에 멈춘 요청을 정리하면 같은 원천을 다시 요청할 수 있습니다. */
    @ParameterizedTest
    @CsvSource({"LH, LH_NEW", "LH_PRESUBSCRIPTION, LH_PRESUBSCRIPTION"})
    void staleRunningRequestIsFailedAndReleasesSource(Source source, Stage stage) {
        OffsetDateTime beforeStartup = OffsetDateTime.now().minusDays(1);
        long stuckId = queue.enqueue(source, admin, beforeStartup).orElseThrow();
        queue.start(stuckId, Set.of(stage), beforeStartup).orElseThrow();
        assertConflict(source);

        assertThat(manualSync.failStaleRunning()).isEqualTo(1);

        assertThat(statusOf(stuckId)).isEqualTo("FAILED");
        assertThat(queue.enqueue(source, admin, OffsetDateTime.now())).isPresent();
    }

    /** 원천에 속하지 않는 단계로는 실행권을 얻지 못하고 요청은 대기 상태로 남습니다. */
    @ParameterizedTest
    @CsvSource({"LH, LH_PRESUBSCRIPTION", "LH, MYHOME_MAIN", "LH, LH_DETAIL", "LH_PRESUBSCRIPTION, LH_NEW",
            "MYHOME, LH_PRESUBSCRIPTION", "APPLYHOME, LH_NEW"})
    void startRejectsStageOfAnotherSource(Source source, Stage stage) {
        OffsetDateTime now = OffsetDateTime.now();
        long requestId = queue.enqueue(source, admin, now).orElseThrow();

        assertThatThrownBy(() -> queue.start(requestId, Set.of(stage), now))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(statusOf(requestId)).isEqualTo("QUEUED");
    }

    /** 사전청약은 최근 365일만 조회하므로, 그보다 오래된 공고는 응답에 없어도 누락 처리하지 않습니다. */
    @Test
    void presubscriptionKeepsNoticeOlderThanQueriedWindowActive() {
        jdbc.update("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date, source_status,
                    revision, notice_fingerprint, updated_at, last_seen_at)
                values ('LH_PRESUBSCRIPTION', 'OLD', 'SEOUL', '오래된 사전청약', 'SEOUL', current_date - 800, 'ACTIVE',
                    1, 'fixture', now() - interval '1 day', now() - interval '1 day')
                """);
        queue.enqueue(Source.LH_PRESUBSCRIPTION, admin, OffsetDateTime.now()).orElseThrow();

        assertThat(manualSync.recoverQueued()).isEqualTo(1);

        assertThat(jdbc.queryForObject("select outcome from announcement_import_batch", String.class))
                .isEqualTo("COMPLETE");
        assertThat(jdbc.queryForObject(
                "select source_status from announcement where house_manage_no = 'OLD'", String.class))
                .isEqualTo("ACTIVE");
    }

    /** 저장 enum과 API enum의 이름이 같아야 요청을 저장하고 복구할 수 있습니다. */
    @ParameterizedTest
    @EnumSource(Source.class)
    void everyApiSourceCanBeStoredAndReadBack(Source source) {
        long requestId = queue.enqueue(source, admin, OffsetDateTime.now()).orElseThrow();

        assertThat(queue.findQueued(10)).containsExactly(new AnnouncementSyncQueue.QueuedRequest(requestId, source));
    }

    private void assertConflict(Source source) {
        assertThatThrownBy(() -> manualSync.request(admin, new SyncRequest(source))).as(source.name())
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).status())
                .isEqualTo(HttpStatus.CONFLICT.value());
    }

    private String statusOf(long requestId) {
        return jdbc.queryForObject("select status from announcement_sync_request where id = ?", String.class, requestId);
    }

    private static HttpServer startLhStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String query = exchange.getRequestURI().getQuery();
                String body;
                if (path.endsWith("/lhLeaseNoticeInfo1")) {
                    body = query.contains("CNP_CD=41") ? """
                            [{"dsSch": [{"SS_CODE": "Y", "ALL_CNT": "0"}]}, {"dsList": []}]
                            """ : """
                            [{"dsSch": [{"SS_CODE": "Y"}]},
                             {"dsList": [{"ALL_CNT": "1", "PAN_ID": "2026000010", "PAN_NM": "서울 국민임대 표본",
                               "CNP_CD_NM": "서울특별시", "UPP_AIS_TP_CD": "06", "AIS_TP_CD": "07",
                               "AIS_TP_CD_NM": "국민임대", "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03",
                               "PAN_DT": "20261101", "DTL_URL": "https://apply.lh.or.kr/sample/2026000010"}]}]
                            """;
                } else if (path.endsWith("/lhLeaseNoticeBfhInfo1")) {
                    body = """
                            [{"dsSch": [{"SS_CODE": "Y"}]},
                             {"dsList": [{"ALL_CNT": "1", "PAN_ID": "2026120100009", "PAN_NM": "서울 사전청약 표본",
                               "CNP_CD_NM": "서울특별시", "PAN_NT_ST_DT": "20261201",
                               "DTL_URL": "https://apply.lh.or.kr/sample/2026120100009"}]}]
                            """;
                } else if (path.contains("Dtl")) {
                    body = """
                            [{"dsSch": [{"SS_CODE": "Y"}]}, {"dsSplScdl": []}]
                            """;
                } else {
                    body = """
                            [{"dsSch": [{"SS_CODE": "Y"}]},
                             {"dsList01": [{"HTY_NM": "36A", "RSDN_DDO_AR": "36.50", "TOT_HSH_CNT": "100"}]}]
                            """;
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException("LH 대역 서버 시작 실패", ex);
        }
    }
}
