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

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "092", "9223372036854775808"})
    void invalidIdsReturnContractError(String id) throws Exception {
        verifyError(request("GET", "/api/v1/announcements/" + id, null, null), 400, "INVALID_REQUEST");
    }

    @Test
    void missingIdReturnsContractError() throws Exception {
        verifyError(request("GET", "/api/v1/announcements/9223372036854775807", null, null),
                404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void listValidatesAllowedFiltersBeforeReturning501() throws Exception {
        String list = "/api/v1/announcements";
        verifyError(request("GET", list + "?region=SEOUL&page=0&size=50", null, null), 501, "NOT_IMPLEMENTED");
        for (String query : Set.of("region=INCHEON", "page=-1", "size=51", "size=0", "size=1&size=2",
                "sort=title", "page=2147483648", "size=")) {
            verifyError(request("GET", list + "?" + query, null, null), 400, "INVALID_REQUEST");
        }
    }

    @Test
    void personalEndpointsReturn501WithoutPersistingOrIssuingCookies() throws Exception {
        for (String method : Set.of("GET", "POST", "PUT", "DELETE")) {
            String body = Set.of("POST", "PUT").contains(method) ? "{\"birthDate\":null}" : null;
            var response = request(method, GUEST, ORIGIN, body);
            verifyError(response, 501, "NOT_IMPLEMENTED");
            assertPersonal(response);
        }
        var eligibility = request("POST", ELIGIBILITY + "?housingModelId=3101", ORIGIN, null);
        verifyError(eligibility, 501, "NOT_IMPLEMENTED");
        assertPersonal(eligibility);
        assertThat(jdbc.queryForObject("select count(*) from guest_draft", Long.class)).isZero();
    }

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

    @Test
    void unknownAndUnacceptableRequestsKeepTheirStatus() throws Exception {
        verifyError(request("GET", "/api/v1/unknown", null, null), 404, "RESOURCE_NOT_FOUND");
        verifyError(request("GET", DETAIL + "/", null, null), 404, "RESOURCE_NOT_FOUND");
        var xml = HttpRequest.newBuilder(URI.create("http://localhost:" + port + DETAIL))
                .header("Accept", "application/xml").GET().build();
        verifyError(HTTP.send(xml, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)),
                406, "NOT_ACCEPTABLE");
    }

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

    @Test
    void directErrorEndpointRemainsForbidden() throws Exception {
        assertThat(request("GET", "/error", null, null).statusCode()).isEqualTo(403);
    }

    @Test
    void servesSwaggerAndVerificationPageOnTheApiOrigin() throws Exception {
        var swagger = request("GET", "/swagger-ui/index.html", null, null);
        assertThat(swagger.statusCode()).isEqualTo(200);
        var config = request("GET", "/v3/api-docs/swagger-config", null, null);
        assertThat(config.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(config.body()).path("url").asString()).isEqualTo("/dev/openapi");
        var contract = JSON.readTree(request("GET", "/dev/openapi", null, null).body());
        assertThat(contract.at("/paths/~1guest~1draft/post/responses/501/$ref").asString())
                .isEqualTo("#/components/responses/ScaffoldingNotImplemented");
        assertThat(request("GET", "/dev/verify", null, null).body()).contains("Swagger 명세");
        assertThat(request("GET", "/dev/verify.js", null, null).body()).contains("credentials: 'omit'");
    }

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
