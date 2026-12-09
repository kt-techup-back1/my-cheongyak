package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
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
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 1차 통합 범위 전체를 실제 서버 + 실제 PostgreSQL로 검사하는 대표 통합 테스트입니다.
 *
 * <h2>무엇이 실제로 뜨나요?</h2>
 * <ul>
 *   <li>{@code @Testcontainers} + {@code @Container}: Docker로 postgres:17.12-alpine을 띄웁니다(운영과 같은 DB 종류·버전).
 *       공용 Supabase는 전혀 건드리지 않습니다.</li>
 *   <li>{@code @DynamicPropertySource}: 컨테이너가 정한 접속 주소를 Spring 설정에 주입하고 Flyway를 켜서 V1·V2 마이그레이션을 적용합니다.</li>
 *   <li>{@code @SpringBootTest(RANDOM_PORT)}: 빈 포트로 진짜 웹 서버를 띄우고, Java HttpClient로 실제 HTTP 요청을 보냅니다.
 *       그래서 보안 필터·오류 처리·JSON 변환까지 운영과 같은 경로를 통과합니다.</li>
 *   <li>{@code @BeforeAll}: 승인된 문래 표본(fixtures/munrae.sql)을 넣습니다. 일부러 두 번 실행해 Fixture가 반복 적용에도
 *       중복을 만들지 않는지 확인하고, 경계 사례용 변형 표본(announcement-detail-variants.sql)을 추가합니다.</li>
 * </ul>
 *
 * <h2>이 테스트가 잡아낸 결함(1차 감사 Mutation)</h2>
 * M1 위험 링크 노출, M2 취소 URL 무조건 노출, M3 미배정 주택형 누락, M4 누락 필드 field/cause 뒤바뀜,
 * M6 공급 정렬 뒤집힘, M7 트랜잭션 제거(지연 로딩 실패로 500). 대부분 응답 JSON 전체를 기대값과 비교하기 때문에 잡힙니다.
 *
 * <h2>실패했을 때 확인 순서</h2>
 * Docker 실행 여부 → 실패한 메서드의 기대 상태 코드와 실제 값 → 응답 본문의 code → 관련 Controller·ApiSecurity·마이그레이션.
 * 보안·계약 기대값을 바꾸어 테스트를 통과시키지 마세요. 계약 변경은 OpenAPI와 담당자 합의가 먼저입니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class FirstIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String DETAIL = "/api/v1/announcements/1024";
    private static final String GUEST = "/api/v1/guest/draft";
    private static final String ELIGIBILITY = DETAIL + "/supplies/2050/eligibility";
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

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
    static void setupFixture(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        fixture.execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(dataSource);
    }

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    /** S01: DB에서 읽은 공고 1024 상세가 OpenAPI의 승인 예시 JSON과 같고 구조 계약(AnnouncementResponseContract)을 지키는지. */
    @Test
    void s01ReturnsTheApprovedExampleThroughPostgres() throws Exception {
        assertThat(SpringBootVersion.getVersion()).isEqualTo(System.getProperty("my-cheongyak.expected-boot-version"));
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success", Long.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("show server_version_num", String.class)).isEqualTo("170012");
        assertThat(jdbc.queryForObject("select notice_no from announcement where id = 1024", String.class))
                .isEqualTo("2026000560");
        var actual = request("GET", DETAIL, null, null);
        var yaml = new YAMLMapper();
        try (var input = new ClassPathResource("contracts/openapi-first-integration.yaml").getInputStream()) {
            JsonNode expected = yaml.readTree(input)
                    .at("/paths/~1announcements~1{announcementId}/get/responses/200/content/application~1json/example");
            assertThat(actual.statusCode()).isEqualTo(200);
            // Round-trip the YAML tree so integer/decimal representations match the JSON decoder.
            assertThat(JSON.readTree(actual.body())).isEqualTo(JSON.readTree(JSON.writeValueAsString(expected)));
            AnnouncementResponseContract.verify(JSON.readTree(actual.body()));
        }
    }

    /** 형식이 틀린 공고 ID는 DB 조회 전에 400 INVALID_REQUEST. */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "092", "9223372036854775808"})
    void invalidIdsReturnContractError(String id) throws Exception {
        verifyError(request("GET", "/api/v1/announcements/" + id, null, null), 400, "INVALID_REQUEST");
    }

    /** 형식은 맞지만 없는 공고는 404 RESOURCE_NOT_FOUND. */
    @Test
    void missingIdReturnsContractError() throws Exception {
        verifyError(request("GET", "/api/v1/announcements/9223372036854775807", null, null),
                404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void detailSeparatesModelsAcrossComplexesAndUnassigned() throws Exception {
        var response = request("GET", "/api/v1/announcements/1027", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        var body = JSON.readTree(response.body());
        AnnouncementResponseContract.verify(body);
        assertThat(body.path("complexes").size()).isEqualTo(2);
        assertThat(body.at("/complexes/0/id").asString()).isEqualTo("1111");
        assertThat(body.at("/complexes/0/housingModels").size()).isEqualTo(1);
        assertThat(body.at("/complexes/0/housingModels/0/id").asString()).isEqualTo("3111");
        assertThat(body.at("/complexes/1/id").asString()).isEqualTo("1112");
        assertThat(body.at("/complexes/1/housingModels").size()).isEqualTo(1);
        assertThat(body.at("/complexes/1/housingModels/0/id").asString()).isEqualTo("3112");
        assertThat(body.path("unassignedHousingModels").size()).isEqualTo(1);
        assertThat(body.at("/unassignedHousingModels/0/id").asString()).isEqualTo("3113");
    }

    /** 목록 API: 잘못된 입력은 400이 먼저, 올바른 입력은 구현 전이라 501(작업 [공고 1]). */
    @Test
    void listValidatesAllowedFiltersBeforeReturning501() throws Exception {
        String list = "/api/v1/announcements";
        verifyError(request("GET", list + "?region=SEOUL&page=0&size=50", null, null), 501, "NOT_IMPLEMENTED");
        for (String query : Set.of("region=INCHEON", "page=-1", "size=51", "size=0", "size=1&size=2",
                "sort=title", "page=2147483648", "size=")) {
            verifyError(request("GET", list + "?" + query, null, null), 400, "INVALID_REQUEST");
        }
    }

    /**
     * 비회원 초안 API는 501이어도 no-store를 지키고, 쿠키를 발급하거나 DB에 저장하지 않는지(담당: 심민승).
     * 값은 [임시 1~4] 순서입니다. 구현한 메서드의 값만 지우고, 모두 구현하면 이 테스트를 삭제합니다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PUT", "DELETE"})
    void guestDraftReturns501WithoutPersistingOrIssuingCookies(String method) throws Exception {
        String body = Set.of("POST", "PUT").contains(method) ? "{\"birthDate\":null}" : null;
        var response = request(method, GUEST, ORIGIN, body);
        verifyError(response, 501, "NOT_IMPLEMENTED");
        assertPersonal(response);
        assertThat(jdbc.queryForObject("select count(*) from guest_draft", Long.class)).isZero();
    }

    /** Origin·입력 검사가 501보다 먼저 실행되는지(잘못된 요청이 "미구현"으로 보이지 않게). */
    @Test
    void exactOriginAndInputGuardsWinOverScaffolding() throws Exception {
        for (String origin : Set.of("null", "https://other.example", ORIGIN + "/")) {
            var response = request("POST", GUEST, origin, "{");
            verifyError(response, 403, "REQUEST_ORIGIN_REJECTED");
            assertPersonal(response);
        }
        verifyError(request("DELETE", GUEST, null, null), 403, "REQUEST_ORIGIN_REJECTED");
        for (String body : Set.of("{", "{\"birthDate\":\"2026-02-29\"}", "{\"phone\":1}", " ".repeat(16384) + "{}")) {
            var response = request("PUT", GUEST, ORIGIN, body);
            verifyError(response, 400, "INVALID_REQUEST");
            assertPersonal(response);
        }
        verifyError(request("POST", ELIGIBILITY + "?housingModelId=0", ORIGIN, null), 400, "INVALID_REQUEST");
        verifyError(request("POST", DETAIL + "/supplies/0/eligibility", ORIGIN, null), 400, "INVALID_REQUEST");
    }

    /** Origin 헤더 중복은 403, 개인 경로 밖에서는 기본 CSRF 보호가 그대로인지. */
    @Test
    void rejectsDuplicateOriginAndKeepsDefaultCsrfOnOtherRoutes() throws Exception {
        var duplicate = HttpRequest.newBuilder(URI.create("http://localhost:" + port + GUEST))
                .headers("Origin", ORIGIN, "Origin", ORIGIN, "Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        var response = HTTP.send(duplicate, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        verifyError(response, 403, "REQUEST_ORIGIN_REJECTED");
        assertPersonal(response);
        assertThat(request("POST", DETAIL, ORIGIN, null).statusCode()).isEqualTo(403);
    }

    /**
     * 자격 분석 API는 501이어도 no-store를 지키고, 쿠키를 발급하거나 DB에 저장하지 않는지(담당: 박상민).
     * [자격 1]과 [임시 2]가 모두 병합되면 쿠키 없는 이 요청은 404 GUEST_DRAFT_NOT_FOUND가 되므로,
     * 나중에 병합하는 PR에서 이 테스트를 삭제하고 EligibilityApiTest의 시나리오를 켭니다.
     */
    @Test
    void eligibilityReturns501WithoutPersistingOrIssuingCookies() throws Exception {
        var response = request("POST", ELIGIBILITY + "?housingModelId=3101", ORIGIN, null);
        verifyError(response, 501, "NOT_IMPLEMENTED");
        assertPersonal(response);
        assertThat(jdbc.queryForObject("select count(*) from guest_draft", Long.class)).isZero();
    }

    /** 등록되지 않은 경로(/api/v1/unknown, 끝에 / 붙은 경로)는 404, 받을 수 없는 Accept(application/xml)는 406. 새 API를 ApiSecurity에 등록하지 않으면 이 404와 같은 결과가 납니다. */
    @Test
    void unknownAndUnacceptableRequestsKeepTheirStatus() throws Exception {
        verifyError(request("GET", "/api/v1/unknown", null, null), 404, "RESOURCE_NOT_FOUND");
        verifyError(request("GET", DETAIL + "/", null, null), 404, "RESOURCE_NOT_FOUND");
        var xml = HttpRequest.newBuilder(URI.create("http://localhost:" + port + DETAIL))
                .header("Accept", "application/xml").GET().build();
        verifyError(HTTP.send(xml, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)),
                406, "NOT_ACCEPTABLE");
    }

    /** 개인 경로의 지원하지 않는 HTTP 메서드는 405 + Allow + no-store. */
    @Test
    void unsupportedPersonalMethodsKeep405AndNoStore() throws Exception {
        var patch = request("PATCH", GUEST, ORIGIN, null);
        verifyError(patch, 405, "METHOD_NOT_ALLOWED");
        assertPersonal(patch);
        assertThat(patch.headers().firstValue("Allow")).hasValueSatisfying(value -> assertThat(value).contains("POST"));
        var get = request("GET", ELIGIBILITY, null, null);
        verifyError(get, 405, "METHOD_NOT_ALLOWED");
        assertPersonal(get);
    }

    /** DB 장애 시 500이되 SQL·테이블 이름 같은 내부 정보가 응답에 없는지. */
    @Test
    void databaseFailureDoesNotLeakInternalDetails() throws Exception {
        jdbc.execute("alter table announcement rename to temporarily_unavailable");
        try {
            var response = request("GET", DETAIL, null, null);
            verifyError(response, 500, "INTERNAL_ERROR");
            assertThat(response.body()).doesNotContain("SQL", "stackTrace", "jdbc", "announcement");
        } finally {
            jdbc.execute("alter table temporarily_unavailable rename to announcement");
        }
    }

    /** 제약 위반 예외는 서버 로그에 그대로 남으므로, DB가 보낸 실패 행(임시 답변)이 메시지에 실리지 않는지. */
    @Test
    void databaseErrorsDoNotEchoStoredAnswers() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into guest_draft(token_hash, answers, created_at, expires_at)
                values ('constraint-probe', '{"birthDate":"1990-01-02"}', now(), now() + interval '1 day')
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .hasMessageContaining("violates check constraint")
                .hasMessageNotContaining("1990-01-02");
    }

    /** 변형 표본: 취소 공고 1025는 기대 JSON 전체와 비교(누락 필드·미배정 주택형·위험 링크 생략·취소 URL), 정상 공고 1026은 취소 URL이 null(M1~M4 탐지). */
    @Test
    void publishesMissingFieldsAndUnassignedModelsWithoutLeakingUnsafeLinks() throws Exception {
        var cancelled = request("GET", "/api/v1/announcements/1025", null, null);
        assertThat(cancelled.statusCode()).isEqualTo(200);
        try (var expected = new ClassPathResource("fixtures/announcement-detail-cancelled.json").getInputStream()) {
            assertThat(JSON.readTree(cancelled.body())).isEqualTo(JSON.readTree(expected));
        }
        AnnouncementResponseContract.verify(JSON.readTree(cancelled.body()));
        var active = request("GET", "/api/v1/announcements/1026", null, null);
        assertThat(active.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(active.body()).path("cancellationNoticeUrl").isNull()).isTrue();
    }

    /** /error를 직접 호출하면 403. */
    @Test
    void directErrorEndpointRemainsForbidden() throws Exception {
        assertThat(request("GET", "/error", null, null).statusCode()).isEqualTo(403);
    }

    /** test 프로필에서 Swagger 문서와 확인 페이지가 열리는지. */
    @Test
    void servesSwaggerAndVerificationPageOnTheApiOrigin() throws Exception {
        var swagger = request("GET", "/swagger-ui/index.html", null, null);
        assertThat(swagger.statusCode()).isEqualTo(200);
        var config = request("GET", "/v3/api-docs/swagger-config", null, null);
        assertThat(config.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(config.body()).path("url").asString()).isEqualTo("/dev/openapi");
        var contract = JSON.readTree(request("GET", "/dev/openapi", null, null).body());
        assertThat(contract.at("/paths/~1guest~1draft/post/responses/501").isMissingNode()).isTrue();
        assertThat(contract.at("/paths/~1guest~1draft/get/responses/501").isMissingNode()).isTrue();
        assertThat(request("GET", "/dev/verify", null, null).body()).contains("Swagger 명세");
        assertThat(request("GET", "/dev/verify.js", null, null).body()).contains("credentials: 'omit'");
    }

    /** DB CHECK 제약: 수량 상태와 세대 수 불일치, 종료일 < 시작일을 DB가 거부하는지. */
    @Test
    void rejectsInvalidQuantityAndScheduleDatesAtTheDatabase() {
        for (String update : Set.of("status = 'CONFIRMED', household_count = NULL",
                "status = 'SOURCE_EMPTY', household_count = 1", "status = 'UNVERIFIED_MAPPING', household_count = 1",
                "status = 'CONFIRMED', household_count = -1")) {
            assertThatThrownBy(() -> jdbc.update("update housing_model_supply set " + update
                    + " where housing_model_id = 3101 and supply_id = 2050"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("model_supply_quantity");
        }
        assertThatThrownBy(() -> jdbc.update(
                "update announcement_schedule set ends_on = starts_on - 1 where id = 4101"))
                .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("schedule_dates");
    }

    /** 복합 FK: 다른 공고의 공급·주택형·단지를 연결하는 데이터를 DB가 거부하는지. */
    @Test
    void rejectsCrossAnnouncementSupplyModelAndComplexReferences() {
        jdbc.update("""
                insert into announcement (id, source, house_manage_no, notice_no, title, region, source_status,
                revision, notice_fingerprint, updated_at, last_seen_at)
                values (9401, 'FIXTURE', 'cross', 'cross', 'Other', 'SEOUL', 'ACTIVE', 1, 'cross', now(), now())
                """);
        try {
            jdbc.update("insert into announcement_supply (id, announcement_id, type) values (9402, 9401, 'GENERAL')");
            jdbc.update("insert into housing_model (id, announcement_id, model_key, model_no, source_supply_counts)"
                    + " values (9403, 9401, 'cross', 'cross', '{}')");
            assertThatThrownBy(() -> jdbc.update("update announcement_schedule set supply_id = 9402 where id = 4103"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("foreign key");
            assertThatThrownBy(() -> jdbc.update("update housing_model_supply set supply_id = 9402 where housing_model_id"
                    + " = 3101 and supply_id = 2050")).isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("foreign key");
            assertThatThrownBy(() -> jdbc.update("update housing_model_supply set housing_model_id = 9403 where"
                    + " housing_model_id = 3101 and supply_id = 2050")).isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("foreign key");
            assertThatThrownBy(() -> jdbc.update("update housing_model set notice_complex_id = 1101 where id = 9403"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("foreign key");
        } finally {
            jdbc.update("delete from housing_model where id = 9403");
            jdbc.update("delete from announcement_supply where id = 9402");
            jdbc.update("delete from announcement where id = 9401");
        }
    }

    private HttpResponse<String> request(String method, String path, String origin, String body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return HTTP.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void verifyError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as("API status for %s", code).isEqualTo(status);
        JsonNode error = JSON.readTree(response.body());
        assertThat(error.propertyNames()).isEqualTo(Set.of("code", "message"));
        assertThat(error.path("code").asString()).isEqualTo(code);
        assertThat(error.path("message").asString()).isNotBlank();
    }

    private static void assertPersonal(HttpResponse<String> response) {
        var headerNames = response.headers().map().keySet().stream()
                .map(String::toLowerCase).collect(Collectors.toSet());
        assertThat(headerNames).doesNotContain("set-cookie");
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }
}
