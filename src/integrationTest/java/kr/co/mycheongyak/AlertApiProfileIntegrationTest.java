package kr.co.mycheongyak;

import kr.co.mycheongyak.personalization.application.DeadlineMailWorker;
import kr.co.mycheongyak.personalization.application.DeadlineNotifications;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 실행 환경과 ALERT_API_ENABLED 설정에 따른 관심 공고 API의 노출 범위를 실제 앱으로 확인합니다(#315). */
@Testcontainers
class AlertApiProfileIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String STATUS = "{\"status\":\"INTERESTED\",\"bookmarked\":true}";

    /** 운영에서 계속 차단할 API. demo는 이 중 알림 API만 공개한다. */
    private static final List<Call> STILL_CLOSED = List.of(
            new Call("GET", "/notifications"),
            new Call("PUT", "/notifications/1/read"),
            new Call("GET", "/notifications/settings"),
            new Call("PUT", "/notifications/settings"),
            new Call("GET", "/members/me/profile"),
            new Call("PUT", "/members/me/profile"),
            new Call("GET", "/members/me/preferences"),
            new Call("PUT", "/members/me/preferences"),
            new Call("POST", "/members/me/profile/import-draft"),
            new Call("DELETE", "/members/me"),
            new Call("POST", "/auth/kakao/link"),
            new Call("POST", "/auth/email-verification/request"),
            new Call("POST", "/admin/announcements/1/cancellation"),
            new Call("GET", "/dashboard"));

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** Given 운영 기본 설정 · When 로그인한 회원이 관심 API를 호출 · Then 지금처럼 403입니다. */
    @Test
    void productionKeepsInterestApisClosedByDefault() throws Exception {
        try (var app = production(); var client = HttpClient.newHttpClient()) {
            String token = signUpAndLogIn(client, app);
            for (Call call : interestCalls(1)) {
                assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(403);
                assertThat(send(client, app, call, null).statusCode()).as("비로그인 %s", call).isEqualTo(403);
            }
        }
    }

    /** Given 운영에서 설정을 켬 · When 관심 API와 다른 회원 API를 호출 · Then 관심 API 3개만 열립니다. */
    @Test
    void productionOpensOnlyInterestApisWhenActivated() throws Exception {
        try (var app = production("--ALERT_API_ENABLED=true"); var client = HttpClient.newHttpClient()) {
            verifyInterestApisOpen(client, app);
            String token = signUpAndLogIn(client, app);
            for (Call call : STILL_CLOSED) {
                assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(403);
            }
        }
    }

    /** Given demo 기본 설정 · When 관심 API 호출 · Then 관심 API를 열고 알림은 단독 demo에서만 공개합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void demoOpensInterestApisForVerificationBeforeProduction(String profiles) throws Exception {
        try (var app = start(profiles); var client = HttpClient.newHttpClient()) {
            verifyInterestApisOpen(client, app);
            String token = signUpAndLogIn(client, app);
            for (Call call : STILL_CLOSED) {
                if (profiles.equals("demo") && call.path().startsWith("/notifications")) {
                    assertThat(send(client, app, call, null).statusCode()).as("%s", call).isEqualTo(401);
                    int expected = call.path().endsWith("/read") ? 404 : 200;
                    assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(expected);
                } else {
                    assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(403);
                }
            }
        }
    }

    /** Given 설정을 끔 · When 개발·demo에서 호출 · Then 관심 API가 닫힙니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "local", "test"})
    void switchClosesInterestApisOutsideProductionToo(String profiles) throws Exception {
        try (var app = start(profiles, "--ALERT_API_ENABLED=false"); var client = HttpClient.newHttpClient()) {
            String token = signUpAndLogIn(client, app);
            if (profiles.equals("demo")) {
                var request = HttpRequest.newBuilder(uri(app, "/").resolve("/dev/openapi")).GET().build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                var paths = new JsonMapper().readTree(response.body()).path("paths").propertyNames();
                assertThat(paths).isNotEmpty().noneMatch(path -> path.startsWith("/notifications"));
                for (Call call : STILL_CLOSED) {
                    if (call.path().startsWith("/notifications")) {
                        assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(403);
                    }
                }
            }
            for (Call call : interestCalls(1)) {
                assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(403);
            }
        }
    }

    /** Given 개발 환경 · When 설정과 무관하게 알림 API 호출 · Then 로그인 회원에게 수신 설정을 제공합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"true", "false"})
    void developmentNotificationApisIgnoreTheSwitch(String enabled) throws Exception {
        try (var app = start("test", "--ALERT_API_ENABLED=" + enabled); var client = HttpClient.newHttpClient()) {
            String token = signUpAndLogIn(client, app);
            var call = new Call("GET", "/notifications/settings");
            var response = send(client, app, call, token);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
            assertThat(new JsonMapper().readTree(response.body()).path("items").size()).isEqualTo(12);
            assertThat(send(client, app, call, null).statusCode()).isEqualTo(401);
        }
    }

    /** 비로그인은 401, 로그인 회원은 Origin 없이 Bearer만으로 조회·저장·해제가 됩니다. */
    private static void verifyInterestApisOpen(HttpClient client, ConfigurableApplicationContext app)
            throws Exception {
        long announcement = insertAnnouncement(app);
        for (Call call : interestCalls(announcement)) {
            assertThat(send(client, app, call, null).statusCode()).as("비로그인 %s", call).isEqualTo(401);
        }
        String token = signUpAndLogIn(client, app);
        var expected = List.of(200, 200, 204);
        var calls = interestCalls(announcement);
        for (int i = 0; i < calls.size(); i++) {
            var response = send(client, app, calls.get(i), token);
            assertThat(response.statusCode()).as("%s", calls.get(i)).isEqualTo(expected.get(i));
            assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"development,demo", "shared-dev,demo", "demo,prod"})
    void mixedDemoNeverCreatesOrClaimsEvenWithBothSwitchesOn(String profiles) throws Exception {
        try (var app = start(profiles, "--my-cheongyak.alerts.api-enabled=true",
                "--DEMO_MAIL_ENABLED=true", "--DEMO_DEADLINE_ENABLED=true",
                "--my-cheongyak.resend.api-key=", "--spring.flyway.url=" + POSTGRES.getJdbcUrl(),
                "--spring.flyway.user=" + POSTGRES.getUsername(), "--spring.flyway.password=" + POSTGRES.getPassword());
             var client = HttpClient.newHttpClient()) {
            String token = signUpAndLogIn(client, app);
            for (Call call : STILL_CLOSED) {
                if (call.path().startsWith("/notifications")) {
                    assertThat(send(client, app, call, token).statusCode()).as("%s", call).isEqualTo(403);
                }
            }
            var request = HttpRequest.newBuilder(uri(app, "/").resolve("/dev/openapi")).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            var paths = new JsonMapper().readTree(response.body()).path("paths").propertyNames();
            assertThat(paths).isNotEmpty().noneMatch(path -> path.startsWith("/notifications"));
            var jdbc = app.getBean(JdbcTemplate.class);
            long member = jdbc.queryForObject("""
                    insert into member (created_at, updated_at) values (now(), now()) returning id
                    """, Long.class);
            long notification = jdbc.queryForObject("""
                    insert into notification (member_id, announcement_id, type, event_key, created_at)
                    values (?, ?, 'RECEIPT_DEADLINE', 'deadline:2025-12-25:D3', now()) returning id
                    """, Long.class, member, insertAnnouncement(app));
            jdbc.update("""
                    insert into notification_email_delivery (notification_id, status, attempt_count, next_attempt_at)
                    values (?, 'PENDING', 0, now() - interval '1 minute')
                    """, notification);
            var generators = app.getBeanProvider(DeadlineNotifications.class);
            assertThat(generators.getIfAvailable()).isNull();
            assertThat(jdbc.queryForObject("select count(*) from notification where member_id = ?", Long.class, member))
                    .isOne();
            var workers = app.getBeanProvider(DeadlineMailWorker.class);
            workers.ifAvailable(DeadlineMailWorker::scheduled);
            assertThat(workers.getIfAvailable()).isNull();
            assertThat(jdbc.queryForObject("""
                    select status = 'PENDING' and attempt_count = 0 and first_attempted_at is null
                           and lease_token is null and lease_until is null
                    from notification_email_delivery where notification_id = ?
                    """, Boolean.class, notification)).isTrue();
        }
    }

    private static List<Call> interestCalls(long announcement) {
        return List.of(new Call("GET", "/interests"), new Call("PUT", "/interests/" + announcement),
                new Call("DELETE", "/interests/" + announcement));
    }

    private static long insertAnnouncement(ConfigurableApplicationContext app) {
        return app.getBean(JdbcTemplate.class).queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, source_status,
                        revision, notice_fingerprint, updated_at, last_seen_at)
                values ('APPLYHOME', ?, '1', '공개 설정 표본', 'SEOUL', 'ACTIVE', 1, repeat('a', 64), now(), now())
                returning id
                """, Long.class, UUID.randomUUID().toString());
    }

    private static String signUpAndLogIn(HttpClient client, ConfigurableApplicationContext app) throws Exception {
        String credentials = "\"email\":\"" + UUID.randomUUID() + "@example.test\",\"password\":\"fixture\"";
        assertThat(post(client, app, "/auth/signup", "{" + credentials
                + ",\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
        var login = post(client, app, "/auth/login", "{" + credentials + "}");
        assertThat(login.statusCode()).isEqualTo(200);
        return new JsonMapper().readTree(login.body()).path("accessToken").asString();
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

    private static URI uri(ConfigurableApplicationContext app, String path) {
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        return URI.create("http://localhost:" + port + "/api/v1" + path);
    }

    private static HttpResponse<String> post(HttpClient client, ConfigurableApplicationContext app, String path,
                                             String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(app, path)).header("Origin", ORIGIN)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** 일부러 Origin을 붙이지 않습니다. 회원 쓰기 API는 Authorization 헤더만으로 통과해야 합니다. */
    private static HttpResponse<String> send(HttpClient client, ConfigurableApplicationContext app, Call call,
                                             String token) throws Exception {
        boolean body = call.method().equals("PUT") || call.method().equals("POST");
        String payload = call.path().equals("/notifications/settings") ? "{\"items\":[]}" : STATUS;
        if (call.path().endsWith("/read")) {
            body = false;
        }
        var request = HttpRequest.newBuilder(uri(app, call.path())).header("Content-Type", "application/json")
                .method(call.method(), body ? HttpRequest.BodyPublishers.ofString(payload)
                        : HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Call(String method, String path) {
    }
}
