package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 자격 분석 API를 HTTP로 확인하는 테스트입니다(담당: 박상민).
 * <p>{@code FirstIntegrationTest}처럼 fixtures/munrae.sql과 announcement-detail-variants.sql을 넣습니다.
 * 초안은 POST /api/v1/guest/draft로 만들고, 응답 Set-Cookie의 이름=값을 Cookie 헤더로 보냅니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class EligibilityApiTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String ANNOUNCEMENTS = "/api/v1/announcements";
    private static final String ELIGIBILITY = ANNOUNCEMENTS + "/1024/supplies/2050/eligibility";
    private static final String CONTRACT_RESPONSES =
            "/paths/~1announcements~1{announcementId}~1supplies~1{supplyId}~1eligibility/post/responses";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static JsonNode contractResponses;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
    }

    @BeforeAll
    static void setupFixtures(@Autowired DataSource dataSource) throws IOException {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(dataSource);
        try (var input = new ClassPathResource("contracts/openapi-first-integration.yaml").getInputStream()) {
            contractResponses = new YAMLMapper().readTree(input).requiredAt(CONTRACT_RESPONSES);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    @BeforeEach
    void clearDrafts() {
        jdbc.update("delete from guest_draft");
    }

    /** 입력한 초안이 없거나 만료된 사람에게는 공고를 읽기 전에 404 GUEST_DRAFT_NOT_FOUND를 주는지 확인합니다. */
    @Test
    void requiresActiveDraftBeforeReadingTheNotice() throws IOException, InterruptedException {
        assertNotFound(post(ELIGIBILITY, null, null), "missingDraft");
        assertNotFound(post(ANNOUNCEMENTS + "/999999/supplies/2050/eligibility", null, null),
                "missingDraft");

        String cookie = createDraft();
        assertThat(jdbc.update("""
                update guest_draft
                set created_at = now() - interval '169 hours', expires_at = now() - interval '1 hour'
                """)).isEqualTo(1);
        assertNotFound(post(ELIGIBILITY, cookie, null), "missingDraft");
    }

    /** 다른 공고의 공급·주택형으로 자격 분석을 요청하면 404인지 확인합니다. */
    @Test
    void rejectsSupplyOrHousingModelOutsideTheNotice() throws IOException, InterruptedException {
        String cookie = createDraft();

        assertNotFound(post(ANNOUNCEMENTS + "/1024/supplies/2059/eligibility", cookie, null),
                "missingSupply");
        assertNotFound(post(ELIGIBILITY + "?housingModelId=3109", cookie, null), "missingSupply");
    }

    /** 주택형을 고르지 않은 분석 응답이 API 명세의 예시와 같은지 확인합니다. */
    @Test
    void returnsTheOpenApiExampleWithoutASelectedHousingModel() throws IOException, InterruptedException {
        var expected = contractResponses.requiredAt("/200/content/application~1json/example");

        assertContractResponse(post(ELIGIBILITY, createDraft(), null), 200, expected);
    }

    /** 답변을 고치고 다시 분석하면 옛 답변이 아닌 최신 답변이 반영되는지 확인합니다(예치금 충족 → 미충족). */
    @Test
    void returnsNeedsReviewWithLatestAnswers() throws IOException, InterruptedException {
        String cookie = createDraft();
        String path = ELIGIBILITY + "?housingModelId=3101";
        var detail = send(HttpRequest.newBuilder(uri(ANNOUNCEMENTS + "/1024")).GET().build());
        assertThat(detail.statusCode()).isEqualTo(200);
        long revision = JSON.readTree(detail.body()).required("announcementRevision").asLong();
        assertThat(revision).isPositive();

        var before = assertAnalysis(post(path, cookie, null), revision);
        assertThat(depositCheck(before).required("status").asString()).isEqualTo("MET");

        var replacement = HttpRequest.newBuilder(uri("/api/v1/guest/draft"))
                .header("Origin", ORIGIN)
                .header("Cookie", cookie)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(answersFor("depositOneWonShort")))
                .build();
        assertThat(send(replacement).statusCode()).as("draft replacement status").isEqualTo(200);

        var after = assertAnalysis(post(path, cookie, null), revision);
        assertThat(depositCheck(after).required("status").asString()).isEqualTo("NOT_MET");
        assertThat(assertAnalysis(post(path, cookie, null), revision)).isEqualTo(after);
    }

    private String createDraft() throws IOException, InterruptedException {
        var response = post("/api/v1/guest/draft", null, answersFor("seoulAtBoundary"));
        assertThat(response.statusCode()).as("draft creation status").isEqualTo(201);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static String answersFor(String caseName) throws IOException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            for (var scenario : JSON.readTree(input).path("scenarios")) {
                if (caseName.equals(scenario.path("case").asString())) {
                    return JSON.writeValueAsString(scenario.required("answers"));
                }
            }
        }
        throw new AssertionError("fixtures/s03.json에 " + caseName + " 시나리오가 없습니다.");
    }

    private HttpResponse<String> post(String path, String cookie, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri(path)).header("Origin", ORIGIN);
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return send(request.POST(body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static JsonNode assertAnalysis(HttpResponse<String> response, long revision) {
        assertThat(response.statusCode()).as("eligibility status").isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        var body = JSON.readTree(response.body());
        assertThat(body.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(body.required("rankGroup").asString()).isEqualTo("UNKNOWN");
        assertThat(body.required("score").isNull()).isTrue();
        var candidates = body.required("receiptRouteScheduleIds");
        assertThat(candidates.isArray()).isTrue();
        assertThat(candidates.size()).isZero();
        assertThat(body.required("announcementRevision").asLong()).isEqualTo(revision);
        return body;
    }

    private static JsonNode depositCheck(JsonNode analysis) {
        for (var check : analysis.required("checks")) {
            if ("SUBSCRIPTION_ACCOUNT_AMOUNT".equals(check.required("conditionCode").asString())) {
                assertThat(check.required("reason").asString()).isNotBlank();
                assertThat(check.required("evidenceUrl").asString()).isNotBlank();
                return check;
            }
        }
        throw new AssertionError("SUBSCRIPTION_ACCOUNT_AMOUNT 조건이 없습니다.");
    }

    private static void assertNotFound(HttpResponse<String> response, String exampleName) {
        var expected = contractResponses.requiredAt("/404/content/application~1json/examples")
                .required(exampleName).required("value");
        assertContractResponse(response, 404, expected);
    }

    private static void assertContractResponse(HttpResponse<String> response, int status, JsonNode expected) {
        assertThat(response.statusCode()).as("API status for %s", response.uri().getPath()).isEqualTo(status);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        // YAML과 JSON의 숫자 표현을 맞춘 뒤 응답 본문 전체를 비교합니다.
        assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(JSON.writeValueAsString(expected)));
    }
}
