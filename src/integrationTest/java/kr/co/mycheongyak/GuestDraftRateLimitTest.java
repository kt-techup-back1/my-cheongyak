package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** DB를 비워도 IP별 버킷은 남으므로 테스트마다 컨텍스트를 닫아 한도를 격리합니다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.rate-limit.policies.write.requests=1",
        "my-cheongyak.rate-limit.policies.write.period=1h",
        "my-cheongyak.rate-limit.policies.compute.requests=2",
        "my-cheongyak.rate-limit.policies.compute.period=1h"
})
@ActiveProfiles("test")
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class GuestDraftRateLimitTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String DRAFT = "/api/v1/guest/draft";
    private static final String ELIGIBILITY = "/api/v1/announcements/1024/supplies/2050/eligibility";
    private static final JsonMapper JSON = new JsonMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
    }

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void clearDrafts() {
        jdbc.update("delete from guest_draft");
    }

    /** 정상 분석이 조기에 차단되거나 한도를 넘어 성공하면 compute 정책 연결을 확인합니다. */
    @Test
    void limitsEligibilityAfterTwoSuccessfulAnalyses() throws Exception {
        // Given: 문래 공고와 공급에 유효한 초안을 연결합니다.
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(jdbc.getDataSource());
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(jdbc.getDataSource());
        String cookie = createDraft(boundaryAnswers());
        var analysis = request(ELIGIBILITY).header("Cookie", cookie)
                .POST(HttpRequest.BodyPublishers.noBody()).build();

        // When: 같은 IP와 쿠키로 분석 한도 두 건을 소진합니다.
        for (int attempt = 1; attempt <= 2; attempt++) {
            assertThat(send(analysis).statusCode()).as("analysis %d", attempt).isEqualTo(200);
        }

        // Then: 동일한 세 번째 요청부터 차단합니다.
        assertRateLimited(send(analysis));
    }

    /** 거절된 쓰기가 저장소까지 도달하면 어떤 HTTP 메서드가 행을 바꿨는지 확인합니다. */
    @Test
    void preservesDraftsAfterEachRejectedWrite() throws Exception {
        // Given: 초안 한 건을 생성해 쓰기 한도를 소진합니다.
        String cookie = createDraft("{\"birthDate\":\"1990-01-01\"}");
        var before = drafts();
        assertThat(before).hasSize(1);

        // When: 쿠키 없는 신규 생성, 다른 답변으로 교체, 기존 초안 삭제를 시도합니다.
        var create = request(DRAFT).POST(jsonBody("{\"birthDate\":\"1995-01-01\"}")).build();
        var replace = request(DRAFT).header("Cookie", cookie)
                .PUT(jsonBody("{\"birthDate\":null}")).build();
        var delete = request(DRAFT).header("Cookie", cookie).DELETE().build();

        // Then: 각 거절 직후 전체 행을 비교해 중간 변경도 잡습니다.
        for (var write : List.of(create, replace, delete)) {
            assertRateLimited(send(write));
            assertThat(drafts()).as("guest_draft after %s", write.method()).isEqualTo(before);
        }
    }

    private List<Map<String, Object>> drafts() {
        return jdbc.queryForList("""
                select id, answers::text as answers, created_at, expires_at
                from guest_draft order by id
                """);
    }

    private static String boundaryAnswers() throws IOException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            for (var scenario : JSON.readTree(input).required("scenarios")) {
                if ("seoulAtBoundary".equals(scenario.path("case").asString())) {
                    return JSON.writeValueAsString(scenario.required("answers"));
                }
            }
        }
        throw new AssertionError("Missing seoulAtBoundary in fixtures/s03.json");
    }

    private String createDraft(String answers) throws IOException, InterruptedException {
        var response = send(request(DRAFT).POST(jsonBody(answers)).build());
        assertThat(response.statusCode()).isEqualTo(201);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Origin", ORIGIN).header("Content-Type", "application/json");
    }

    private static HttpRequest.BodyPublisher jsonBody(String body) {
        return HttpRequest.BodyPublishers.ofString(body);
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void assertRateLimited(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.request().method()).isEqualTo(429);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(response.headers().firstValue("Retry-After").orElseThrow()).matches("[1-9][0-9]*");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
    }
}
