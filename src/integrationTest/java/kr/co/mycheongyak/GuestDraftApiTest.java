package kr.co.mycheongyak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;


/**
 * 비회원 초안 API 4개를 HTTP로 확인하는 테스트입니다(담당: 심민승).
 * <p>HTTP 호출은 {@code FirstIntegrationTest}의 request·verifyError를 참고합니다.
 * 쓰기 요청에는 Origin 헤더(위 설정의 http://localhost:8080)를 넣고, 응답 Set-Cookie의 이름=값을 다음 요청의 Cookie 헤더로 보냅니다.
 * 시작할 때 guest_draft를 비우며, 답변은 가상 값만 씁니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class GuestDraftApiTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-08T00:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW.toInstant(), ZoneOffset.UTC);
        }
    }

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

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    /** 첫 저장은 201과 쿠키를 주고, 같은 브라우저가 또 만들면 409 GUEST_DRAFT_EXISTS인지 확인합니다. */
    @Test
    void createsDraftOnceAndIssuesCookie() throws Exception {
        jdbc.update("DELETE FROM guest_draft");

        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();
        var json = JsonMapper.builder().build();
        String payload = "{\"birthDate\":null}";

        // 첫 저장 요청에서 응답과 쿠키를 확인한다.
        var firstRequest = HttpRequest.newBuilder(url)
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        var first = client.send(firstRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        var firstBody = json.readTree(first.body());
        assertThat(firstBody.get("answers").get("birthDate").isNull()).isTrue();
        assertThat(firstBody.hasNonNull("expiresAt")).isTrue();
        assertThat(firstBody.has("token")).isFalse();

        String setCookie = first.headers().firstValue("Set-Cookie").orElseThrow();
        var cookie = HttpCookie.parse(setCookie).get(0);
        assertThat(cookie.getName()).isEqualTo("mycheongyak_draft");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/api/v1");
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.getMaxAge()).isBetween(1L, 604800L);
        assertThat(setCookie.contains("SameSite=Lax")).isTrue();

        // 발급받은 쿠키를 두 번째 저장 요청에 보낸다.
        var secondRequest = HttpRequest.newBuilder(url)
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json")
                .header("Cookie", cookie.getName() + "=" + cookie.getValue())
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        var second = client.send(secondRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(json.readTree(second.body()).get("code").asText())
                .isEqualTo("GUEST_DRAFT_EXISTS");
        assertThat(second.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM guest_draft", Long.class))
                .isEqualTo(1L);
    }
    /** 만료된 쿠키를 가진 사람은 409에 막히지 않고 새 초안을 만들 수 있는지 확인합니다. */
    @Test
    void createsDraftAgainWhenCookieHasExpired() throws Exception {
        jdbc.update("DELETE FROM guest_draft");

        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();
        String payload = "{\"birthDate\":null}";

        var firstRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build();
        var first = client.send(firstRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(first.statusCode()).isEqualTo(201);

        String setCookie = first.headers().firstValue("Set-Cookie").orElseThrow();
        var cookie = HttpCookie.parse(setCookie).get(0);

        int updatedRows = jdbc.update("""
                UPDATE guest_draft
                SET created_at = ?, expires_at = ?
                """, NOW.minusHours(169), NOW.minusHours(1));
        assertThat(updatedRows).isEqualTo(1);

        var secondRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .header("Cookie", cookie.getName() + "=" + cookie.getValue())
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build();
        var second = client.send(secondRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(second.statusCode()).isEqualTo(201);

        String secondSetCookie = second.headers().firstValue("Set-Cookie").orElseThrow();
        var newCookie = HttpCookie.parse(secondSetCookie).get(0);
        assertThat(newCookie.getValue()).isNotEqualTo(cookie.getValue());
    }
    /** 두 브라우저가 각자 자기 답변만 불러오는지 확인합니다. */
    @Test
    void restoresOnlyTheDraftMatchingEachCookie() throws Exception {
        jdbc.update("DELETE FROM guest_draft");

        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();

        String firstPayload = "{\"birthDate\":\"1990-01-01\"}";
        String secondPayload = "{\"birthDate\":\"1995-01-01\"}";

        var firstRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(firstPayload))
            .build();
        var first = client.send(firstRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(first.statusCode()).isEqualTo(201);
        String firstSetCookie = first.headers().firstValue("Set-Cookie").orElseThrow();
        var firstCookie = HttpCookie.parse(firstSetCookie).get(0);

        var secondRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(secondPayload))
            .build();
        var second = client.send(secondRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(second.statusCode()).isEqualTo(201);
        String secondSetCookie = second.headers().firstValue("Set-Cookie").orElseThrow();
        var secondCookie = HttpCookie.parse(secondSetCookie).get(0);

        var firstLookup = HttpRequest.newBuilder(url)
            .header("Cookie", firstCookie.getName() + "=" + firstCookie.getValue())
            .GET()
            .build();
        var firstResult = client.send(firstLookup, HttpResponse.BodyHandlers.ofString());

        var secondLookup = HttpRequest.newBuilder(url)
            .header("Cookie", secondCookie.getName() + "=" + secondCookie.getValue())
            .GET()
            .build();
        var secondResult = client.send(secondLookup, HttpResponse.BodyHandlers.ofString());

        assertThat(firstResult.statusCode()).isEqualTo(200);
        assertThat(secondResult.statusCode()).isEqualTo(200);

        var json = JsonMapper.builder().build();
        assertThat(json.readTree(firstResult.body()).path("answers").path("birthDate").asText())
            .isEqualTo("1990-01-01");
        assertThat(json.readTree(secondResult.body()).path("answers").path("birthDate").asText())
            .isEqualTo("1995-01-01");
    } // 두 브라우저 격리 테스트 끝

        /** "모름(null)"으로 보낸 값과 아예 안 보낸 값이 저장 후에도 구분되는지 확인합니다. */
        @Test
        void preservesOmittedAndExplicitNullAnswers() throws Exception {
            jdbc.update("DELETE FROM guest_draft");

            var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
            var client = HttpClient.newHttpClient();
            var json = JsonMapper.builder().build();

            String payload = "{\"birthDate\":null}";
            var createRequest = HttpRequest.newBuilder(url)
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
            var created = client.send(createRequest, HttpResponse.BodyHandlers.ofString());

            assertThat(created.statusCode()).isEqualTo(201);
            var createdAnswers = json.readTree(created.body()).path("answers");
            assertThat(createdAnswers.has("residence")).isFalse();
            assertThat(createdAnswers.path("birthDate").isNull()).isTrue();

            String setCookie = created.headers().firstValue("Set-Cookie").orElseThrow();
            var cookie = HttpCookie.parse(setCookie).get(0);
            var lookupRequest = HttpRequest.newBuilder(url)
                .header("Cookie", cookie.getName() + "=" + cookie.getValue())
                .GET()
                .build();
            var restored = client.send(lookupRequest, HttpResponse.BodyHandlers.ofString());

            assertThat(restored.statusCode()).isEqualTo(200);
            var restoredAnswers = json.readTree(restored.body()).path("answers");
            assertThat(restoredAnswers.has("residence")).isFalse();
            assertThat(restoredAnswers.path("birthDate").isNull()).isTrue();
        }

    /** 불러오기·전체 교체를 해도 만료 시각이 늘어나지 않고, 교체 뒤 옛 답변이 남지 않는지 확인합니다. */
    @Test
    void restoresAndReplacesWithoutExtendingExpiry() throws Exception {

        // Given: 일부 값은 null(예: overseasStayExceeded), 일부 키는 생략(예: subscriptionAccount)한 답변으로 초안을 만들고
        //   쿠키와 expiresAt을 기억한다.
        String originalAnswers = "{\"birthDate\":\"1990-01-01\",\"subscriptionAccount\":null}";
        String replacementAnswers = "{\"birthDate\":null}";

        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();

        var createRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(originalAnswers))
            .build();

        var createResponse = client.send(createRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(createResponse.statusCode()).isEqualTo(201);

        String setCookie = createResponse.headers().firstValue("Set-Cookie").orElseThrow();
        var cookie = HttpCookie.parse(setCookie).get(0);
        String cookieHeader = cookie.getName() + "=" + cookie.getValue();

        var json = JsonMapper.builder().build();
        String originalExpiresAt = json.readTree(createResponse.body()).path("expiresAt").asText();
        assertThat(originalExpiresAt).isNotBlank();
        // When: GET → 다른 답변으로 PUT(Origin·쿠키) → 다시 GET 순으로 호출한다.
        var beforeReplaceRequest = HttpRequest.newBuilder(url)
            .header("Cookie", cookieHeader)
            .GET()
            .build();

        var beforeReplaceResponse = client.send(beforeReplaceRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(beforeReplaceResponse.statusCode()).isEqualTo(200);
        assertThat(beforeReplaceResponse.headers().firstValue("Cache-Control").orElse(""))
            .contains("no-store");

        var beforeReplaceBody = json.readTree(beforeReplaceResponse.body());
        assertThat(beforeReplaceBody.path("answers")).isEqualTo(json.readTree(originalAnswers));
        assertThat(beforeReplaceBody.path("expiresAt").asText()).isEqualTo(originalExpiresAt);

        var replaceRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Cookie", cookieHeader)
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(replacementAnswers))
            .build();

        var replaceResponse = client.send(replaceRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(replaceResponse.statusCode()).isEqualTo(200);
        assertThat(replaceResponse.headers().firstValue("Cache-Control").orElse(""))
            .contains("no-store");
        assertThat(replaceResponse.headers().firstValue("Set-Cookie")).isEmpty();

        var replaceBody = json.readTree(replaceResponse.body());
        assertThat(replaceBody.path("answers")).isEqualTo(json.readTree(replacementAnswers));
        assertThat(replaceBody.path("expiresAt").asText()).isEqualTo(originalExpiresAt);

        var afterReplaceResponse = client.send(beforeReplaceRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(afterReplaceResponse.statusCode()).isEqualTo(200);
        assertThat(afterReplaceResponse.headers().firstValue("Cache-Control").orElse(""))
            .contains("no-store");

        var afterReplaceBody = json.readTree(afterReplaceResponse.body());
        assertThat(afterReplaceBody.path("answers")).isEqualTo(json.readTree(replacementAnswers));
        assertThat(afterReplaceBody.path("expiresAt").asText()).isEqualTo(originalExpiresAt);
        // Then:
        //   - 모두 200이고 no-store다.
        //   - expiresAt은 생성 응답과 계속 같다.
        //   - answers는 보낸 JSON 그대로다. null은 null로 남고 생략한 키는 응답에도 없다.
        //   - PUT 뒤에는 이전 답변이 남지 않고 전체가 바뀐다. PUT 응답은 쿠키를 다시 발급하지 않는다.

        var replaceWithoutCookie = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(replacementAnswers))
            .build();

        var missingDraftResponse = client.send(
            replaceWithoutCookie, HttpResponse.BodyHandlers.ofString()
        );
        assertThat(missingDraftResponse.statusCode()).isEqualTo(404);

        var missingDraftBody = json.readTree(missingDraftResponse.body());
        assertThat(missingDraftBody.path("code").asText()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
        assertThat(missingDraftBody.path("message").asText()).isEqualTo("임시 입력을 찾을 수 없습니다.");
    }

    /** 초안이 없거나, 남의 것이거나, 만료됐으면 구분 없이 404 GUEST_DRAFT_NOT_FOUND인지 확인합니다. */
    @Test
    void hidesMissingForeignAndExpiredDrafts() throws Exception {
        jdbc.update("DELETE FROM guest_draft");

        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();
        var json = JsonMapper.builder().build();

        var createRequest = HttpRequest.newBuilder(url)
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"birthDate\":null}"))
                .build();
        var created = client.send(createRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).isEqualTo(201);

        var cookie = HttpCookie.parse(created.headers().firstValue("Set-Cookie").orElseThrow()).get(0);
        String validCookie = cookie.getName() + "=" + cookie.getValue();

        var validRequest = HttpRequest.newBuilder(url).header("Cookie", validCookie).GET().build();
        var valid = client.send(validRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(valid.statusCode()).isEqualTo(200);
        assertThat(json.readTree(valid.body())).isEqualTo(json.readTree(created.body()));
        assertThat(valid.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(valid.headers().firstValue("Set-Cookie")).isEmpty();

        var missingRequest = HttpRequest.newBuilder(url).GET().build();
        var missing = client.send(missingRequest, HttpResponse.BodyHandlers.ofString());

        var unknownRequest = HttpRequest.newBuilder(url)
                .header("Cookie", cookie.getName() + "=never-issued-token")
                .GET()
                .build();
        var unknown = client.send(unknownRequest, HttpResponse.BodyHandlers.ofString());

        // 테스트용 답변의 생성·만료 시각을 함께 옮겨 168시간 간격을 유지한다.
        jdbc.update("""
                UPDATE guest_draft
                SET created_at = ?, expires_at = ?
                """, NOW.minusHours(169), NOW.minusHours(1));
        var expired = client.send(validRequest, HttpResponse.BodyHandlers.ofString());

        var expectedError = json.readTree(missing.body());
        assertThat(expectedError.get("code").asText()).isEqualTo("GUEST_DRAFT_NOT_FOUND");

        for (var response : java.util.List.of(missing, unknown, expired)) {
            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(json.readTree(response.body())).isEqualTo(expectedError);
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        }
    }

    /** 만료되었거나 모르는 쿠키로는 초안을 수정할 수 없는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectsPutForExpiredOrUnknownCookie(boolean expiresAtRequestTime) throws Exception {
        jdbc.update("DELETE FROM guest_draft");
        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();
        var json = JsonMapper.builder().build();
        String originalAnswers = "{\"birthDate\":\"1990-01-01\"}";
        var createRequest = HttpRequest.newBuilder(url)
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(originalAnswers))
                .build();
        var created = client.send(createRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).isEqualTo(201);
        var cookie = HttpCookie.parse(created.headers().firstValue("Set-Cookie").orElseThrow()).get(0);

        String token = "never-issued-token";
        OffsetDateTime expectedExpiry = OffsetDateTime.parse(json.readTree(created.body()).path("expiresAt").asText());
        if (expiresAtRequestTime) {
            assertThat(jdbc.update("""
                    UPDATE guest_draft SET created_at = ?, expires_at = ?
                    """, NOW.minusHours(168), NOW)).isEqualTo(1);
            token = cookie.getValue();
            expectedExpiry = NOW;
        }

        var replaceRequest = HttpRequest.newBuilder(url)
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json")
                .header("Cookie", cookie.getName() + "=" + token)
                .PUT(HttpRequest.BodyPublishers.ofString("{\"birthDate\":null}"))
                .build();
        var replaced = client.send(replaceRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(replaced.statusCode()).isEqualTo(404);
        assertThat(json.readTree(replaced.body()).path("code").asText()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
        String storedAnswers = jdbc.queryForObject("SELECT answers::text FROM guest_draft", String.class);
        var storedExpiry = jdbc.queryForObject("SELECT expires_at FROM guest_draft",
                (row, index) -> row.getObject("expires_at", OffsetDateTime.class));
        assertThat(json.readTree(storedAnswers)).isEqualTo(json.readTree(originalAnswers));
        assertThat(storedExpiry).isEqualTo(expectedExpiry);
    }

    /** 미래 생년월일은 첫 통합 답변과 확장 답변 모두 400이고, 새로 저장하거나 기존 초안을 바꾸지 않는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"birthDate\":\"2026-12-09\"}", "{\"birthDate\":\"2026-12-09\",\"ownsHome\":false}"})
    void rejectsFutureBirthDateWithoutSaving(String futureAnswers) throws Exception {
        jdbc.update("DELETE FROM guest_draft");
        var client = HttpClient.newHttpClient();
        var json = JsonMapper.builder().build();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/guest/draft"))
                .header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json");
        var future = HttpRequest.BodyPublishers.ofString(futureAnswers);

        var rejected = client.send(request.copy().POST(future).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(json.readTree(rejected.body()).path("code").asText()).isEqualTo("INVALID_REQUEST");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM guest_draft", Long.class)).isZero();

        String today = "{\"birthDate\":\"2026-12-08\"}";
        var created = client.send(request.copy().POST(HttpRequest.BodyPublishers.ofString(today)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).isEqualTo(201);
        var cookie = HttpCookie.parse(created.headers().firstValue("Set-Cookie").orElseThrow()).get(0);
        var replaced = client.send(request.copy().header("Cookie", cookie.getName() + "=" + cookie.getValue())
                .PUT(future).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(replaced.statusCode()).isEqualTo(400);
        assertThat(json.readTree(jdbc.queryForObject("SELECT answers::text FROM guest_draft", String.class)))
                .isEqualTo(json.readTree(today));
    }

    /** 삭제를 여러 번 하거나 쿠키 없이 해도 204이고, 다른 사람의 초안은 남는지 확인합니다. */
    @Test
    void deletesIdempotently() throws Exception {

        // Given: 서로 다른 초안 A, B를 만들어 두 쿠키를 보관한다.
        var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");
        var client = HttpClient.newHttpClient();
        String originalAnswers = "{\"birthDate\":\"1990-01-01\"}";

        var createRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(originalAnswers))
            .build();

        var createResponse = client.send(createRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(createResponse.statusCode()).isEqualTo(201);

        String setCookie = createResponse.headers().firstValue("Set-Cookie").orElseThrow();
        var cookie = HttpCookie.parse(setCookie).get(0);
        String cookieHeader = cookie.getName() + "=" + cookie.getValue();
        var createOtherRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"birthDate\":\"1995-01-01\"}"))
            .build();

        var createOtherResponse = client.send(createOtherRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(createOtherResponse.statusCode()).isEqualTo(201);

        var otherCookie = HttpCookie.parse(
            createOtherResponse.headers().firstValue("Set-Cookie").orElseThrow()
        ).get(0);
        String otherCookieHeader = otherCookie.getName() + "=" + otherCookie.getValue();
        // When: Origin을 넣어 DELETE를 A 쿠키로 두 번, 쿠키 없이 한 번 호출한다.
        var deleteRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .header("Cookie", cookieHeader)
            .DELETE()
            .build();

        var deleteResponse = client.send(deleteRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(deleteResponse.statusCode()).isEqualTo(204);
        assertThat(deleteResponse.body()).isEmpty();

        var repeatedResponse = client.send(deleteRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(repeatedResponse.statusCode()).isEqualTo(204);
        assertThat(repeatedResponse.body()).isEmpty();

        var deleteWithoutCookieRequest = HttpRequest.newBuilder(url)
            .header("Origin", "http://localhost:8080")
            .DELETE()
            .build();

        var withoutCookieResponse = client.send(
            deleteWithoutCookieRequest, HttpResponse.BodyHandlers.ofString()
        );
        assertThat(withoutCookieResponse.statusCode()).isEqualTo(204);
        assertThat(withoutCookieResponse.body()).isEmpty();
        assertThat(setCookie.split(";\\s*")).contains("SameSite=Lax");
        for (var response : List.of(deleteResponse, repeatedResponse, withoutCookieResponse)) {
            assertThat(response.headers().firstValue("Cache-Control").orElse(""))
                .contains("no-store");

            String expiredSetCookie = response.headers().firstValue("Set-Cookie").orElseThrow();
            var expiredCookie = HttpCookie.parse(expiredSetCookie).get(0);
            assertThat(expiredCookie.getName()).isEqualTo(cookie.getName());
            assertThat(expiredCookie.getPath()).isEqualTo(cookie.getPath());
            assertThat(expiredCookie.getMaxAge()).isZero();
            assertThat(expiredCookie.getSecure()).isEqualTo(cookie.getSecure()).isTrue();
            assertThat(expiredCookie.isHttpOnly()).isEqualTo(cookie.isHttpOnly()).isTrue();
            assertThat(expiredSetCookie.split(";\\s*")).contains("SameSite=Lax");
        }

        var lookupA = HttpRequest.newBuilder(url).header("Cookie", cookieHeader).GET().build();
        var lookupB = HttpRequest.newBuilder(url).header("Cookie", otherCookieHeader).GET().build();

        assertThat(client.send(lookupA, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
        assertThat(client.send(lookupB, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);

        // Then:
        //   - 세 번 모두 204이고 no-store다.
        //   - 만료 쿠키는 생성 쿠키와 이름·Path·보안 속성이 같다.
        //   - guest_draft에는 B의 1행만 남는다. A 쿠키의 GET은 404, B 쿠키의 GET은 200이다.

    }
}
