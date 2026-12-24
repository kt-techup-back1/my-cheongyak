package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.origin=http://localhost:8080",
        "my-cheongyak.rate-limit.policies.signup.requests=100",
        "my-cheongyak.rate-limit.policies.auth.requests=100"})
@ActiveProfiles("test")
class MemberInterestIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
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

    private static final JsonMapper JSON = new JsonMapper();
    private static final String APPLIED = "{\"status\":\"APPLIED\",\"bookmarked\":true}";

    @Test
    void concurrentAndRepeatedSavesKeepOneRow() throws Exception {
        String owner = token();
        long id = announcement();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return save(owner, id, APPLIED);
            });
            var second = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return save(owner, id, APPLIED);
            });
            assertThat(first.get(30, TimeUnit.SECONDS).path("announcementId").asString()).isEqualTo(Long.toString(id));
            assertThat(second.get(30, TimeUnit.SECONDS).path("bookmarked").asBoolean()).isTrue();
        }
        var updated = save(owner, id, "{\"status\":\"WON\"}");
        assertThat(updated.path("status").asString()).isEqualTo("WON");
        assertThat(updated.path("bookmarked").asBoolean()).isTrue();
        assertThat(rows(id)).isOne();
        assertThat(save(owner, announcement(), "{\"status\":\"PLANNED\"}").get("bookmarked").asBoolean()).isFalse();
    }

    @Test
    void unbookmarkKeepsApplicationStateAndIsMemberScoped() throws Exception {
        String owner = token();
        String other = token();
        long id = announcement();
        save(owner, id, APPLIED);
        assertThat(list(other, "").path("totalElements").asLong()).isZero();
        assertThat(list(other, "?view=APPLICATIONS").path("totalElements").asLong()).isZero();
        remove(other, id);
        assertThat(list(owner, "").path("totalElements").asLong()).isOne();
        save(other, id, APPLIED);
        remove(owner, id);
        var applications = list(owner, "?view=APPLICATIONS");
        var item = applications.path("items").get(0);
        assertThat(item.get("status").asString()).isEqualTo("APPLIED");
        assertThat(item.get("bookmarked").asBoolean()).isFalse();
        assertThat(item.get("updatedAt").asString()).isNotBlank();
        remove(owner, id);
        assertThat(list(owner, "?view=APPLICATIONS")).isEqualTo(applications);
        assertThat(list(owner, "").get("totalElements").asLong()).isZero();
        assertThat(list(other, "").get("totalElements").asLong()).isOne();
        assertThat(rows(id)).isEqualTo(2);
    }

    @Test
    void acceptsMaximumJpaOffsetAndRejectsLargerOffsets() throws Exception {
        String owner = token();
        save(owner, announcement(), APPLIED);
        var page = list(owner, "?page=" + Integer.MAX_VALUE + "&size=1");
        assertThat(page.get("page").asInt()).isEqualTo(Integer.MAX_VALUE);
        assertThat(page.get("items").size()).isZero();
        assertThat(page.get("totalElements").asLong()).isOne();

        for (String query : List.of("?page=1073741824&size=2", "?page=2147483647&size=50")) {
            var response = send("GET", "/interests" + query, owner, null);
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("INVALID_REQUEST");
        }
    }

    @Test
    void deleteWithoutTokenLeavesBookmarkUnchanged() throws Exception {
        String owner = token();
        long id = announcement();
        save(owner, id, APPLIED);
        var before = list(owner, "");

        var response = send("DELETE", "/interests/" + id, null, null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(list(owner, "")).isEqualTo(before);
    }

    @Test
    void crossOriginDeleteRequiresBearerTokenAndPreservesApplicationState() throws Exception {
        String owner = token();
        long id = announcement();
        save(owner, id, APPLIED);
        var before = list(owner, "");
        String path = "/interests/" + id;
        String origin = "https://untrusted.example.test";

        var anonymous = send("DELETE", path, null, null, origin);
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(JSON.readTree(anonymous.body()).get("code").asString()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(list(owner, "")).isEqualTo(before);

        // 쿠키를 사용하지 않는 회원 API는 Origin과 무관하게 Bearer 토큰으로 인증합니다.
        assertThat(send("DELETE", path, owner, null, origin).statusCode()).isEqualTo(204);
        assertThat(list(owner, "").get("totalElements").asLong()).isZero();
        var record = list(owner, "?view=APPLICATIONS").get("items").get(0);
        assertThat(record.get("status").asString()).isEqualTo("APPLIED");
        assertThat(record.get("bookmarked").asBoolean()).isFalse();
    }

    @Test
    void missingAnnouncementDoesNotCreateAnInterest() throws Exception {
        var response = send("PUT", "/interests/" + Long.MAX_VALUE, token(), APPLIED);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(rows(Long.MAX_VALUE)).isZero();
    }

    @Test
    void viewsFilterBeforePagingAndOrderByUpdateTimeThenId() throws Exception {
        String owner = token();
        long planned = announcement();
        long applied = announcement();
        long won = announcement();
        long lost = announcement();
        long interested = announcement();
        save(owner, planned, "{\"status\":\"PLANNED\"}");
        save(owner, applied, APPLIED);
        save(owner, won, "{\"status\":\"WON\"}");
        save(owner, lost, "{\"status\":\"NOT_WON\"}");
        save(owner, interested, "{\"status\":\"INTERESTED\",\"bookmarked\":true}");
        jdbc.update("""
                update member_interest set updated_at = case when announcement_id = ?
                    then now() else now() - interval '1 day' end
                where announcement_id in (?, ?, ?, ?, ?)
                """, planned, planned, applied, won, lost, interested);

        var first = list(owner, "?view=APPLICATIONS&size=2");
        assertThat(first.get("totalElements").asLong()).isEqualTo(4);
        assertThat(first.get("items").size()).isEqualTo(2);
        assertThat(first.at("/items/0/status").asString()).isEqualTo("PLANNED");
        assertThat(first.at("/items/1/status").asString()).isEqualTo("NOT_WON");
        var next = list(owner, "?view=APPLICATIONS&page=1&size=2");
        assertThat(next.get("page").asInt()).isOne();
        assertThat(next.get("size").asInt()).isEqualTo(2);
        assertThat(next.at("/items/0/status").asString()).isEqualTo("WON");
        assertThat(next.at("/items/1/status").asString()).isEqualTo("APPLIED");
        var bookmarks = list(owner, "?view=BOOKMARKED&page=1&size=1");
        assertThat(bookmarks.get("totalElements").asLong()).isEqualTo(2);
        assertThat(bookmarks.at("/items/0/status").asString()).isEqualTo("APPLIED");
        assertThat(list(owner, "").at("/items/0/status").asString()).isEqualTo("INTERESTED");
    }

    private int rows(long id) {
        return jdbc.queryForObject("select count(*) from member_interest where announcement_id = ?", Integer.class, id);
    }

    private JsonNode list(String token, String query) throws Exception {
        var response = send("GET", "/interests" + query, token, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private JsonNode save(String token, long id, String body) throws Exception {
        var response = send("PUT", "/interests/" + id, token, body);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private void remove(String token, long id) throws Exception {
        assertThat(send("DELETE", "/interests/" + id, token, null).statusCode()).isEqualTo(204);
    }

    private long announcement() {
        String key = UUID.randomUUID().toString();
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', 'SEOUL', date '2026-12-10', 'ACTIVE', 1, ?, now(), now())
                returning id""", Long.class, key, key, key);
    }

    private String token() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String credentials = "\"email\":\"" + email + "\",\"password\":\"fixture\"";
        assertThat(send("POST", "/auth/signup", null, "{" + credentials
                + ",\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
        var login = send("POST", "/auth/login", null, "{" + credentials + "}");
        assertThat(login.statusCode()).isEqualTo(200);
        return JSON.readTree(login.body()).path("accessToken").asString();
    }

    private HttpResponse<String> send(String method, String path, String token, String body) throws Exception {
        return send(method, path, token, body, ORIGIN);
    }

    private HttpResponse<String> send(String method, String path, String token, String body, String origin)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", origin).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
