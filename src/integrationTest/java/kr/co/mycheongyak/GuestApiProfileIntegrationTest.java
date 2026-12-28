package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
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
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실행 환경과 GUEST_API_ENABLED 설정에 따른 비회원 입력·자격 분석의 노출 범위를 실제 앱으로 확인합니다(#325).
 * <p>비회원 입력은 개인정보라, 여는 환경과 함께 "열지 않은 API가 계속 닫혀 있는지"를 계약의 모든 operation으로 검사합니다.
 */
@Testcontainers
class GuestApiProfileIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String DRAFT = "/guest/draft";
    private static final JsonMapper JSON = new JsonMapper();

    private static final Set<String> PUBLIC_READS = Set.of("listAnnouncements", "getAnnouncement",
            "getAnnouncementMapSummary");
    private static final Set<String> GUEST = Set.of("createGuestDraft", "getGuestDraft", "replaceGuestDraft",
            "deleteGuestDraft", "analyzeGuestEligibility");
    /** 비회원 입력과 같은 설정을 따르지만 프로필 없는 운영에서는 설정을 켜도 닫혀 있는 API입니다(#378). */
    private static final Set<String> GUEST_ANALYSIS = Set.of("searchRecommendations", "summarizeEligibility",
            "analyzeScore", "listNearbyFacilities", "getWalkingRoute");
    private static final String FACILITIES = "/announcements/1024/complexes/1101/facilities";
    private static final List<String> ANALYSIS_WRITES = List.of("/recommendations", "/eligibility/summary",
            "/announcements/1024/supplies/2050/score");
    /** 각자의 설정으로 여는 API입니다. SignInProfileIntegrationTest·AlertApiProfileIntegrationTest가 검사합니다. */
    private static final Set<String> SIGN_IN = Set.of("signUp", "login", "reissue", "logout");
    private static final Set<String> NOTIFICATIONS = Set.of("listMyNotifications", "markMyNotificationRead",
            "getMyNotificationSettings", "replaceMyNotificationSettings");
    private static final Set<String> INTERESTS = Set.of("listMyInterests", "saveMyInterest", "removeMyInterest");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** Given demo와 문래 공고 · When 응답의 ID만 따라 목록 → 상세 → 입력 → 분석을 호출 · Then 끝까지 이어지고 삭제하면 사라집니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoConnectsListDetailDraftAndAnalysis(String profiles) throws Exception {
        try (var app = start(profiles); var client = HttpClient.newHttpClient()) {
            loadMunrae(app);

            // 같은 DB에 local 가상 공고가 있을 수 있고 그 공고일은 매일 바뀝니다. 문래가 다음 페이지로 밀리지 않게 최대 크기로 조회합니다.
            var list = send(client, app, "GET", "/announcements?region=SEOUL&size=50", null, null);
            assertThat(list.statusCode()).isEqualTo(200);
            String notice = find(JSON.readTree(list.body()).path("items"), "id", "1024").path("id").asString();

            var detail = send(client, app, "GET", "/announcements/" + notice, null, null);
            assertThat(detail.statusCode()).isEqualTo(200);
            var body = JSON.readTree(detail.body());
            String supply = find(body.path("supplies"), "type", "GENERAL").path("id").asString();

            var before = OffsetDateTime.now();
            var created = send(client, app, "POST", DRAFT, null, answers("seoulAtBoundary"));
            assertThat(created.statusCode()).isEqualTo(201);
            assertThat(created.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("Max-Age=604800", "Path=/api/v1", "Secure", "HttpOnly", "SameSite=Lax")
                    .doesNotContain("Domain=");
            String cookie = created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
            var expiresAt = OffsetDateTime.parse(JSON.readTree(created.body()).path("expiresAt").asString());
            assertThat(Duration.between(before, expiresAt)).isBetween(Duration.ofHours(168).minusMinutes(1),
                    Duration.ofHours(168).plusMinutes(1));

            String analysisPath = "/announcements/" + notice + "/supplies/" + supply
                    + "/eligibility?housingModelId=3101";
            var analysis = send(client, app, "POST", analysisPath, cookie, null);
            assertThat(analysis.statusCode()).isEqualTo(200);
            assertThat(analysis.headers().firstValue("Cache-Control")).hasValue("no-store");
            var result = JSON.readTree(analysis.body());
            assertThat(result.path("announcementRevision")).isEqualTo(body.path("announcementRevision"));
            assertThat(depositStatus(result)).isEqualTo("MET");

            // 답변을 고치면 만료 시각은 그대로이고, 다음 분석은 고친 답변을 씁니다.
            var replaced = send(client, app, "PUT", DRAFT, cookie, answers("depositOneWonShort"));
            assertThat(replaced.statusCode()).isEqualTo(200);
            assertThat(OffsetDateTime.parse(JSON.readTree(replaced.body()).path("expiresAt").asString()))
                    .isEqualTo(expiresAt);
            assertThat(depositStatus(JSON.readTree(send(client, app, "POST", analysisPath, cookie, null).body())))
                    .isEqualTo("NOT_MET");

            assertThat(send(client, app, "DELETE", DRAFT, cookie, null).statusCode()).isEqualTo(204);
            assertThat(send(client, app, "GET", DRAFT, cookie, null).statusCode()).isEqualTo(404);
            assertThat(send(client, app, "POST", analysisPath, cookie, null).statusCode()).isEqualTo(404);
            assertThat(app.getBean(JdbcTemplate.class)
                    .queryForObject("select count(*) from guest_draft", Integer.class)).isZero();
        }
    }

    /**
     * Given 가입·로그인을 끄고 도보 캐시와 카카오 키가 없는 demo(첫 공개 설정) · When 비회원이 답변을 넣고 추천·분석·시설을 조회 ·
     * Then 실제 결과를 받고, 키가 없는 도보 경로는 오류가 아니라 확인 필요로 답합니다.
     */
    @Test
    void demoGuestUsesRecommendationsAnalysisAndFacilities() throws Exception {
        try (var app = start("demo", "--SIGN_IN_ENABLED=false", "--KAKAO_REST_API_KEY=",
                "--my-cheongyak.walking.cache-enabled=false"); var client = HttpClient.newHttpClient()) {
            loadMunrae(app);
            var jdbc = app.getBean(JdbcTemplate.class);
            try {
                var created = send(client, app, "POST", DRAFT, null, answers("seoulAtBoundary"));
                assertThat(created.statusCode()).isEqualTo(201);
                String cookie = created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

                // local 테스트가 같은 DB에 넣은 표본 공고에 밀려 첫 쪽에서 빠지지 않게 이름으로 찾습니다.
                var found = json(send(client, app, "POST", "/recommendations", cookie,
                        "{\"scope\":\"ALL\",\"keyword\":\"해링턴 플레이스 문래\"}"));
                assertThat(find(found.path("items"), "id", "1024").path("candidateBases").isEmpty())
                        .isFalse();
                var summary = json(send(client, app, "POST", "/eligibility/summary", cookie, null));
                assertThat(summary.path("groups").isEmpty()).isFalse();
                var score = json(send(client, app, "POST", "/announcements/1024/supplies/2050/score", cookie, null));
                assertThat(score.path("items").isEmpty()).as("%s", score).isFalse();

                assertThat(json(send(client, app, "GET", FACILITIES, null, null)).path("status").asString())
                        .as("좌표를 확인하지 못한 단지").isEqualTo("NEEDS_REVIEW");
                jdbc.update("""
                        update notice_complex set latitude = 37.5, longitude = 126.9, coordinate_source = 'TEST',
                            coordinate_verified_at = now() where id = 1101""");
                String facility = jdbc.queryForObject("""
                        insert into facility (source, source_key, category, name, latitude, longitude, fetched_at)
                        values ('TEST', 'demo-378', 'PARK', '시설', 37.501, 126.9, now()) returning id""", String.class);
                var facilities = json(send(client, app, "GET", FACILITIES, null, null));
                assertThat(find(facilities.path("items"), "id", facility).path("straightMeters").asInt())
                        .isEqualTo(111);
                var route = json(send(client, app, "GET", FACILITIES + "/" + facility + "/walking-route", null, null));
                assertThat(route.path("status").asString()).isEqualTo("NEEDS_REVIEW");
                assertThat(route.path("evaluationState").asString()).isEqualTo("ROUTE_FAILED");
            } finally {
                // 같은 DB를 쓰는 다른 테스트에 답변·시설·좌표를 남기지 않습니다.
                jdbc.update("delete from guest_draft");
                jdbc.update("delete from facility where source_key = 'demo-378'");
                jdbc.update("""
                        update notice_complex set latitude = null, longitude = null, coordinate_source = null,
                            coordinate_verified_at = null where id = 1101""");
            }
        }
    }

    /** Given demo · When 답변 없이, 또는 다른 Origin으로 추천·요약·가점을 호출 · Then 각각 401과 403입니다. */
    @Test
    void demoRejectsAnalysisWithoutDraftOrFromOtherOrigins() throws Exception {
        try (var app = start("demo"); var client = HttpClient.newHttpClient()) {
            for (String path : ANALYSIS_WRITES) {
                assertThat(send(client, app, "POST", path, null, "{\"scope\":\"ALL\"}").statusCode()).as(path)
                        .isEqualTo(401);
                for (String origin : new String[] {"http://other.example.test", null}) {
                    var request = HttpRequest.newBuilder(uri(app, path)).header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"scope\":\"ALL\"}"));
                    if (origin != null) {
                        request.header("Origin", origin);
                    }
                    var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).as("%s %s", origin, path).isEqualTo(403);
                    assertThat(response.body()).contains("REQUEST_ORIGIN_REJECTED");
                }
            }
            // 연 주소라도 계약에 없는 메서드는 열리지 않습니다.
            assertThat(send(client, app, "GET", "/recommendations", null, null).statusCode()).isEqualTo(404);
            assertThat(send(client, app, "POST", FACILITIES, null, "{}").statusCode()).isEqualTo(403);
        }
    }

    /** Given demo · When 다른 사이트의 Origin이거나 Origin 없이 쓰기·분석을 호출 · Then 403이고 저장되지 않습니다. */
    @Test
    void demoRejectsPersonalWritesFromOtherOrigins() throws Exception {
        try (var app = start("demo"); var client = HttpClient.newHttpClient()) {
            for (String origin : new String[] {"http://other.example.test", null}) {
                for (String path : List.of(DRAFT, "/announcements/1024/supplies/2050/eligibility")) {
                    var request = HttpRequest.newBuilder(uri(app, path)).header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"));
                    if (origin != null) {
                        request.header("Origin", origin);
                    }
                    var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).as("%s %s", origin, path).isEqualTo(403);
                    assertThat(response.body()).contains("REQUEST_ORIGIN_REJECTED");
                }
            }
            assertThat(app.getBean(JdbcTemplate.class)
                    .queryForObject("select count(*) from guest_draft", Integer.class)).isZero();
        }
    }

    /** Given demo · When 태아 수를 보내거나, 가족 정보 수집을 끄고 가족을 보냄 · Then 비회원 입력에서도 400입니다(03 보안 6절). */
    @Test
    void demoAppliesTheCollectionGatesToGuestDrafts() throws Exception {
        String unborn = "{\"unbornChildCount\":0}";
        String family = "{\"spouse\":{\"ownsHome\":false}}";
        try (var app = start("demo"); var client = HttpClient.newHttpClient()) {
            assertThat(send(client, app, "POST", DRAFT, null, unborn).statusCode()).isEqualTo(400);
            var created = send(client, app, "POST", DRAFT, null, family);
            assertThat(created.statusCode()).as("demo 기본값은 가상 가족 자료를 받습니다").isEqualTo(201);
            send(client, app, "DELETE", DRAFT,
                    created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0], null);
        }
        try (var app = start("demo", "--my-cheongyak.privacy.family-profile-collection-enabled=false");
                var client = HttpClient.newHttpClient()) {
            assertThat(send(client, app, "POST", DRAFT, null, family).statusCode()).isEqualTo(400);
        }
    }

    /** Given demo와 로그인한 회원 · When 열지 않은 모든 API를 호출 · Then 403입니다(미구현·관리자·프로필). */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoKeepsEveryOtherOperationClosed(String profiles) throws Exception {
        try (var app = start(profiles); var client = HttpClient.newHttpClient()) {
            assertClosedExcept(client, app, PUBLIC_READS, GUEST, GUEST_ANALYSIS, SIGN_IN, INTERESTS, NOTIFICATIONS);
        }
    }

    /** Given 운영 기본 설정 · When 비회원 입력·분석을 포함한 모든 API를 호출 · Then 공고 목록·상세와 켜 둔 로그인만 열려 있습니다. */
    @Test
    void productionKeepsGuestApisClosedByDefault() throws Exception {
        try (var app = production(); var client = HttpClient.newHttpClient()) {
            assertClosedExcept(client, app, PUBLIC_READS, SIGN_IN);
            assertThat(send(client, app, "GET", "/announcements", null, null).statusCode()).isEqualTo(200);
            assertThat(page(client, app)).contains("data-draft=\"off\"");
        }
    }

    /** Given 운영에서 설정을 켬 · When 모든 API를 호출 · Then 비회원 입력·공급별 분석만 더 열리고 추천·시설은 닫혀 있습니다. */
    @Test
    void productionOpensOnlyGuestApisWhenActivated() throws Exception {
        try (var app = production("--GUEST_API_ENABLED=true"); var client = HttpClient.newHttpClient()) {
            assertThat(send(client, app, "GET", DRAFT, null, null).statusCode()).isEqualTo(404);
            assertClosedExcept(client, app, PUBLIC_READS, SIGN_IN, GUEST);
            assertThat(page(client, app)).contains("data-draft=\"on\"");
        }
    }

    /** Given 설정을 끔 · When 개발·demo에서 호출 · Then 비회원 입력·분석이 닫히고 화면도 개인 API를 부르지 않게 알립니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "local", "test"})
    void switchClosesGuestApisOutsideProductionToo(String profiles) throws Exception {
        try (var app = start(profiles, "--GUEST_API_ENABLED=false"); var client = HttpClient.newHttpClient()) {
            for (String method : List.of("GET", "POST", "PUT", "DELETE")) {
                assertThat(send(client, app, method, DRAFT, null, "{}").statusCode()).as(method).isEqualTo(403);
            }
            assertThat(send(client, app, "POST", "/announcements/1024/supplies/2050/eligibility", null, null)
                    .statusCode()).isEqualTo(403);
            for (String path : ANALYSIS_WRITES) {
                assertThat(send(client, app, "POST", path, null, "{\"scope\":\"ALL\"}").statusCode()).as(path)
                        .isEqualTo(403);
            }
            for (String path : List.of(FACILITIES, FACILITIES + "/1/walking-route")) {
                assertThat(send(client, app, "GET", path, null, null).statusCode()).as(path).isEqualTo(403);
            }
            if (profiles.equals("demo")) {
                var docs = HttpRequest.newBuilder(uri(app, "/").resolve("/dev/openapi")).build();
                assertThat(client.send(docs, HttpResponse.BodyHandlers.ofString()).body())
                        .contains("getAnnouncement", "getAnnouncementMapSummary").doesNotContain(GUEST_ANALYSIS);
            }
            assertThat(page(client, app)).contains("data-draft=\"off\"");
        }
    }

    /** 전체 계약의 operation 중 열기로 한 것만 빼고, 로그인한 회원이 허용된 Origin으로 불러도 403인지 확인합니다. */
    @SafeVarargs
    private static void assertClosedExcept(HttpClient client, ConfigurableApplicationContext app,
                                           Set<String>... open) throws Exception {
        String token = signUpAndLogIn(client, app);
        var closed = new ArrayList<String>();
        for (var path : contract().path("paths").properties()) {
            for (var method : path.getValue().properties()) {
                String id = method.getValue().path("operationId").asString("");
                if (id.isEmpty() || List.of(open).stream().anyMatch(group -> group.contains(id))) {
                    continue;
                }
                String endpoint = path.getKey().replace("{date}", "2026-11-13").replaceAll("\\{[^}]+}", "1024");
                var request = HttpRequest.newBuilder(uri(app, endpoint)).header("Origin", ORIGIN)
                        .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                        .method(method.getKey().toUpperCase(Locale.ROOT), HttpRequest.BodyPublishers.ofString("{}"))
                        .build();
                assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).as(id)
                        .isEqualTo(403);
                closed.add(id);
            }
        }
        if (List.of(open).contains(NOTIFICATIONS)) {
            assertThat(closed).doesNotContainAnyElementsOf(NOTIFICATIONS);
        } else {
            assertThat(closed).containsAll(NOTIFICATIONS);
        }
        assertThat(closed).contains("getMyProfile", "requestAnnouncementSync", "getDashboard",
                "listAnnouncementMapPins", "estimateFinances", "startKakaoLogin");
        if (!List.of(open).contains(GUEST_ANALYSIS)) {
            assertThat(closed).containsAll(GUEST_ANALYSIS);
        }
    }

    private static String signUpAndLogIn(HttpClient client, ConfigurableApplicationContext app) throws Exception {
        String credentials = "\"email\":\"" + UUID.randomUUID() + "@example.test\",\"password\":\"fixture\"";
        assertThat(send(client, app, "POST", "/auth/signup", null, "{" + credentials
                + ",\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
        var login = send(client, app, "POST", "/auth/login", null, "{" + credentials + "}");
        assertThat(login.statusCode()).isEqualTo(200);
        return JSON.readTree(login.body()).path("accessToken").asString();
    }

    private static void loadMunrae(ConfigurableApplicationContext app) {
        Integer loaded = app.getBean(JdbcTemplate.class)
                .queryForObject("select count(*) from announcement where id = 1024", Integer.class);
        if (loaded != null && loaded == 0) {
            var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
            fixture.setSqlScriptEncoding("UTF-8");
            fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
            fixture.execute(app.getBean(DataSource.class));
        }
    }

    private static String answers(String caseName) throws IOException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            return JSON.writeValueAsString(find(JSON.readTree(input).path("scenarios"), "case", caseName)
                    .required("answers"));
        }
    }

    private static JsonNode find(JsonNode items, String key, String value) {
        for (var item : items) {
            if (value.equals(item.path(key).asString(""))) {
                return item;
            }
        }
        throw new AssertionError(key + "=" + value + " 항목이 없습니다.");
    }

    private static String depositStatus(JsonNode analysis) {
        return find(analysis.path("checks"), "conditionCode", "SUBSCRIPTION_ACCOUNT_AMOUNT").path("status").asString();
    }

    private static JsonNode json(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        return JSON.readTree(response.body());
    }

    private static JsonNode contract() throws IOException {
        try (var input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            return new YAMLMapper().readTree(input);
        }
    }

    private static ConfigurableApplicationContext production(String... extra) {
        var arguments = new ArrayList<>(List.of("--SIGN_IN_ENABLED=true",
                "--my-cheongyak.jwt.issuer=production-like", "--my-cheongyak.jwt.audience=production-like",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64));
        arguments.addAll(List.of(extra));
        return start("", arguments.toArray(String[]::new));
    }

    private static ConfigurableApplicationContext start(String profiles, String... extra) {
        var arguments = new ArrayList<>(List.of("--spring.profiles.active=" + profiles, "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=" + ORIGIN));
        arguments.addAll(List.of(extra));
        return new SpringApplicationBuilder(MyCheongyakApplication.class).run(arguments.toArray(String[]::new));
    }

    private static int port(ConfigurableApplicationContext app) {
        return ((WebServerApplicationContext) app).getWebServer().getPort();
    }

    private static URI uri(ConfigurableApplicationContext app, String path) {
        return URI.create("http://localhost:" + port(app) + "/api/v1" + path);
    }

    private static String page(HttpClient client, ConfigurableApplicationContext app) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port(app) + "/")).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }

    private static HttpResponse<String> send(HttpClient client, ConfigurableApplicationContext app, String method,
                                             String path, String cookie, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(app, path)).header("Origin", ORIGIN)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
