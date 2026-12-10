package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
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
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * 자격 분석 API의 HTTP 인수 테스트(담당: 박상민). 초안·공고 조회 구현 뒤 실제 연결로 확인합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: {@code FirstIntegrationTest}처럼 fixtures/munrae.sql과 announcement-detail-variants.sql을 적재합니다.
 * 초안은 POST /api/v1/guest/draft로 만들고 응답 Set-Cookie의 이름=값 부분을 Cookie 헤더로 보냅니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class EligibilityApiTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String ANNOUNCEMENTS = "/api/v1/announcements";
    private static final String ELIGIBILITY = ANNOUNCEMENTS + "/1024/supplies/2050/eligibility";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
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

    @BeforeAll
    static void setupFixtures(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(dataSource);
    }

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    @BeforeEach
    void clearDrafts() {
        jdbc.update("delete from guest_draft");
    }

    /** Origin 통과 후 쿠키가 없거나 만료면 404 GUEST_DRAFT_NOT_FOUND. */
    @Test
    @Disabled("[자격 1] #62·#66 병합 뒤 활성화하고 FirstIntegrationTest의 자격 분석 501 테스트를 삭제합니다.")
    void requiresActiveDraftBeforeReadingTheNotice() throws IOException, InterruptedException {
        assertNotFound(post(ELIGIBILITY, null, null), "GUEST_DRAFT_NOT_FOUND");
        assertNotFound(post(ANNOUNCEMENTS + "/999999/supplies/2050/eligibility", null, null),
                "GUEST_DRAFT_NOT_FOUND");

        String cookie = createDraft();
        assertThat(jdbc.update("""
                update guest_draft
                set created_at = now() - interval '169 hours', expires_at = now() - interval '1 hour'
                """)).isEqualTo(1);
        assertNotFound(post(ELIGIBILITY, cookie, null), "GUEST_DRAFT_NOT_FOUND");
    }

    /** 다른 공고의 공급·주택형은 404 RESOURCE_NOT_FOUND. */
    @Test
    @Disabled("[자격 1] #62·#66 병합 뒤 활성화합니다.")
    void rejectsSupplyOrHousingModelOutsideTheNotice() throws IOException, InterruptedException {
        String cookie = createDraft();

        assertNotFound(post(ANNOUNCEMENTS + "/1024/supplies/2059/eligibility", cookie, null),
                "RESOURCE_NOT_FOUND");
        assertNotFound(post(ELIGIBILITY + "?housingModelId=3109", cookie, null), "RESOURCE_NOT_FOUND");
    }

    /** [자격 2] 답변 수정 후 재분석 → 최신 답변, NEEDS_REVIEW, 빈 후보 배열. */
    @Test
    @Disabled("[자격 2] 초안 교체([임시 3])와 공고 조회([공고 2]) 병합 뒤 작성합니다.")
    void returnsNeedsReviewWithLatestAnswers() {
        // TODO(박상민, #71): [자격 2] 같은 공고 버전 반복 요청의 결과가 같은지 확인한다.

        // Given: 표본을 적재하고 s03 seoulAtBoundary(예치금 3,000,000원)의 answers로 초안을 만든다.
        // When: POST /api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3101 을 호출한다.
        //   PUT으로 depositOneWonShort(2,999,999원)로 바꾼 뒤 같은 분석을 두 번 호출한다.
        // Then:
        //   - 200, status NEEDS_REVIEW, rankGroup UNKNOWN, score null, receiptRouteScheduleIds 빈 배열, no-store.
        //   - SUBSCRIPTION_ACCOUNT_AMOUNT 조건이 MET에서 NOT_MET으로 바뀐다(최신 답변 사용).
        //   - announcementRevision이 상세 응답의 값과 같다.
        //   - 수정 후 두 번의 응답 본문이 서로 같다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }

    private String createDraft() throws IOException, InterruptedException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            for (var scenario : JSON.readTree(input).path("scenarios")) {
                if ("seoulAtBoundary".equals(scenario.path("case").asString())) {
                    var response = post("/api/v1/guest/draft", null, JSON.writeValueAsString(scenario.required("answers")));
                    assertThat(response.statusCode()).as("draft creation status").isEqualTo(201);
                    return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
                }
            }
        }
        throw new AssertionError("fixtures/s03.json에 seoulAtBoundary 시나리오가 없습니다.");
    }

    private HttpResponse<String> post(String path, String cookie, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Origin", ORIGIN);
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return HTTP.send(request.POST(body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void assertNotFound(HttpResponse<String> response, String code) {
        assertThat(response.statusCode()).as("API status for %s", response.uri().getPath()).isEqualTo(404);
        var error = JSON.readTree(response.body());
        assertThat(error.propertyNames()).isEqualTo(Set.of("code", "message"));
        assertThat(error.path("code").asString()).isEqualTo(code);
        assertThat(error.path("message").asString()).isNotBlank();
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }
}
