package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

/**
 * 같은 답변을 회원 프로필과 비회원 임시 답변에 각각 저장하고 모든 분석 응답을 비교합니다(#384).
 * 실패하면 로그인하기 전과 후에 같은 사람의 자격·가점·추천이 다르게 보일 수 있습니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.privacy.sensitive-profile-collection-enabled=true",
        "my-cheongyak.rate-limit.policies.global.requests=5000",
        "my-cheongyak.rate-limit.policies.write.requests=1000",
        "my-cheongyak.rate-limit.policies.compute.requests=2000",
        "my-cheongyak.rate-limit.policies.recommendation.requests=1000"
})
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class GuestMemberAnalysisParityIntegrationTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();
    private static final String ORIGIN = "http://localhost:8080";
    private static final String DRAFT = "/guest/draft";
    private static final String SUPPLIES = "/announcements/1024/supplies/";
    private static final String DATES = """
            "factConfirmationDates":{"householdConfirmedOn":"2026-11-13","housingConfirmedOn":"2026-11-13",
              "subscriptionConfirmedOn":"2026-11-13"}""";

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
    @MockitoSpyBean Clock clock;
    @LocalServerPort int port;

    /** 접수가 끝난 공고는 요약·추천에서 빠지므로, 비교가 비지 않게 표본 공고일로 고정합니다. */
    @BeforeEach
    void atNoticeDate() {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse("2026-11-12T15:00:00Z"), seoul)).when(clock).withZone(seoul);
    }

    /** 비교에 쓰는 가상 답변입니다. 회원 저장 API와 비회원 저장 API가 모두 받는 값만 씁니다. */
    enum Sample {
        EMPTY("{}"),
        /** 필수 조건을 모두 갖춘 단독 신청자입니다. */
        ELIGIBLE_ALONE("""
                {"birthDate":"1990-01-01","maritalStatus":"SINGLE","applyingWith":"ALONE","isHouseholder":true,
                 "ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":false,
                 "hasDisqualifiedWinCancellation":false,"householdSize":1,"childCount":0,
                 "householdMembersComplete":true,"household":[],"householdOwnedHomeCount":0,"ownedHomesComplete":true,
                 "ownedHomes":[],"residence":%s,"subscriptionAccount":%s,%s}
                """.formatted(residence("2020-01-01"), account(3_000_000), DATES)),
        /** 자녀 둘과 태아 하나가 있고, 배우자는 전입일과 예치금이 본인과 다릅니다. */
        COUPLE_WITH_CHILDREN("""
                {"birthDate":"1990-01-01","maritalStatus":"MARRIED","applyingWith":"SPOUSE","isHouseholder":true,
                 "ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":false,
                 "hasDisqualifiedWinCancellation":false,"householdSize":4,"childCount":2,"unbornChildCount":1,
                 "householdMembersComplete":true,"householdOwnedHomeCount":0,"ownedHomesComplete":true,"ownedHomes":[],
                 "household":[%s,%s],"residence":%s,"subscriptionAccount":%s,
                 "spouse":{"marriedOn":"2023-11-13","sameResidentRegisterAsApplicant":true,"birthDate":"1991-01-01",
                   "isHouseholder":false,"ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":false,
                   "hasDisqualifiedWinCancellation":false,"residence":%s,"subscriptionAccount":%s},%s}
                """.formatted(child("older", "2020-05-05"), child("younger", "2024-11-13"), residence("2020-01-01"),
                account(3_000_000), residence("2024-11-14"), account(2_999_999), DATES)),
        /** 첫 통합 화면이 저장한 답변입니다. 통장 보유 여부 없이 종류만 있고 null(모름)이 섞여 있습니다. */
        FIRST_INTEGRATION("""
                {"birthDate":"1990-01-01",
                 "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":null,
                   "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                 "subscriptionAccount":{"type":"HOUSING_SUBSCRIPTION_SAVINGS","qualifyingJoinedOn":"2020-01-01",
                   "recognizedAmountWon":3000000}}
                """);

        private final String json;

        Sample(String json) {
            this.json = json;
        }

        ObjectNode answers() {
            return (ObjectNode) JSON.readTree(json);
        }
    }

    @ParameterizedTest
    @EnumSource(Sample.class)
    void sameAnswersGiveTheSameResultsToMembersAndGuests(Sample sample) throws Exception {
        var guest = Caller.guest(createDraft(sample.answers()));
        var member = member(sample);

        var fromGuest = analyses(guest);

        assertThat(fromGuest).isEqualTo(analyses(member));
        assertThat(fromGuest).hasSize(7 * 2 + 7 + 2);
    }

    /** 비교 표본이 모두 "확인 필요"로만 끝나면 위 비교가 의미를 잃으므로 확정 결과와 명의별 차이를 따로 확인합니다. */
    @Test
    void guestReceivesConfirmedResultsForEachApplicant() throws Exception {
        var alone = Caller.guest(createDraft(Sample.ELIGIBLE_ALONE.answers()));
        var result = body(eligibility(alone, 2050, "SELF"));
        assertThat(result.path("status").asString()).isEqualTo("MET");
        assertThat(result.path("rankGroup").asString()).isEqualTo("FIRST");
        assertThat(result.path("receiptRouteScheduleIds").toString()).isEqualTo("[\"4103\"]");
        var groups = body(post(alone, "/eligibility/summary", null)).path("groups");
        assertThat(groups.valueStream().mapToInt(group -> group.path("total").asInt()).sum()).isPositive();
        assertThat(body(post(alone, "/recommendations", "{\"scope\":\"ALL\"}")).path("items").isEmpty()).isFalse();

        var couple = Caller.guest(createDraft(Sample.COUPLE_WITH_CHILDREN.answers()));
        var self = body(eligibility(couple, 2050, "SELF"));
        var spouse = body(eligibility(couple, 2050, "SPOUSE"));
        assertThat(self.path("applicant").asString()).isEqualTo("SELF");
        assertThat(spouse.path("applicant").asString()).isEqualTo("SPOUSE");
        assertThat(status(self, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
        assertThat(status(spouse, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
    }

    /** 태아 수는 다자녀 판정에 쓰이고, 거부하거나 철회하면 0명이 아니라 미입력입니다. */
    @Test
    void unbornCountIsUsedUntilTheGuestWithdrawsConsent() throws Exception {
        // 자녀 한 명만으로는 두 명 기준에 모자라 태아 수에 따라 결과가 갈립니다.
        var answers = Sample.COUPLE_WITH_CHILDREN.answers();
        ((ArrayNode) answers.path("household")).remove(1);
        answers.put("childCount", 1);
        var guest = Caller.guest(createDraft(answers));
        assertThat(status(body(eligibility(guest, 2052, "SELF")), "SP-MULTI")).isEqualTo("UNKNOWN");

        assertThat(send(guest, "PUT", DRAFT, answers.put("unbornChildCount", 0).toString()).statusCode()).isEqualTo(200);
        assertThat(status(body(eligibility(guest, 2052, "SELF")), "SP-MULTI")).isEqualTo("NOT_MET");

        answers.remove("unbornChildCount");
        assertThat(send(guest, "PUT", DRAFT, answers.toString()).statusCode()).isEqualTo(200);
        assertThat(status(body(eligibility(guest, 2052, "SELF")), "SP-MULTI")).isEqualTo("NOT_ANSWERED");
    }

    /** 이전 형식의 통장 종류·가입일은 계속 판정하고, 뜻이 다른 인정 금액을 예치금으로 추정하지 않습니다(#347). */
    @Test
    void firstIntegrationAccountIsNotTreatedAsUnanswered() throws Exception {
        var guest = Caller.guest(createDraft(Sample.FIRST_INTEGRATION.answers()));

        var result = body(eligibility(guest, 2050, "SELF"));

        assertThat(status(result, "SUBSCRIPTION_ACCOUNT_TYPE")).isEqualTo("MET");
        assertThat(status(result, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_ANSWERED");
        assertThat(status(result, "APPLICATION_RESIDENCE")).isEqualTo("NOT_ANSWERED");
    }

    /**
     * 비회원 기본 질문의 답만으로 확인일을 남깁니다(#394). 예치금은 비교하고, 묻지 않은 항목이 필요한 조건은
     * 확인일이 있어도 달라지지 않아야 합니다.
     */
    @ParameterizedTest
    @CsvSource({"3000000,MET", "2999999,NOT_MET"})
    void confirmationOnBasicAnswersOnlyDecidesTheDeposit(long depositWon, String expected) throws Exception {
        var answers = (ObjectNode) JSON.readTree("""
                {"birthDate":"1990-01-01",
                 "residence":{"current":{"sidoCode":"11"},"overseasStayExceeded":"NO",
                   "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                 "subscriptionAccount":{"type":"HOUSING_SUBSCRIPTION_SAVINGS","qualifyingJoinedOn":"2020-01-01",
                   "depositWon":%d}}
                """.formatted(depositWon));
        var guest = Caller.guest(createDraft(answers));
        var unconfirmed = body(eligibility(guest, 2050, "SELF"));
        assertThat(status(unconfirmed, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_ANSWERED");

        answers.putObject("factConfirmationDates").put("subscriptionConfirmedOn", "2026-11-13");
        assertThat(send(guest, "PUT", DRAFT, answers.toString()).statusCode()).isEqualTo(200);
        var confirmed = body(eligibility(guest, 2050, "SELF"));

        assertThat(status(confirmed, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo(expected);
        assertThat(confirmed.path("checks").valueStream()
                .filter(check -> !status(unconfirmed, check.path("conditionCode").asString())
                        .equals(check.path("status").asString()))
                .map(check -> check.path("conditionCode").asString()))
                .containsExactly("SUBSCRIPTION_ACCOUNT_AMOUNT");
        assertThat(confirmed.path("score")).isEqualTo(unconfirmed.path("score"));
        assertThat(confirmed.path("rankGroup")).isEqualTo(unconfirmed.path("rankGroup"));
        System.out.println("PROBE394 " + depositWon + " " + confirmed.path("status").asString() + " "
                + confirmed.path("rankGroup") + " " + confirmed.path("score") + " " + confirmed.path("checks").valueStream()
                .map(c -> c.path("conditionCode").asString() + "=" + c.path("status").asString()).toList());
    }

    /** 답변이 없거나 만료되면 다른 사람의 답변으로 넘어가지 않고 기존 오류를 유지합니다. */
    @Test
    void missingOrExpiredDraftNeverFallsBackToSomeoneElse() throws Exception {
        member(Sample.ELIGIBLE_ALONE);
        createDraft(Sample.ELIGIBLE_ALONE.answers());
        String expired = createDraft(Sample.ELIGIBLE_ALONE.answers());
        jdbc.update("""
                update guest_draft set created_at = now() - interval '169 hours', expires_at = now() - interval '1 hour'
                where id = (select max(id) from guest_draft)
                """);

        var none = new Caller(null, null);
        var stale = Caller.guest(expired);
        assertError(eligibility(none, 2050, "SPOUSE"), 404, "GUEST_DRAFT_NOT_FOUND");
        assertError(eligibility(stale, 2050, "SPOUSE"), 404, "GUEST_DRAFT_NOT_FOUND");
        for (String path : List.of("/eligibility/summary", SUPPLIES + "2050/score", "/recommendations")) {
            String body = path.equals("/recommendations") ? "{\"scope\":\"ALL\"}" : null;
            assertError(post(none, path, body), 401, "AUTHENTICATION_REQUIRED");
            assertError(post(stale, path, body), 404, "GUEST_DRAFT_NOT_FOUND");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"hasDisqualifiedWinCancellation\":false,\"disqualifiedWonOn\":\"2024-01-01\"}",
            "{\"hasDisqualifiedWinCancellation\":true,\"disqualifiedWonOn\":\"2999-01-01\"}",
            "{\"applyingWith\":\"ALONE\",\"spouse\":{\"hasDisqualifiedWinCancellation\":false}}"
    })
    void guestCancellationAnswersFollowTheMemberRules(String answers) throws Exception {
        assertError(send(new Caller(null, null), "POST", DRAFT, answers), 400, "INVALID_REQUEST");
    }

    /** 분석한 답변의 값이 로그에 남지 않습니다. */
    @Test
    void analysisDoesNotLogAnswers(CapturedOutput output) throws Exception {
        var answers = Sample.COUPLE_WITH_CHILDREN.answers();
        answers.put("birthDate", "1987-06-05");
        ((ObjectNode) answers.path("subscriptionAccount")).put("depositWon", 7_654_321);
        String cookie = createDraft(answers);

        analyses(Caller.guest(cookie));

        assertThat(output.getAll()).doesNotContain("1987-06-05", "7654321", "unbornChildCount",
                cookie.substring(cookie.indexOf('=') + 1));
    }

    private List<JsonNode> analyses(Caller caller) throws Exception {
        var results = new ArrayList<JsonNode>();
        for (int supply = 2050; supply <= 2056; supply++) {
            results.add(body(eligibility(caller, supply, "SELF")));
            results.add(body(eligibility(caller, supply, "SPOUSE")));
            results.add(body(post(caller, SUPPLIES + supply + "/score", null)));
        }
        results.add(body(post(caller, "/eligibility/summary", null)));
        results.add(body(post(caller, "/recommendations", "{\"scope\":\"ALL\"}")));
        return results;
    }

    private HttpResponse<String> eligibility(Caller caller, long supply, String applicant) throws Exception {
        return post(caller, SUPPLIES + supply + "/eligibility?applicant=" + applicant
                + (supply == 2050 ? "&housingModelId=3101" : ""), null);
    }

    private Caller member(Sample sample) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        var caller = new Caller(FirstIntegrationTest.sessionToken(jdbc, id, "USER"), null);
        var answers = sample.answers();
        if (sample == Sample.FIRST_INTEGRATION) {
            // 회원은 이전 형식을 직접 저장하지 않고 임시 답변 이관으로만 받습니다.
            var imported = send(new Caller(caller.token(), createDraft(answers)), "POST",
                    "/members/me/profile/import-draft", "{\"consent\":true,\"overwriteExisting\":false}");
            assertThat(imported.statusCode()).isEqualTo(200);
            return caller;
        }
        // 새 가족의 키는 회원이면 서버가 발급하므로 보내지 않습니다.
        answers.path("household").forEach(person -> ((ObjectNode) person).remove("memberKey"));
        var saved = send(caller, "PUT", "/members/me/profile",
                answers.put("clientSchemaVersion", 2).putNull("revision").toString());
        assertThat(saved.statusCode()).as("%s 회원 저장: %s", sample, saved.body()).isEqualTo(200);
        return caller;
    }

    private String createDraft(JsonNode answers) throws Exception {
        var response = send(new Caller(null, null), "POST", DRAFT, answers.toString());
        assertThat(response.statusCode()).as("비회원 저장: %s", response.body()).isEqualTo(201);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> post(Caller caller, String path, String body) throws Exception {
        return send(caller, "POST", path, body);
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
        if (path.endsWith("import-draft")) {
            request.header("Idempotency-Key", java.util.UUID.randomUUID().toString());
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode body(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("%s", response.uri()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        return JSON.readTree(response.body());
    }

    private static void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as("%s", response.uri()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
    }

    private static String status(JsonNode analysis, String code) {
        return analysis.path("checks").valueStream().filter(check -> code.equals(check.path("conditionCode").asString()))
                .findFirst().orElseThrow(() -> new AssertionError(code + " 조건이 없습니다.")).path("status").asString();
    }

    private static String residence(String since) {
        return """
                {"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                 "continuousSince":[{"level":"SIDO","regionCode":"11","since":"%s"}]}""".formatted(since);
    }

    private static String account(long deposit) {
        return """
                {"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS","qualifyingJoinedOn":"2020-01-01",
                 "openedOn":"2020-01-01","recognizedPaymentCount":60,"recognizedPaymentWon":6000000,
                 "depositWon":%d,"wasUsedForWinning":false}""".formatted(deposit);
    }

    private static String child(String key, String birthDate) {
        return """
                {"memberKey":"%s","relationship":"LINEAL_DESCENDANT","birthDate":"%s","ownsHome":false,
                 "ownsHomePreviously":false,"joinedHouseholdOn":"%s","sameResidentRegister":true,
                 "registeredWith":"BOTH","actuallyResidingTogether":true,"isUnmarried":true,"isAdopted":false}"""
                .formatted(key, birthDate, birthDate);
    }

    private record Caller(String token, String cookie) {
        static Caller guest(String cookie) {
            return new Caller(null, cookie);
        }
    }
}
