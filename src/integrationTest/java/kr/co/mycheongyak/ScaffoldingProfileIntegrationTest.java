package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 개발 환경이 아닐 때 미완성 API가 열리지 않는지 실제 앱을 띄워 검사합니다.
 * <p>Given 프로필 없음 또는 development+demo → When 상세·목록·초안·자격 API 호출 →
 * Then 상세·목록은 둘 다 열리고, 초안·자격은 demo에서만 열리며, 미완성 경로는 403. demo가 섞이면 개발 기능은 꺼져야 합니다.
 * <p>프로필마다 설정이 달라 {@code @SpringBootTest} 대신 SpringApplicationBuilder로 앱을 직접 띄우고 닫습니다.
 */
@Testcontainers
class ScaffoldingProfileIntegrationTest {
    /** 경로 항목에는 메서드 말고 {@code parameters} 같은 키도 있어서, 실제 HTTP 메서드만 셉니다. */
    private static final Set<String> HTTP_METHODS = Set.of("get", "post", "put", "delete");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** 운영(프로필 없음)·시연에서는 미완성 API가 403으로 닫혀 있는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "development,demo"})
    void restrictsScaffoldingOutsideDevelopment(String profiles) throws Exception {
        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--my-cheongyak.jwt.issuer=test", "--my-cheongyak.jwt.audience=test",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64, "--spring.profiles.active=" + profiles, "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080");
             var client = HttpClient.newHttpClient()) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            assertThat(get(client, port, "/api/v1/announcements/0").statusCode()).isEqualTo(400);
            assertThat(get(client, port, "/api/v1/announcements").statusCode()).isEqualTo(200);
            assertThat(get(client, port, "/api/v1/announcements/map/summary").statusCode()).isEqualTo(200);
            // 비회원 입력·분석은 demo에서 열려 있습니다(#325). 초안이 없으면 404, 분석은 POST만 받아 405입니다.
            assertThat(get(client, port, "/api/v1/guest/draft").statusCode()).isEqualTo(profiles.isEmpty() ? 403 : 404);
            assertThat(get(client, port, "/api/v1/announcements/1024/supplies/2050/eligibility").statusCode())
                    .isEqualTo(profiles.isEmpty() ? 403 : 405);
            assertThat(get(client, port, "/error").statusCode()).isEqualTo(403);
            assertThat(get(client, port, "/api/v1/unknown").statusCode()).isEqualTo(404);
            assertAllMvpScaffoldsClosed(client, port);
            assertFrontend(client, port, !profiles.isEmpty());
            var contract = get(client, port, "/dev/openapi");
            if (profiles.isEmpty()) {
                assertThat(contract.statusCode()).isEqualTo(403);
                assertThat(get(client, port, "/swagger-ui.html").statusCode()).isEqualTo(403);
            } else {
                assertThat(contract.statusCode()).isEqualTo(200);
                var paths = new JsonMapper().readTree(contract.body()).path("paths");
                assertThat(paths.propertyNames()).containsExactlyInAnyOrder("/announcements",
                        "/announcements/map/summary", "/announcements/{announcementId}", "/guest/draft",
                        "/announcements/{announcementId}/supplies/{supplyId}/eligibility",
                        "/recommendations", "/eligibility/summary",
                        "/announcements/{announcementId}/supplies/{supplyId}/score",
                        "/announcements/{announcementId}/complexes/{complexId}/facilities",
                        "/announcements/{announcementId}/complexes/{complexId}/facilities/{facilityId}/walking-route",
                        "/auth/signup", "/auth/login", "/auth/reissue", "/auth/logout");
                assertThat(get(client, port, "/swagger-ui/index.html").statusCode()).isEqualTo(200);
            }
        }
    }

    /**
     * 화면 주소는 모두 같은 index.html을, 빌드 자산은 허용한 위치에서만 주는지 확인합니다.
     * <p>자산은 {@code src/integrationTest/resources/static}의 표본입니다. 실제 화면은 테스트에 넣지 않습니다.
     */
    private static void assertFrontend(HttpClient client, int port, boolean inspection) throws Exception {
        var page = get(client, port, "/");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.headers().firstValue("Content-Security-Policy")).isPresent();
        assertThat(page.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(page.body()).contains(inspection ? "data-draft=\"on\"" : "data-draft=\"off\"")
                .contains(inspection ? "data-inspection=\"on\"" : "data-inspection=\"off\"");
        for (String path : List.of("/prototype-layout", "/first-integration", "/explore", "/calendar", "/notice/1024",
                "/example/1", "/analysis", "/analysis/1024/2050/3101", "/profile", "/profile/restore", "/guide",
                "/privacy", "/dashboard", "/account", "/account/password", "/signup", "/signup/kakao", "/saved", "/saved/list",
                "/not-found")) {
            var screen = get(client, port, path);
            assertThat(screen.statusCode()).as(path).isEqualTo(200);
            assertThat(screen.body()).as(path).isEqualTo(page.body());
            assertThat(status(client, port, "HEAD", path)).as("HEAD %s", path).isEqualTo(200);
            assertThat(status(client, port, "POST", path)).as("POST %s", path).isEqualTo(403);
        }
        for (String path : List.of("/assets/index-fixture.js", "/manifest.webmanifest", "/sw.js",
                "/icons/icon-fixture.svg")) {
            assertThat(get(client, port, path).statusCode()).as(path).isEqualTo(200);
        }
        // 검증 패널은 문서를 여는 환경에서만 줍니다. 주소를 인코딩해도 운영에서 받을 수 없어야 합니다.
        for (String path : List.of("/assets/inspection-fixture.js", "/assets/%69nspection-fixture.js")) {
            assertThat(get(client, port, path).statusCode()).as(path).isEqualTo(inspection ? 200 : 404);
        }
        for (String path : List.of("/assets/missing.js", "/index.html", "/frontend/index.html", "/nope", "/notices",
                "/explore/1", "/static/sw.js", "/app.js", "/layout.css", "/inspection.js", "/actuator")) {
            var denied = get(client, port, path);
            assertThat(denied.statusCode()).as(path).isEqualTo(404);
            assertThat(denied.body()).as(path).contains("RESOURCE_NOT_FOUND");
        }
    }

    private static int status(HttpClient client, int port, String method, String path)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /**
     * 시연(demo)에서 Swagger에 보이는 API와 실제로 호출되는 API가 같은지 확인합니다(#107).
     * <p>Given demo 프로필 → When 계약의 모든 operation을 호출하고 /dev/openapi를 읽으면 →
     * Then 문서의 operation = 승인 목록({@code x-scaffolding-contract.demo.operationIds}) = 403이 아닌 operation.
     * 첫 통합 계약에 없는 추천·분석·시설까지 보도록 전체 계약의 모든 operation을 비교합니다(#378).
     * demo에서 기본으로 켜진 가입·로그인과 알림 API는 설정으로 열리므로 따로 더합니다.
     * 관심 공고 세 개는 demo에서 열려 있지만 문서에는 싣지 않으며 AlertApiProfileIntegrationTest가 검사합니다.
     * 문서에만 추가하거나 {@code ApiSecurity}만 바꾸면 실패합니다.
     * 경로 ID는 0으로 보내 열린 경로는 400에서 끝나게 하고, 쓰기 요청에는 허용된 Origin을 붙입니다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoDocumentationMatchesWhatIsActuallyReachable(String profiles) throws Exception {
        var source = contract("openapi.yaml");
        var all = new TreeSet<String>();
        var approved = new TreeSet<String>();
        var approvedIds = new TreeSet<String>();
        source.at("/x-scaffolding-contract/demo/operationIds").forEach(id -> approvedIds.add(id.asString()));
        source.path("paths").properties().forEach(path -> path.getValue().properties().stream()
                .filter(method -> HTTP_METHODS.contains(method.getKey())).forEach(method -> {
            String key = method.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey();
            all.add(key);
            if (approvedIds.contains(method.getValue().path("operationId").asString())) {
                approved.add(key);
            }
        }));
        assertThat(approvedIds).as("계약의 승인 목록이 비어 있지 않아야 이 검사가 의미 있습니다").isNotEmpty();
        var signIn = List.of("POST /auth/signup", "POST /auth/login", "POST /auth/reissue", "POST /auth/logout");
        assertThat(all).containsAll(signIn);
        all.removeIf(operation -> operation.contains(" /interests"));
        approved.addAll(signIn);
        var notifications = List.of("GET /notifications", "PUT /notifications/{notificationId}/read",
                "GET /notifications/settings", "PUT /notifications/settings");
        assertThat(all).containsAll(notifications);
        if (profiles.equals("demo")) {
            approved.addAll(notifications);
        }

        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--spring.profiles.active=" + profiles, "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080");
             var client = HttpClient.newHttpClient()) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();

            var documented = new TreeSet<String>();
            new JsonMapper().readTree(get(client, port, "/dev/openapi").body()).path("paths").properties()
                    .forEach(path -> path.getValue().propertyNames().stream().filter(HTTP_METHODS::contains)
                            .forEach(method -> documented.add(method.toUpperCase(Locale.ROOT) + " " + path.getKey())));

            var reachable = new TreeSet<String>();
            for (String operation : all) {
                var method = operation.substring(0, operation.indexOf(' '));
                var path = operation.substring(operation.indexOf(' ') + 1)
                        .replace("{announcementId}", "0").replace("{date}", "2026-11-13")
                        .replaceAll("\\{[^}]+}", "1");
                var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                        .header("Origin", "http://localhost:8080").header("Content-Type", "application/json")
                        .method(method, method.equals("GET") || method.equals("DELETE")
                                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString("{}"))
                        .build();
                int status = client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
                if (status == 403) {
                    continue;
                }
                reachable.add(operation);
            }

            assertThat(documented).as("Swagger에 보이는 operation").isEqualTo(approved);
            assertThat(reachable).as("실제로 호출할 수 있는 operation(403이 아닌 것)").isEqualTo(approved);
        }
    }

    /** 비회원 요청 제한은 실제 접속 IP 기준이며, IP 헤더를 꾸며도 피할 수 없는지 확인합니다. */
    @Test
    void guestOperationsUseRemoteIpAndReturnRetryAfter() throws Exception {
        // Given: 같은 호출자에게 쓰기 두 건, 복원과 분석은 각각 한 건을 허용합니다.
        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--spring.profiles.active=test", "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080",
                "--my-cheongyak.rate-limit.policies.write.requests=2",
                "--my-cheongyak.rate-limit.policies.write.period=10m",
                "--my-cheongyak.rate-limit.policies.read.requests=1",
                "--my-cheongyak.rate-limit.policies.read.period=10m",
                "--my-cheongyak.rate-limit.policies.compute.requests=1",
                "--my-cheongyak.rate-limit.policies.compute.period=10m");
             var client = HttpClient.newHttpClient()) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            var url = URI.create("http://localhost:" + port + "/api/v1/guest/draft");

            // When: 잘못된 Origin 뒤 서로 다른 전달 헤더를 붙여 유효한 요청을 보냅니다.
            assertThat(guestCreate(client, url, "http://untrusted.example.test", "192.0.2.1").statusCode())
                    .isEqualTo(403);
            var created = guestCreate(client, url, "http://localhost:8080", "192.0.2.2");
            assertThat(created.statusCode()).isEqualTo(201);
            assertThat(guestCreate(client, url, "http://localhost:8080", "192.0.2.3").statusCode()).isEqualTo(201);
            // Then: Origin 실패는 버킷을 쓰지 않고 전달 헤더를 바꿔도 같은 IP 제한을 적용합니다.
            assertRateLimited(guestCreate(client, url, "http://localhost:8080", "192.0.2.4"));

            var cookie = created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
            var restore = HttpRequest.newBuilder(url).header("Cookie", cookie).GET().build();
            assertThat(client.send(restore, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            assertRateLimited(client.send(restore, HttpResponse.BodyHandlers.ofString()));

            var analysis = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                            + "/api/v1/announcements/1024/supplies/2050/eligibility"))
                    .header("Origin", "http://localhost:8080")
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertThat(client.send(analysis, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
            assertRateLimited(client.send(analysis, HttpResponse.BodyHandlers.ofString()));
        }
    }

    private static void assertRateLimited(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.headers().firstValue("Retry-After")).get().asString().matches("[1-9][0-9]*");
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(new JsonMapper().readTree(response.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
    }

    private static HttpResponse<String> guestCreate(HttpClient client, URI url, String origin, String forwarded)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(url).header("Origin", origin).header("X-Forwarded-For", forwarded)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void assertAllMvpScaffoldsClosed(HttpClient client, int port) throws IOException, InterruptedException {
        try (var input = ScaffoldingProfileIntegrationTest.class.getResourceAsStream("/contracts/openapi.yaml")) {
            var contract = new YAMLMapper().readTree(input);
            var pending = new TreeSet<String>();
            contract.at("/x-scaffolding-contract/notImplemented/operationIds").forEach(id -> pending.add(id.asString()));
            int verified = 0;
            for (var path : contract.path("paths").properties()) {
                for (var operation : path.getValue().properties()) {
                    if (!pending.contains(operation.getValue().path("operationId").asString(""))) {
                        continue;
                    }
                    String endpoint = path.getKey().replace("{date}", "2026-11-13").replaceAll("\\{[^}]+}", "1024");
                    var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + endpoint))
                            .method(operation.getKey().toUpperCase(Locale.ROOT), HttpRequest.BodyPublishers.noBody()).build();
                    var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).as("%s %s", operation.getKey(), path.getKey()).isEqualTo(403);
                    verified++;
                }
            }
            assertThat(verified).isEqualTo(pending.size());
        }
    }

    private static ObjectNode contract(String file) throws IOException {
        try (var input = ScaffoldingProfileIntegrationTest.class.getResourceAsStream("/contracts/" + file)) {
            return (ObjectNode) new YAMLMapper().readTree(input);
        }
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
