package kr.co.mycheongyak;

import org.apache.catalina.valves.RemoteIpValve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 터널 뒤에 배포할 때 필요한 상태 확인·방문자 IP 구분·응답 압축을 실제 앱으로 확인합니다(#373).
 * <p>테스트 요청은 127.0.0.1에서 오므로, 신뢰하는 프록시(cloudflared)가 전달한 요청과 같은 조건입니다.
 */
@Testcontainers
class DeploymentReadinessIntegrationTest {
    private static final String LIST = "/api/v1/announcements";
    private static final String TRUST_PROXY = "--FORWARD_HEADERS_STRATEGY=native";
    private static final String[] ONE_READ = {"--my-cheongyak.rate-limit.policies.read.requests=1",
            "--my-cheongyak.rate-limit.policies.read.period=10m"};

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** 상태 확인은 모든 환경에서 로그인 없이 열리고, 상세 정보와 다른 관리 주소는 계속 닫혀 있는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "demo", "test"})
    void healthIsPublicWithoutDetailsInEveryProfile(String profiles) throws Exception {
        try (var app = start(POSTGRES, profiles, "--my-cheongyak.rate-limit.policies.global.requests=1",
                "--my-cheongyak.rate-limit.policies.global.period=10m"); var client = HttpClient.newHttpClient()) {
            // 전역 제한이 1건이어도 반복되는 상태 확인은 429가 되지 않아야 합니다.
            for (int i = 0; i < 5; i++) {
                var health = get(client, app, "/actuator/health");
                assertThat(health.statusCode()).isEqualTo(200);
                assertThat(new JsonMapper().readTree(health.body()))
                        .isEqualTo(new JsonMapper().readTree("{\"status\":\"UP\"}"));
            }
            for (String path : List.of("/actuator", "/actuator/health/db", "/actuator/health/liveness",
                    "/actuator/health/", "/actuator/env", "/actuator/info", "/actuator/metrics")) {
                assertThat(get(client, app, path).statusCode()).as(path).isEqualTo(404);
            }
            var write = HttpRequest.newBuilder(uri(app, "/actuator/health"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertThat(client.send(write, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        }
    }

    /** DB가 멈추면 배포 도구가 알아챌 수 있게 503을 주고, 원인은 응답에 남기지 않는지 확인합니다. */
    @Test
    void healthIsUnavailableWhenDatabaseStops() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:17.12-alpine")) {
            database.start();
            try (var app = start(database, "demo"); var client = HttpClient.newHttpClient()) {
                assertThat(get(client, app, "/actuator/health").statusCode()).isEqualTo(200);
                database.stop();

                var health = get(client, app, "/actuator/health");

                assertThat(health.statusCode()).isEqualTo(503);
                assertThat(new JsonMapper().readTree(health.body()))
                        .isEqualTo(new JsonMapper().readTree("{\"status\":\"DOWN\"}"));
            }
        }
    }

    /** 신뢰하는 프록시를 켜면 방문자마다 요청 제한이 따로 적용되고, 앞에 끼워 넣은 가짜 주소는 무시하는지 확인합니다. */
    @Test
    void trustedProxySeparatesVisitorsAndIgnoresForgedAddresses() throws Exception {
        try (var app = start(POSTGRES, "demo", with(ONE_READ, TRUST_PROXY)); var client = HttpClient.newHttpClient()) {
            assertThat(list(client, app, "203.0.113.1")).isEqualTo(200);
            assertThat(list(client, app, "203.0.113.2")).isEqualTo(200);
            assertThat(list(client, app, "203.0.113.1")).isEqualTo(429);

            // Cloudflare는 방문자가 보낸 값 뒤에 실제 접속 주소를 붙입니다. 앞의 값을 바꿔도 같은 방문자입니다.
            for (String forged : List.of("198.51.100.1", "198.51.100.2", "127.0.0.1", "10.0.0.1", "198.51.100.3, 10.0.0.1",
                    "203.0.113.99", "not-an-ip", "")) {
                assertThat(list(client, app, forged + ", 203.0.113.1")).as(forged).isEqualTo(429);
            }
            // 헤더를 두 줄로 나눠 보내도 마지막 주소가 기준입니다.
            assertThat(list(client, app, "198.51.100.4", "203.0.113.1")).isEqualTo(429);
            // 다른 방문자의 주소를 앞에 적어도 그 방문자의 한도를 쓰지 않습니다.
            assertThat(list(client, app, "203.0.113.3, 203.0.113.1")).isEqualTo(429);
            assertThat(list(client, app, "203.0.113.3")).isEqualTo(200);
        }
    }

    /** demo에서 연 추천·분석·시설 API도 방문자마다 따로 제한하는지 확인합니다(#378). 없는 ID라 외부 호출은 없습니다. */
    @Test
    void guestAnalysisLimitsEachVisitorSeparately() throws Exception {
        var calls = List.of("POST /recommendations", "POST /eligibility/summary",
                "POST /announcements/1/supplies/1/score", "GET /announcements/1/complexes/1/facilities",
                "GET /announcements/1/complexes/1/facilities/1/walking-route");
        var limits = new ArrayList<String>();
        for (String policy : List.of("recommendation", "compute", "external")) {
            limits.add("--my-cheongyak.rate-limit.policies." + policy + ".requests=1");
            limits.add("--my-cheongyak.rate-limit.policies." + policy + ".period=10m");
        }
        try (var app = start(POSTGRES, "demo", with(limits.toArray(String[]::new), TRUST_PROXY));
                var client = HttpClient.newHttpClient()) {
            for (int i = 0; i < calls.size(); i++) {
                String call = calls.get(i);
                String visitor = "203.0.113." + (10 + i);
                assertThat(visit(client, app, call, visitor)).as(call).isIn(401, 404);
                assertThat(visit(client, app, call, visitor)).as(call).isEqualTo(429);
                assertThat(visit(client, app, call, "198.51.100.9, " + visitor)).as("가짜 주소 %s", call).isEqualTo(429);
                assertThat(visit(client, app, call, "203.0.113." + (110 + i))).as("다른 방문자 %s", call).isIn(401, 404);
            }
        }
    }

    /** 설정하지 않으면 전달 헤더를 믿지 않아, 헤더를 바꿔도 같은 접속 IP로 제한하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "demo"})
    void forwardedAddressIsIgnoredByDefault(String profiles) throws Exception {
        try (var app = start(POSTGRES, profiles, ONE_READ); var client = HttpClient.newHttpClient()) {
            assertThat(list(client, app, "203.0.113.1")).isEqualTo(200);
            assertThat(list(client, app, "203.0.113.2")).isEqualTo(429);
        }
    }

    /** 신뢰 범위 밖에서 직접 접속하면 프록시 신뢰를 켜도 전달 헤더를 무시하는지 확인합니다. */
    @Test
    void forwardedAddressFromUntrustedPeerIsIgnored() throws Exception {
        try (var app = start(POSTGRES, "demo", with(ONE_READ, TRUST_PROXY,
                "--server.tomcat.remoteip.internal-proxies=192.0.2.0/24")); var client = HttpClient.newHttpClient()) {
            assertThat(list(client, app, "203.0.113.1")).isEqualTo(200);
            assertThat(list(client, app, "203.0.113.2")).isEqualTo(429);
        }
    }

    /** 방문자가 꾸밀 수 있는 X-Forwarded-Host·Port를 읽지 않도록 Tomcat에 설정됐는지 확인합니다. Cloudflare가 덮어쓰지 않습니다. */
    @Test
    void trustedProxyDoesNotReadForgeableHostAndPort() {
        try (var app = start(POSTGRES, "demo", TRUST_PROXY)) {
            var server = (TomcatWebServer) ((WebServerApplicationContext) app).getWebServer();
            var valves = Arrays.stream(server.getTomcat().getEngine().getPipeline().getValves())
                    .filter(RemoteIpValve.class::isInstance).map(RemoteIpValve.class::cast).toList();

            assertThat(valves).singleElement().satisfies(valve -> {
                assertThat(valve.getHostHeader()).isEmpty();
                assertThat(valve.getPortHeader()).isEmpty();
            });
        }
    }

    /** 큰 JSON 응답을 압축해 보내는지 확인합니다. */
    @Test
    void compressesLargeResponses() throws Exception {
        try (var app = start(POSTGRES, "demo"); var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(uri(app, "/dev/openapi")).header("Accept-Encoding", "gzip").build();

            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).headers()
                    .firstValue("Content-Encoding")).hasValue("gzip");
        }
    }

    private static String[] with(String[] base, String... extra) {
        var all = new ArrayList<>(List.of(base));
        all.addAll(List.of(extra));
        return all.toArray(String[]::new);
    }

    private static ConfigurableApplicationContext start(PostgreSQLContainer database, String profiles,
                                                        String... extra) {
        return new SpringApplicationBuilder(MyCheongyakApplication.class).run(with(new String[] {
            "--spring.profiles.active=" + profiles, "--server.port=0",
            "--my-cheongyak.jwt.issuer=test", "--my-cheongyak.jwt.audience=test",
            "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64,
            "--spring.datasource.url=" + database.getJdbcUrl(),
            "--spring.datasource.username=" + database.getUsername(),
            "--spring.datasource.password=" + database.getPassword(),
            "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080"}, extra));
    }

    private static URI uri(ConfigurableApplicationContext app, String path) {
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static HttpResponse<String> get(HttpClient client, ConfigurableApplicationContext app, String path)
            throws Exception {
        return client.send(HttpRequest.newBuilder(uri(app, path)).timeout(Duration.ofSeconds(20)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static int visit(HttpClient client, ConfigurableApplicationContext app, String call, String forwardedFor)
            throws Exception {
        String[] parts = call.split(" ");
        var body = parts[0].equals("GET") ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString("{\"scope\":\"ALL\"}");
        var request = HttpRequest.newBuilder(uri(app, "/api/v1" + parts[1])).header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json").header("X-Forwarded-For", forwardedFor)
                .method(parts[0], body).build();
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static int list(HttpClient client, ConfigurableApplicationContext app, String... forwardedFor)
            throws Exception {
        var request = HttpRequest.newBuilder(uri(app, LIST));
        for (String value : forwardedFor) {
            request.header("X-Forwarded-For", value);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
