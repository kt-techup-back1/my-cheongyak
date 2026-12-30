package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실행 환경별 JWT 설정 요구와 가입·로그인 노출 범위를 실제 앱으로 확인합니다(#81). */
@Testcontainers
class SignInProfileIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** 운영·개발·테스트 환경 모두에서 가입·로그인이 되고 쿠키 보안 속성이 같은지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "local", "test"})
    void signsUpAndLogsInWithTheSameCookieAttributes(String profiles) throws Exception {
        // 개발 프로필은 JWT 설정 없이, 프로필 없음(운영)은 명시한 설정으로 시작합니다.
        var jwt = profiles.isEmpty()
                ? new String[] {"--my-cheongyak.jwt.issuer=production-like", "--my-cheongyak.jwt.audience=production-like",
                        "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64,
                        "--SIGN_IN_ENABLED=true"}
                : new String[0];
        try (var app = start(profiles, jwt); var client = HttpClient.newHttpClient()) {
            String email = "profile-" + profiles + "@example.test";

            assertThat(post(client, app, "/auth/signup", "{\"email\":\"" + email + "\",\"password\":\"fixture\","
                    + "\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
            var login = post(client, app, "/auth/login",
                    "{\"email\":\"" + email + "\",\"password\":\"fixture\"}");

            assertThat(login.statusCode()).isEqualTo(200);
            assertThat(login.headers().firstValue("Cache-Control")).hasValue("no-store");
            assertThat(login.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("Max-Age=1209600", "Path=/api/v1/auth", "Secure", "HttpOnly", "SameSite=Lax")
                    .doesNotContain("Domain=");
            String token = new JsonMapper().readTree(login.body()).path("accessToken").asString();
            var member = HttpRequest.newBuilder(uri(app, "/interests"))
                    .header("Authorization", "Bearer " + token).GET().build();
            assertThat(client.send(member, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(profiles.isEmpty() ? 403 : 200);
        }
    }

    /** 운영에서는 구현된 인증 API만 열고, 미구현 API와 다른 Origin은 403인지 확인합니다. */
    @Test
    void productionOpensOnlyImplementedSignInOperations() throws Exception {
        try (var app = start("", "--SIGN_IN_ENABLED=true", "--my-cheongyak.jwt.issuer=production-like",
                "--my-cheongyak.jwt.audience=production-like",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64);
                var client = HttpClient.newHttpClient()) {
            for (String path : List.of("/auth/password-reset/request",
                    "/auth/password-reset/confirm", "/auth/email-verification/confirm",
                    "/auth/email-verification/request", "/auth/kakao/link", "/admin/announcements/1/cancellation")) {
                assertThat(post(client, app, path, "{}").statusCode()).as(path).isEqualTo(403);
            }
            assertThat(post(client, app, "/auth/reissue", "").statusCode()).isEqualTo(401);
            assertThat(post(client, app, "/auth/logout", "").statusCode()).isEqualTo(204);
            assertThat(page(client, app)).contains("data-email=\"off\"");
            var foreign = HttpRequest.newBuilder(uri(app, "/auth/login")).header("Origin", "http://other.example.test")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
            assertThat(client.send(foreign, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        }
    }

    /** 카카오 키가 없어도 앱은 뜨고 카카오 로그인 API만 503이며, 쿠키나 거래를 만들지 않습니다(#180). */
    @Test
    void missingKakaoKeysCloseOnlyKakaoLogin() throws Exception {
        try (var app = start("test", "--KAKAO_REST_API_KEY=", "--KAKAO_CLIENT_SECRET=", "--KAKAO_ADMIN_KEY=",
                "--KAKAO_LOGIN_REDIRECT_URI="); var client = HttpClient.newHttpClient()) {
            String token = "A".repeat(43);
            for (String path : List.of("/auth/kakao?mode=LOGIN", "/auth/kakao/callback?code=fixture&state=" + token)) {
                var response = kakao(client, app, path);
                assertThat(response.statusCode()).as(path).isEqualTo(503);
                assertThat(response.body()).as(path).contains("DEPENDENCY_UNAVAILABLE");
                assertThat(response.headers().firstValue("Cache-Control")).as(path).hasValue("no-store");
                assertThat(response.headers().firstValue("Set-Cookie")).as(path).isEmpty();
            }
            assertThat(post(client, app, "/auth/login", "{\"email\":\"none@example.test\",\"password\":\"fixture\"}")
                    .statusCode()).isEqualTo(401);
        }
    }

    /** 카카오 로그인은 키가 있어도 개발 프로필 밖에서는 열리지 않습니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "demo"})
    void kakaoLoginStaysClosedOutsideDevelopment(String profiles) throws Exception {
        try (var app = start(profiles, "--SIGN_IN_ENABLED=true", "--KAKAO_REST_API_KEY=fixture",
                "--KAKAO_CLIENT_SECRET=fixture", "--KAKAO_LOGIN_REDIRECT_URI=http://localhost:8080/callback",
                "--my-cheongyak.jwt.issuer=production-like", "--my-cheongyak.jwt.audience=production-like",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64);
                var client = HttpClient.newHttpClient()) {
            assertThat(kakao(client, app, "/auth/kakao").statusCode()).isEqualTo(403);
            assertThat(kakao(client, app, "/auth/kakao/callback?code=fixture&state=fixture").statusCode()).isEqualTo(403);
            assertThat(post(client, app, "/auth/kakao/link", "{\"consent\":true}").statusCode()).isEqualTo(403);
        }
    }

    private static HttpResponse<String> kakao(HttpClient client, ConfigurableApplicationContext app, String path)
            throws Exception {
        return client.send(HttpRequest.newBuilder(uri(app, path))
                .header("Cookie", "mycheongyak_kakao_tx=" + "A".repeat(43)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** 이메일 인증 API는 가입·로그인과 별개로 EMAIL_AUTH_ENABLED=true일 때만 운영에서 열립니다(#181). */
    @Test
    void productionOpensEmailOperationsOnlyWhenActivated() throws Exception {
        try (var app = start("", "--EMAIL_AUTH_ENABLED=true", "--my-cheongyak.jwt.issuer=production-like",
                "--my-cheongyak.jwt.audience=production-like",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64);
                var client = HttpClient.newHttpClient()) {
            assertThat(post(client, app, "/auth/password-reset/request",
                    "{\"email\":\"closed@example.test\"}").statusCode()).isEqualTo(202);
            assertThat(post(client, app, "/auth/password-reset/confirm",
                    "{\"token\":\"unknown\",\"newPassword\":\"fixture\"}").statusCode()).isEqualTo(400);
            assertThat(post(client, app, "/auth/email-verification/confirm",
                    "{\"token\":\"unknown\"}").statusCode()).isEqualTo(400);
            assertThat(post(client, app, "/auth/email-verification/request", "").statusCode()).isEqualTo(401);
            assertThat(post(client, app, "/auth/login", "{}").statusCode()).isEqualTo(403);
            assertThat(page(client, app)).contains("data-email=\"on\"");
        }
    }

    /** 시연 환경은 메일 발송이 차단되므로 이메일 인증 API를 열지 않습니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoKeepsEmailOperationsClosed(String profiles) throws Exception {
        try (var app = start(profiles); var client = HttpClient.newHttpClient()) {
            assertThat(post(client, app, "/auth/password-reset/request", "{}").statusCode()).isEqualTo(403);
            assertThat(post(client, app, "/auth/email-verification/confirm", "{}").statusCode()).isEqualTo(403);
            assertThat(page(client, app)).contains("data-email=\"off\"");
        }
    }

    /** 운영에서 JWT 키 설정이 빠지면 서버가 아예 켜지지 않는지 확인합니다. */
    @Test
    void productionRefusesToStartWithoutJwtSettings() {
        assertThatThrownBy(() -> start("").close())
                .hasStackTraceContaining("ACCESS_JWT_SECRET_BASE64");
    }

    /** 운영은 SIGN_IN_ENABLED로 활성화하기 전까지 가입·로그인을 닫아 두는지 확인합니다. */
    @Test
    void productionKeepsSignInClosedUntilItIsActivated() throws Exception {
        try (var app = start("", "--my-cheongyak.jwt.issuer=production-like",
                "--my-cheongyak.jwt.audience=production-like",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64);
                var client = HttpClient.newHttpClient()) {
            assertThat(post(client, app, "/auth/signup", "{}").statusCode()).isEqualTo(403);
            assertThat(post(client, app, "/auth/login", "{}").statusCode()).isEqualTo(403);
            assertThat(post(client, app, "/auth/reissue", "{}").statusCode()).isEqualTo(403);
            assertThat(post(client, app, "/auth/logout", "{}").statusCode()).isEqualTo(403);
        }
    }

    /** 시연 환경은 JWT 설정 없이 켜지고, 활성화를 끄면 가입·로그인은 닫혀 있는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoStartsWithoutJwtAndKeepsSignInClosed(String profiles) throws Exception {
        try (var app = start(profiles, "--SIGN_IN_ENABLED=false"); var client = HttpClient.newHttpClient()) {
            assertThat(post(client, app, "/auth/signup", "{}").statusCode()).isEqualTo(403);
            assertThat(post(client, app, "/auth/login", "{}").statusCode()).isEqualTo(403);
        }
    }

    /** demo는 운영 활성화 전에 동작을 검증하는 환경이라 JWT 설정 없이도 가입·로그인이 됩니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoOpensSignInForVerificationBeforeProduction(String profiles) throws Exception {
        try (var app = start(profiles); var client = HttpClient.newHttpClient()) {
            String credentials = "\"email\":\"demo-" + profiles.length() + "@example.test\",\"password\":\"fixture\"";

            assertThat(post(client, app, "/auth/signup", "{" + credentials
                    + ",\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
            assertThat(post(client, app, "/auth/login", "{" + credentials + "}").statusCode()).isEqualTo(200);
            assertThat(post(client, app, "/auth/reissue", "").statusCode()).isEqualTo(401);
            assertThat(post(client, app, "/auth/logout", "").statusCode()).isEqualTo(204);
        }
    }

    /** 가입·로그인이 켜진 demo의 Swagger에는 두 API가 보이고, 꺼진 demo에서는 보이지 않는지 확인합니다. */
    @Test
    void demoSwaggerListsSignInOnlyWhileItIsEnabled() throws Exception {
        var signIn = List.of("signUp", "login", "reissue", "logout");
        for (boolean enabled : List.of(true, false)) {
            // Given: demo 프로필을 SIGN_IN_ENABLED=true와 false로 각각 실행합니다.
            try (var app = start("demo", "--SIGN_IN_ENABLED=" + enabled); var client = HttpClient.newHttpClient()) {
                // When: /dev/openapi를 읽습니다.
                var response = client.send(HttpRequest.newBuilder(uri(app, "/").resolve("/dev/openapi")).build(),
                        HttpResponse.BodyHandlers.ofString());
                var listed = new ArrayList<String>();
                new JsonMapper().readTree(response.body()).path("paths").forEach(path -> path.forEach(operation ->
                        listed.add(operation.path("operationId").asString())));

                // Then: true면 이 설정으로 열리는 네 API가 있고, false면 없으며, 미구현(501) API는 어느 쪽에도 없습니다.
                assertThat(listed).contains("getAnnouncement").noneMatch(notImplemented()::contains);
                if (enabled) {
                    assertThat(listed).containsAll(signIn);
                } else {
                    assertThat(listed).doesNotContainAnyElementsOf(signIn);
                }
            }
        }
    }

    private static List<String> notImplemented() throws Exception {
        try (var input = SignInProfileIntegrationTest.class.getResourceAsStream("/contracts/openapi.yaml")) {
            var ids = new ArrayList<String>();
            var operations = new YAMLMapper().readTree(input).at("/x-scaffolding-contract/notImplemented/operationIds");
            assertThat(operations.isArray()).isTrue();
            operations.forEach(id -> ids.add(id.asString()));
            assertThat(ids).doesNotContain("getCalendarSummary", "getCalendarDay", "listAnnouncementMapPins",
                    "getDashboard", "estimateFinances");
            return ids;
        }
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

    private static URI uri(ConfigurableApplicationContext app, String path) {
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        return URI.create("http://localhost:" + port + "/api/v1" + path);
    }

    private static String page(HttpClient client, ConfigurableApplicationContext app) throws Exception {
        var request = HttpRequest.newBuilder(uri(app, "/").resolve("/")).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }

    private static HttpResponse<String> post(HttpClient client, ConfigurableApplicationContext app, String path,
                                             String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(app, path)).header("Origin", ORIGIN)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
