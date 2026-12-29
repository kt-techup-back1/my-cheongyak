package kr.co.mycheongyak;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

/**
 * 가족 항목 값이 서버 로그, 거절 응답, 지표에 남지 않는지 확인합니다(#397, 보안 요구사항 6-1 조치 4).
 * 로그는 기본 로그 수준의 표준 출력·오류만, 지표는 이름과 태그만 봅니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.rate-limit.policies.global.requests=5000",
        "my-cheongyak.rate-limit.policies.write.requests=1000",
        "my-cheongyak.rate-limit.policies.compute.requests=2000",
        "my-cheongyak.rate-limit.policies.recommendation.requests=1000"
})
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class FamilyAnswersNonExposureIntegrationTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();
    private static final String ORIGIN = "http://localhost:8080";
    private static final String DRAFT = "/guest/draft";
    private static final String PROFILE = "/members/me/profile";
    private static final String IMPORT = PROFILE + "/import-draft";

    /** 다른 곳에서 우연히 나오지 않는 값입니다. 아래 답변에만 씁니다. */
    private static final List<String> FAMILY_VALUES = List.of(
            "2019-03-17", "2019-04-23", // 자녀 생년월일·전입일
            "1953-08-29", "2021-07-19", "2018-10-31", // 부모 생년월일·전입일·처분일
            "1991-09-13", "2022-05-27", "6173429", "8264193", "2012-08-14", // 배우자
            "2017-12-07", "137.29", // 가족 주택의 취득일·면적
            "2016-06-21", "2015-02-11"); // 배우자·세대원 당첨일

    private static final String ANSWERS = """
            {"birthDate":"1990-01-01","maritalStatus":"MARRIED","applyingWith":"SPOUSE","isHouseholder":true,
             "ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":false,
             "hasDisqualifiedWinCancellation":false,"householdSize":4,"childCount":1,"householdMembersComplete":true,
             "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
               "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
             "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
               "qualifyingJoinedOn":"2020-01-01","openedOn":"2020-01-01","recognizedPaymentCount":60,"recognizedPaymentWon":6000000,"depositWon":3000000,"wasUsedForWinning":false},
             "household":[
               {"relationship":"LINEAL_DESCENDANT","birthDate":"2019-03-17","joinedHouseholdOn":"2019-04-23",
                "sameResidentRegister":true,"actuallyResidingTogether":true,"isUnmarried":true,"isAdopted":false,
                "ownsHome":false,"ownsHomePreviously":false},
               {"relationship":"LINEAL_ASCENDANT","birthDate":"1953-08-29","joinedHouseholdOn":"2021-07-19",
                "sameResidentRegister":true,"actuallyResidingTogether":true,"ownsHome":true,"ownsHomePreviously":true,
                "disposedHomeOn":"2018-10-31","spouseOwnsHome":false,
                "winningHistory":[{"wonOn":"2015-02-11","supplyCategory":"GENERAL_LOTTERY"}]}],
             "spouse":{"birthDate":"1991-09-13","marriedOn":"2022-05-27","sameResidentRegisterAsApplicant":true,
               "isHouseholder":false,"ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":true,
               "winningHistory":[{"wonOn":"2016-06-21","supplyCategory":"GENERAL_LOTTERY"}],
               "hasDisqualifiedWinCancellation":false,"monthlyIncomeWon":6173429,
               "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                 "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2012-08-14"}]},
               "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                 "qualifyingJoinedOn":"2020-01-01","openedOn":"2020-01-01","recognizedPaymentCount":60,"recognizedPaymentWon":6000000,"depositWon":8264193,
                 "wasUsedForWinning":false}},
             "householdOwnedHomeCount":1,"ownedHomesComplete":true,
             "ownedHomes":[{"ownerRole":"HOUSEHOLD_MEMBER","householdMemberIndex":1,"assetKind":"HOUSE",
               "housingKind":"APARTMENT","exclusiveAreaM2":137.29,"acquiredOn":"2017-12-07"}],
             "factConfirmationDates":{"householdConfirmedOn":"2026-11-13","housingConfirmedOn":"2026-11-13",
               "subscriptionConfirmedOn":"2026-11-13"}}
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        FirstIntegrationTest.configure(properties, POSTGRES, true);
    }

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry meters;
    @MockitoSpyBean Clock clock;
    @LocalServerPort int port;

    @BeforeEach
    void atNoticeDate() {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse("2026-11-12T15:00:00Z"), seoul)).when(clock).withZone(seoul);
    }

    @Test
    void savingAndAnalyzingFamilyAnswersLeavesNoValueInLogsOrMetrics(CapturedOutput output) throws Exception {
        var member = member();
        assertStatus(send(member, "PUT", PROFILE, memberBody(answers())), 200);
        assertStored(send(member, "GET", PROFILE, null));
        analyze(member);

        var created = send(anonymous(), "POST", DRAFT, ANSWERS);
        assertStatus(created, 201);
        var guest = new Caller(null, created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0]);
        assertStatus(send(guest, "PUT", DRAFT, ANSWERS), 200);
        assertStored(send(guest, "GET", DRAFT, null));
        analyze(guest);

        var importer = new Caller(member().token(), guest.cookie());
        assertStatus(send(importer, "POST", IMPORT, "{\"consent\":true,\"overwriteExisting\":false}"), 200);
        assertStored(send(importer, "GET", PROFILE, null));
        analyze(new Caller(importer.token(), null));

        assertRecorded("PUT", "/api/v1" + PROFILE, "200");
        assertRecorded("POST", "/api/v1" + DRAFT, "201");
        assertRecorded("PUT", "/api/v1" + DRAFT, "200");
        assertRecorded("POST", "/api/v1" + IMPORT, "200");
        assertRecorded("POST", "eligibility", "200");
        assertRecorded("POST", "score", "200");
        assertRecorded("POST", "/api/v1/eligibility/summary", "200");
        assertRecorded("POST", "/api/v1/recommendations", "200");
        assertNoFamilyValueIn(output.getAll());
        assertNoFamilyValueInMetrics();
    }

    /** 가족 항목 하나만 계약을 어긴 요청과 JSON 형식이 깨진 요청입니다. 두 경우 모두 다른 가족 값은 그대로 담겨 있습니다. */
    @Test
    void rejectedFamilyAnswersLeaveNoValueInResponseLogOrMetrics(CapturedOutput output) throws Exception {
        var invalid = List.<Consumer<ObjectNode>>of(
                body -> child(body).put("birthDate", "2019-03-17T"),
                body -> child(body).put("joinedHouseholdOn", "2019-04-23-04-23"),
                body -> ((ObjectNode) body.path("spouse")).put("monthlyIncomeWon", -6_173_429),
                body -> ((ObjectNode) body.path("spouse").path("subscriptionAccount")).put("depositWon", "8264193원"),
                body -> ((ObjectNode) body.path("ownedHomes").get(0)).put("exclusiveAreaM2", 100137.29),
                body -> ((ObjectNode) body.path("ownedHomes").get(0)).put("ownerRole", "APPLICANT"),
                body -> child(body).put("2016-06-21", "1991-09-13"));
        var broken = List.of(
                ANSWERS.strip().substring(0, ANSWERS.strip().length() - 1),
                ANSWERS.replace("\"1991-09-13\"", "1991-09-13"),
                ANSWERS.replace("\"monthlyIncomeWon\":6173429", "\"monthlyIncomeWon\":6173429원"),
                ANSWERS.replace("\"birthDate\":\"2019-03-17\"", "\"birthDate\":\"2019-03-17\",\"birthDate\":\"2019-03-17\""),
                ANSWERS + "2017-12-07");

        var member = member();
        var created = send(anonymous(), "POST", DRAFT, ANSWERS);
        assertStatus(created, 201);
        var guest = new Caller(null, created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0]);

        for (var change : invalid) {
            var body = answers();
            change.accept(body);
            assertRejected(send(anonymous(), "POST", DRAFT, body.toString()));
            assertRejected(send(guest, "PUT", DRAFT, body.toString()));
            assertRejected(send(member, "PUT", PROFILE, memberBody(body)));
        }
        for (var body : broken) {
            assertThat(body).isNotEqualTo(ANSWERS);
            assertRejected(send(anonymous(), "POST", DRAFT, body));
            assertRejected(send(guest, "PUT", DRAFT, body));
            assertRejected(send(member, "PUT", PROFILE, body));
        }
        // 고치기 전의 답변은 저장되므로, 위 거절은 바꾼 곳 때문입니다.
        assertStatus(send(member, "PUT", PROFILE, memberBody(answers())), 200);

        assertRecorded("PUT", "/api/v1" + PROFILE, "400");
        assertRecorded("POST", "/api/v1" + DRAFT, "400");
        assertRecorded("PUT", "/api/v1" + DRAFT, "400");
        assertNoFamilyValueIn(output.getAll());
        assertNoFamilyValueInMetrics();
    }

    private void analyze(Caller caller) throws Exception {
        for (int supply = 2050; supply <= 2056; supply++) {
            String path = "/announcements/1024/supplies/" + supply;
            String model = supply == 2050 ? "&housingModelId=3101" : "";
            for (String applicant : List.of("SELF", "SPOUSE")) {
                assertStatus(send(caller, "POST", path + "/eligibility?applicant=" + applicant + model, null), 200);
            }
            assertStatus(send(caller, "POST", path + "/score", null), 200);
        }
        var summary = send(caller, "POST", "/eligibility/summary", null);
        assertStatus(summary, 200);
        assertThat(JSON.readTree(summary.body()).path("groups").valueStream()
                .mapToInt(group -> group.path("total").asInt()).sum()).isPositive();
        var recommendations = send(caller, "POST", "/recommendations", "{\"scope\":\"ALL\"}");
        assertStatus(recommendations, 200);
        assertThat(JSON.readTree(recommendations.body()).path("items").isEmpty()).isFalse();
    }

    /** 빈 통과를 막습니다. 본인에게 보여 주는 저장 결과에는 모든 값이 있어야 합니다. */
    private static void assertStored(HttpResponse<String> response) {
        assertStatus(response, 200);
        assertThat(response.body()).contains(FAMILY_VALUES);
    }

    private static void assertRejected(HttpResponse<String> response) {
        assertStatus(response, 400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_REQUEST");
        assertNoFamilyValueIn(response.body());
    }

    private static void assertStatus(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("%s %s", response.uri(), response.body()).isEqualTo(status);
    }

    private static void assertNoFamilyValueIn(String text) {
        assertThat(text).doesNotContain(FAMILY_VALUES);
    }

    /** 지표는 응답을 보낸 뒤에 기록되므로 잠시 기다립니다. */
    private void assertRecorded(String method, String uri, String status) throws InterruptedException {
        for (int attempt = 0; attempt < 50 && !recorded(method, uri, status); attempt++) {
            Thread.sleep(20);
        }
        assertThat(recorded(method, uri, status)).as("%s %s %s 지표", method, uri, status).isTrue();
    }

    private boolean recorded(String method, String uri, String status) {
        return meters.find("http.server.requests").tags("method", method, "status", status).timers().stream()
                .filter(timer -> timer.getId().getTag("uri").endsWith(uri))
                .mapToLong(Timer::count).sum() > 0;
    }

    private void assertNoFamilyValueInMetrics() {
        assertThat(meters.getMeters()).isNotEmpty().allSatisfy(meter -> {
            assertNoFamilyValueIn(meter.getId().getName());
            meter.getId().getTags().forEach(tag -> {
                assertNoFamilyValueIn(tag.getKey());
                assertNoFamilyValueIn(tag.getValue());
            });
        });
    }

    private static ObjectNode answers() {
        return (ObjectNode) JSON.readTree(ANSWERS);
    }

    private static ObjectNode child(ObjectNode answers) {
        return (ObjectNode) answers.path("household").get(0);
    }

    private static String memberBody(ObjectNode answers) {
        return answers.deepCopy().put("clientSchemaVersion", 2).putNull("revision").toString();
    }

    private Caller member() throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        return new Caller(FirstIntegrationTest.sessionToken(jdbc, id, "USER"), null);
    }

    private static Caller anonymous() {
        return new Caller(null, null);
    }

    private HttpResponse<String> send(Caller caller, String method, String path, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", ORIGIN).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (caller.token() != null) {
            request.header("Authorization", "Bearer " + caller.token());
        }
        if (caller.cookie() != null) {
            request.header("Cookie", caller.cookie());
        }
        if (IMPORT.equals(path)) {
            request.header("Idempotency-Key", UUID.randomUUID().toString());
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Caller(String token, String cookie) {
    }
}
