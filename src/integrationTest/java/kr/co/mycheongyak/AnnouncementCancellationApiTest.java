package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.sql.DriverManager;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** 관리자 취소 확정 API를 HTTP로 확인하는 테스트입니다. 인증·입력 검증은 동작하고, 저장은 #235에서 구현합니다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.origin=http://localhost:8080",
        "my-cheongyak.rate-limit.policies.signup.requests=100",
        "my-cheongyak.rate-limit.policies.auth.requests=100"})
@ActiveProfiles("test")
class AnnouncementCancellationApiTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String EVIDENCE = """
            {"officialUrl":"https://example.test/cancel","publishedOn":"2026-12-16","entireNotice":true}""";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired AnnouncementImportService importer;

    /** 관리자가 취소를 확정하면 공고가 취소 상태가 되고 공식 근거가 남으며, 같은 요청을 반복해도 revision이 한 번만 오르는지 확인합니다. */
    @Test
    void administratorCancelsTheWholeNoticeOnceAndKeepsTheEvidence() throws Exception {
        long id = announcement();
        String firstAdminToken = token("ADMIN");
        long firstAdminId = jdbc.queryForObject(
                "select id from member where role = 'ADMIN' order by id desc limit 1", Long.class);
        String secondAdminToken = token("ADMIN");

        var firstResponse = cancel(id, firstAdminToken, EVIDENCE);
        assertThat(firstResponse.statusCode()).isEqualTo(204);
        assertThat(firstResponse.headers().firstValue("Cache-Control")).contains("no-store");
        String firstEvidenceJson = jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id);
        var firstEvidence = new JsonMapper().readTree(firstEvidenceJson);
        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id))
                .isEqualTo(2L);
        assertThat(firstEvidence.path("officialUrl").asString()).isEqualTo("https://example.test/cancel");
        assertThat(firstEvidence.path("publishedOn").asString()).isEqualTo("2026-12-16");
        assertThat(firstEvidence.path("entireNotice").asBoolean()).isTrue();
        assertThat(firstEvidence.path("confirmedByAdministratorId").asLong()).isEqualTo(firstAdminId);
        String firstVerifiedAt = firstEvidence.path("verifiedAt").asString();
        assertThat(firstVerifiedAt).isNotBlank();

        // 이미 취소된 공고에 다른 관리자가 다른 URL로 다시 요청해도 204이며 기존 근거 JSON 전체와 revision이 보존됩니다.
        String secondBody = """
                {"officialUrl":"https://example.test/cancel-second","publishedOn":"2026-12-16","entireNotice":true}""";
        var secondResponse = cancel(id, secondAdminToken, secondBody);
        assertThat(secondResponse.statusCode()).isEqualTo(204);
        assertThat(secondResponse.headers().firstValue("Cache-Control")).contains("no-store");
        String secondEvidenceJson = jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id))
                .isEqualTo(2L);
        assertThat(secondEvidenceJson).isEqualTo(firstEvidenceJson);
    }

    @Test
    void anonymousAndOrdinaryMembersCannotCancel() throws Exception {
        long id = announcement();

        assertThat(cancel(id, null, EVIDENCE).statusCode()).isEqualTo(401);
        assertThat(cancel(id, token("USER"), EVIDENCE).statusCode()).isEqualTo(403);

        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"officialUrl\":\"https://example.test/c\",\"publishedOn\":\"2026-12-16\",\"entireNotice\":false}",
            "{\"officialUrl\":\"javascript:alert(1)\",\"publishedOn\":\"2026-12-16\",\"entireNotice\":true}",
            "{\"officialUrl\":\"https://user@example.test/cancel\",\"publishedOn\":\"2026-12-16\",\"entireNotice\":true}",
            "{\"officialUrl\":\"https://example.test/c\",\"publishedOn\":\"2026-12-16\",\"entireNotice\":true,\"extra\":1}"})
    void rejectsIncompleteOrUnofficialEvidence(String body) throws Exception {
        long id = announcement();

        assertThat(cancel(id, token("ADMIN"), body).statusCode()).isEqualTo(400);

        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    /** 없는 공고, 정정본으로 대체된 공고, 게시일이 미래인 요청은 거절하고 공고 상태를 바꾸지 않는지 확인합니다. */
    @Test
    void reportsUnknownAndSupersededNotices() throws Exception {
        String adminToken = token("ADMIN");
        long replacementId = announcement();
        long supersededId = announcement();
        jdbc.update("update announcement set superseded_by_announcement_id = ? where id = ?",
                replacementId, supersededId);
        long activeId = announcement();
        String futureEvidence = "{\"officialUrl\":\"https://example.test/cancel\",\"publishedOn\":\""
                + LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1) + "\",\"entireNotice\":true}";

        assertThat(cancel(999_999_999L, adminToken, EVIDENCE).statusCode()).isEqualTo(404);
        assertThat(cancel(supersededId, adminToken, EVIDENCE).statusCode()).isEqualTo(409);
        assertThat(cancel(activeId, adminToken, futureEvidence).statusCode()).isEqualTo(400);

        assertThat(status(supersededId)).isEqualTo("ACTIVE");
        assertThat(status(activeId)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, supersededId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, activeId))
                .isEqualTo(1L);
    }

    /** 게시일이 오늘(KST)인 취소 확정은 미래 게시일(400)과 달리 정상 수락(204)된다. */
    @Test
    void cancellationPublishedTodayInKoreaIsAccepted() throws Exception {
        long id = announcement();
        String todayEvidence = "{\"officialUrl\":\"https://example.test/cancel\",\"publishedOn\":\""
                + LocalDate.now(ZoneId.of("Asia/Seoul")) + "\",\"entireNotice\":true}";

        assertThat(cancel(id, token("ADMIN"), todayEvidence).statusCode()).isEqualTo(204);
        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
    }

    /** 누락 미확정(MISSING_UNCONFIRMED) 공고도 관리자가 취소 확정하면 CANCELED_CONFIRMED로 전환된다. */
    @Test
    void administratorCancelsMissingUnconfirmedNotice() throws Exception {
        long id = announcement();
        jdbc.update("update announcement set source_status = 'MISSING_UNCONFIRMED' where id = ?", id);

        assertThat(cancel(id, token("ADMIN"), EVIDENCE).statusCode()).isEqualTo(204);
        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id))
                .isEqualTo(2L);

        // 다시 수집해도 ACTIVE로 돌아오지 않고 취소 근거가 보존됩니다.
        String houseManageNo = jdbc.queryForObject(
                "select house_manage_no from announcement where id = ?", String.class, id);
        String noticeNo = jdbc.queryForObject(
                "select notice_no from announcement where id = ?", String.class, id);
        String evidenceJson = jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id);
        Notice notice = new Notice(new SourceKey(houseManageNo, noticeNo), "공고", "SEOUL",
                LocalDate.of(2026, 12, 10), "https://example.test/notice", null, "UNKNOWN",
                null, List.of(), List.of(), List.of(), null);
        AnnouncementBatch batch = new AnnouncementBatch("MYHOME",
                new Scope("test-reimport", null, null, Set.of("SEOUL")),
                Instant.now(),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "test", List.of(new PageEvidence(1, 1, true))),
                List.of(notice), List.of());

        importer.apply(batch);

        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id))
                .isEqualTo(evidenceJson);
    }

    /** 취소가 확정된 공고는 상세 조회에서도 CANCELED_CONFIRMED와 취소 공지 URL로 보인다. */
    @Test
    void canceledNoticeIsVisibleInDetailWithCancellationUrl() throws Exception {
        long id = announcement();

        var before = detail(id);
        assertThat(before.path("sourceStatus").asString()).isEqualTo("ACTIVE");
        assertThat(before.path("cancellationNoticeUrl").isNull()).isTrue();

        assertThat(cancel(id, token("ADMIN"), EVIDENCE).statusCode()).isEqualTo(204);

        var after = detail(id);
        assertThat(after.path("sourceStatus").asString()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(after.path("cancellationNoticeUrl").asString()).isEqualTo("https://example.test/cancel");
    }

    /** 관리자가 취소를 확정한 공고를 같은 원천에서 다시 수집해도 ACTIVE로 돌아오지 않고 근거가 보존된다. */
    @Test
    void canceledNoticeRemainsCanceledAfterReimportFromSameSource() throws Exception {
        long id = announcement();
        String adminToken = token("ADMIN");
        assertThat(cancel(id, adminToken, EVIDENCE).statusCode()).isEqualTo(204);

        String houseManageNo = jdbc.queryForObject(
                "select house_manage_no from announcement where id = ?", String.class, id);
        String noticeNo = jdbc.queryForObject(
                "select notice_no from announcement where id = ?", String.class, id);
        String evidenceBefore = jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id);

        Notice notice = new Notice(new SourceKey(houseManageNo, noticeNo), "공고", "SEOUL",
                LocalDate.of(2026, 12, 10), "https://example.test/notice", null, "UNKNOWN",
                null, List.of(), List.of(), List.of(), null);
        AnnouncementBatch batch = new AnnouncementBatch("MYHOME",
                new Scope("test-reimport", null, null, Set.of("SEOUL")),
                Instant.now(),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "test", List.of(new PageEvidence(1, 1, true))),
                List.of(notice), List.of());

        importer.apply(batch);

        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id))
                .isEqualTo(evidenceBefore);
    }

    /** 수집과 관리자 취소 확정이 동시에 실행되어도 원천 잠금으로 취소가 ACTIVE로 되돌아가지 않는다. */
    @Test
    void concurrentCancellationAndImportPreservesCanceledStatus() throws Exception {
        long id = announcement();
        String adminToken = token("ADMIN");
        String houseManageNo = jdbc.queryForObject(
                "select house_manage_no from announcement where id = ?", String.class, id);
        String noticeNo = jdbc.queryForObject(
                "select notice_no from announcement where id = ?", String.class, id);
        Notice notice = new Notice(new SourceKey(houseManageNo, noticeNo), "공고", "SEOUL",
                LocalDate.of(2026, 12, 10), "https://example.test/notice", null, "UNKNOWN",
                null, List.of(), List.of(), List.of(), null);
        AnnouncementBatch batch = new AnnouncementBatch("MYHOME",
                new Scope("test-concurrent-import", null, null, Set.of("SEOUL")),
                Instant.now(),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "test", List.of(new PageEvidence(1, 1, true))),
                List.of(notice), List.of());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Integer> cancelFuture = pool.submit(() -> {
                ready.countDown();
                go.await();
                return cancel(id, adminToken, EVIDENCE).statusCode();
            });
            Future<Void> importFuture = pool.submit(() -> {
                ready.countDown();
                go.await();
                importer.apply(batch);
                return null;
            });
            ready.await();
            go.countDown();
            assertThat(cancelFuture.get()).isEqualTo(204);
            importFuture.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
        String evidenceJson = jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id);
        assertThat(new JsonMapper().readTree(evidenceJson).path("officialUrl").asString())
                .isEqualTo("https://example.test/cancel");
    }

    /** 관리자 두 명이 동시에 서로 다른 URL로 취소를 확정해도 revision은 한 번만 오르고 첫 근거가 보존된다. */
    @Test
    void concurrentCancellationsByTwoAdministratorsKeepFirstEvidence() throws Exception {
        long id = announcement();
        String firstToken = token("ADMIN");
        long firstAdminId = jdbc.queryForObject(
                "select id from member where role = 'ADMIN' order by id desc limit 1", Long.class);
        String secondToken = token("ADMIN");
        String firstBody = """
                {"officialUrl":"https://example.test/cancel-first","publishedOn":"2026-12-16","entireNotice":true}""";
        String secondBody = """
                {"officialUrl":"https://example.test/cancel-second","publishedOn":"2026-12-16","entireNotice":true}""";

        // 공고 행을 먼저 잠가 두 요청이 원천 잠금에서 대기하는 순서를 고정하고, 첫 번째 요청이 먼저 확정되게 합니다.
        try (var c = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            c.setAutoCommit(false);
            c.createStatement().execute("select 1 from announcement where id = " + id + " for update");
            var first = cancelAsync(id, firstToken, firstBody);
            waitBlocked(1);
            var second = cancelAsync(id, secondToken, secondBody);
            waitBlocked(2);
            c.commit();
            assertThat(first.get()).isEqualTo(204);
            assertThat(second.get()).isEqualTo(204);
        }

        assertThat(status(id)).isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id))
                .isEqualTo(2L);
        var saved = new JsonMapper().readTree(jdbc.queryForObject(
                "select cancellation_evidence::text from announcement where id = ?", String.class, id));
        assertThat(saved.path("confirmedByAdministratorId").asLong()).isEqualTo(firstAdminId);
        assertThat(saved.path("officialUrl").asString()).isEqualTo("https://example.test/cancel-first");
    }

    private void waitBlocked(int count) throws Exception {
        for (int i = 0; i < 200; i++) {
            if (jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock'", Integer.class) >= count) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("요청이 잠금에서 대기하지 않았습니다.");
    }

    private CompletableFuture<Integer> cancelAsync(long id, String tokenValue, String body) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return cancel(id, tokenValue, body).statusCode();
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
    }

    private tools.jackson.databind.JsonNode detail(long id) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/announcements/" + id))
                .header("Origin", ORIGIN)
                .GET()
                .build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return new JsonMapper().readTree(response.body());
    }

    private String status(long id) {
        return jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id);
    }

    private long announcement() {
        String key = UUID.randomUUID().toString();
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', 'SEOUL', date '2026-12-10', 'ACTIVE', 1, ?, now(), now())
                returning id""", Long.class, key, key, key);
    }

    private String token(String role) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String credentials = "\"email\":\"" + email + "\",\"password\":\"fixture\"";
        assertThat(post("/auth/signup", null, "{" + credentials
                + ",\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
        jdbc.update("update member set role = ? where email = ?", role, email);
        var login = post("/auth/login", null, "{" + credentials + "}");
        assertThat(login.statusCode()).isEqualTo(200);
        return new JsonMapper().readTree(login.body()).path("accessToken").asString();
    }

    private HttpResponse<String> cancel(long id, String token, String body) throws Exception {
        return post("/admin/announcements/" + id + "/cancellation", token, body);
    }

    private HttpResponse<String> post(String path, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", ORIGIN).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
