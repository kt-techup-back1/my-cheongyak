package kr.co.mycheongyak;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 배포에서 쓸 환경 변수로 태아 수 수집을 켠 앱에서 거부·저장·철회·이관을 실제 HTTP로 확인합니다(#376). */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class UnbornConsentIntegrationTest {
    private static final String ENABLED = "MYCHEONGYAK_PRIVACY_SENSITIVEPROFILECOLLECTIONENABLED";
    private static final String ORIGIN = "http://localhost:8080";
    private static final String PROFILE = "/members/me/profile";
    private static final String DRAFT = "/guest/draft";
    private static final String FIELD = "unbornChildCount";
    private static final JsonMapper JSON = new JsonMapper();
    /** 비회원 화면이 보내는 모양입니다. 시·군·구는 묻지 않고, 모르는 항목은 null입니다. */
    private static final String GUEST_ANSWERS = """
            {"birthDate":"1990-01-01",
             "residence":{"current":{"sidoCode":"11"},"overseasStayExceeded":null,
                 "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2015-03-02"}]},
             "subscriptionAccount":{"type":"HOUSING_SUBSCRIPTION_SAVINGS","qualifyingJoinedOn":"2019-03-15",
                 "recognizedAmountWon":3000000}}
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");
    private static ConfigurableApplicationContext app;
    private static HttpClient client;

    @BeforeAll
    static void start() {
        app = run("true");
        client = HttpClient.newHttpClient();
    }

    @AfterAll
    static void stop() {
        client.close();
        app.close();
    }

    @Test
    void screenAsksOnlyWhereTheEnvironmentVariableIsOn() throws Exception {
        assertThat(page(app)).contains("data-unborn=\"on\"");
        try (var closed = run("false")) {
            assertThat(page(closed)).contains("data-unborn=\"off\"");
        }
    }

    /** Given 동의하지 않은 회원 · When 가구 정보를 확인일과 함께 저장 · Then 저장되고 태아 수는 0이 아니라 미입력입니다. */
    @Test
    void refusingMemberStillSavesAndConfirmsHousehold() throws Exception {
        String token = logIn();

        var saved = put(token, household(null));

        assertThat(saved.statusCode()).isEqualTo(200);
        var profile = JSON.readTree(saved.body());
        assertThat(profile.path(FIELD).isNumber()).isFalse();
        assertThat(profile.path("factConfirmationDates").path("householdConfirmedOn").isString()).isTrue();
    }

    /** Given 동의하고 저장한 회원 · When 철회 요청으로 값만 비움 · Then DB에서 지워지고 가구 확인일은 남습니다. */
    @Test
    void withdrawalErasesTheStoredCountAndKeepsConfirmation() throws Exception {
        String token = logIn();
        var saved = put(token, household(2));
        assertThat(saved.statusCode()).isEqualTo(200);
        var profile = (ObjectNode) JSON.readTree(saved.body());
        assertThat(profile.path(FIELD).intValue()).isEqualTo(2);
        assertThat(storedCounts(2)).isEqualTo(1);

        var withdrawn = put(token, profile.put("clientSchemaVersion", 2).putNull(FIELD));

        assertThat(withdrawn.statusCode()).isEqualTo(200);
        var after = JSON.readTree(withdrawn.body());
        assertThat(after.path(FIELD).isNumber()).isFalse();
        assertThat(after.path("factConfirmationDates")).isEqualTo(profile.path("factConfirmationDates"));
        assertThat(storedCounts(2)).isZero();
    }

    /** Given 비회원이 동의하고 답함 · When 저장한 뒤 계정으로 이관 · Then 값이 옮겨지고 임시 답변은 사라집니다. */
    @Test
    void guestCountIsStoredWithScreenAnswersAndImported() throws Exception {
        var answers = ((ObjectNode) JSON.readTree(GUEST_ANSWERS)).put(FIELD, 3);
        var created = send("POST", DRAFT, null, null, answers.toString());
        assertThat(created.statusCode()).isEqualTo(201);
        String cookie = created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

        var imported = send("POST", PROFILE + "/import-draft", logIn(), cookie,
                "{\"consent\":true,\"overwriteExisting\":false}");

        assertThat(imported.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(imported.body()).path(FIELD).intValue()).isEqualTo(3);
        assertThat(send("GET", DRAFT, null, cookie, null).statusCode()).isEqualTo(404);
    }

    /** Given 비회원이 동의하고 저장함 · When 철회해 값을 뺀 답변으로 교체 · Then 저장된 답변에 태아 수가 없습니다. */
    @Test
    void guestWithdrawalErasesOnlyTheCount() throws Exception {
        var answers = (ObjectNode) JSON.readTree(GUEST_ANSWERS);
        var created = send("POST", DRAFT, null, null, answers.deepCopy().put(FIELD, 4).toString());
        String cookie = created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

        assertThat(send("PUT", DRAFT, null, cookie, answers.toString()).statusCode()).isEqualTo(200);

        assertThat(JSON.readTree(send("GET", DRAFT, null, cookie, null).body()).path("answers")).isEqualTo(answers);
    }

    /** Given 태아 수를 저장한 비회원 · When 수집 설정이 꺼진 앱에서 분석 · Then 거절하지 않고 미입력으로 분석하며 새 저장만 막습니다. */
    @Test
    void closedCollectionTreatsStoredCountAsUnanswered() throws Exception {
        var answers = ((ObjectNode) JSON.readTree(GUEST_ANSWERS)).put(FIELD, 2);
        String cookie = send("POST", DRAFT, null, null, answers.toString())
                .headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        try (var closed = run("false")) {
            assertThat(send(closed, "POST", "/eligibility/summary", null, cookie, null).statusCode()).isEqualTo(200);
            assertThat(send(closed, "PUT", DRAFT, null, cookie, answers.toString()).statusCode()).isEqualTo(400);
        }
    }

    /** Given 허용 범위를 벗어난 값 · When 저장 · Then 400이고 응답과 서버 로그에 태아 수가 남지 않습니다. */
    @Test
    void rejectedCountIsNotExposedInResponseOrLog(CapturedOutput output) throws Exception {
        String token = logIn();

        for (var rejected : new HttpResponse<?>[] {put(token, household(9753)),
                send("POST", DRAFT, null, null, "{\"" + FIELD + "\":9753}")}) {
            assertThat(rejected.statusCode()).isEqualTo(400);
            assertThat((String) rejected.body()).contains("INVALID_REQUEST").doesNotContain("9753", FIELD);
        }
        assertThat(put(token, household(1)).statusCode()).isEqualTo(200);
        assertThat(output.getAll()).doesNotContain("9753", FIELD);
    }

    private static ObjectNode household(Integer unborn) {
        var input = JSON.createObjectNode().put("clientSchemaVersion", 2).put("maritalStatus", "SINGLE")
                .put("applyingWith", "ALONE").put("householdSize", 1).put("childCount", 0)
                .put("householdMembersComplete", true);
        input.putArray("household");
        if (unborn != null) {
            input.put(FIELD, unborn);
        }
        input.putObject("factConfirmationDates")
                .put("householdConfirmedOn", LocalDate.now(ZoneId.of("Asia/Seoul")).toString());
        return input;
    }

    private static int storedCounts(int value) {
        return app.getBean(JdbcTemplate.class).queryForObject(
                "select count(*) from member_profile where unborn_child_count = ?", Integer.class, value);
    }

    private static HttpResponse<String> put(String token, JsonNode body) throws Exception {
        return send("PUT", PROFILE, token, null, body.toString());
    }

    private static String logIn() throws Exception {
        String credentials = "\"email\":\"" + UUID.randomUUID() + "@example.test\",\"password\":\"fixture\"";
        assertThat(send("POST", "/auth/signup", null, null, "{" + credentials
                + ",\"notificationChoice\":{\"inApp\":true,\"email\":false}}").statusCode()).isEqualTo(201);
        return JSON.readTree(send("POST", "/auth/login", null, null, "{" + credentials + "}").body())
                .path("accessToken").asString();
    }

    private static HttpResponse<String> send(String method, String path, String token, String cookie, String body)
            throws Exception {
        return send(app, method, path, token, cookie, body);
    }

    private static HttpResponse<String> send(ConfigurableApplicationContext target, String method, String path,
                                             String token, String cookie, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(target, "/api/v1" + path)).header("Origin", ORIGIN)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (path.endsWith("import-draft")) {
            request.header("Idempotency-Key", UUID.randomUUID().toString());
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String page(ConfigurableApplicationContext target) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(target, "/")).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private static URI uri(ConfigurableApplicationContext target, String path) {
        int port = ((WebServerApplicationContext) target).getWebServer().getPort();
        return URI.create("http://localhost:" + port + path);
    }

    private static ConfigurableApplicationContext run(String collection) {
        var variables = new HashMap<String, Object>(System.getenv());
        variables.put(ENABLED, collection);
        var environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        return new SpringApplicationBuilder(MyCheongyakApplication.class).environment(environment)
                .run("--spring.profiles.active=test", "--server.port=0",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--spring.flyway.enabled=true", "--my-cheongyak.origin=" + ORIGIN);
    }
}
