package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/** 관리자 취소 확정 API를 HTTP로 확인하는 테스트입니다. 인증·입력 검증은 동작하고, 저장은 #235에서 구현합니다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.origin=http://localhost:8080",
        "mycheongyak.rate-limit.policies.signup.requests=100",
        "mycheongyak.rate-limit.policies.auth.requests=100"})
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

    /** 관리자가 취소를 확정하면 공고가 취소 상태가 되고 공식 근거가 남으며, 같은 요청을 반복해도 revision이 한 번만 오르는지 확인합니다. */
    @Test
    @Disabled("미구현: #235 관리자 취소 확정의 저장과 반복 요청")
    void administratorCancelsTheWholeNoticeOnceAndKeepsTheEvidence() {
        // TODO(강영훈, #235): 취소 확정 결과를 DB에서 확인합니다.
        //   - 공고 상태(source_status), 저장된 공식 근거, revision 값을 조회합니다.

        // Given: ACTIVE 공고와 ADMIN 토큰, 공식 게시물 URL·게시일·전체 취소 확인이 있습니다.

        // When: 같은 취소 확정 요청을 두 번 보냅니다.

        // Then: 두 번 모두 204이고 CANCELED_CONFIRMED와 근거가 저장되며 revision은 한 번만 오릅니다.
        fail("기능 구현 후 활성화합니다.");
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
            "{\"officialUrl\":\"https://example.test/c\",\"publishedOn\":\"2026-12-16\",\"entireNotice\":true,\"extra\":1}"})
    void rejectsIncompleteOrUnofficialEvidence(String body) throws Exception {
        long id = announcement();

        assertThat(cancel(id, token("ADMIN"), body).statusCode()).isEqualTo(400);

        assertThat(status(id)).isEqualTo("ACTIVE");
    }

    /** 없는 공고, 정정본으로 대체된 공고, 게시일이 미래인 요청은 거절하고 공고 상태를 바꾸지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #235 게시일·대상 공고 검증")
    void reportsUnknownAndSupersededNotices() {
        // TODO(강영훈, #235): 거절 응답과 DB 상태를 확인합니다.
        //   - 응답 코드(404·409·400)와 공고 상태가 그대로인지 함께 확인합니다.

        // Given: 없는 공고, 정정본으로 대체된 공고, 게시일이 미래인 요청이 있습니다.

        // When: ADMIN이 각각 취소 확정을 요청합니다.

        // Then: 차례로 404, 409, 400이고 공고 상태는 그대로입니다.
        fail("기능 구현 후 활성화합니다.");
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
