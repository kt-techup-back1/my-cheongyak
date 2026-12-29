package kr.co.mycheongyak;

import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

/**
 * POST /recommendations를 문래 공고와 실제 자격 판정으로 확인합니다(#195).
 * 실패하면 신청할 수 있는 공고가 추천에서 사라지거나, 확인되지 않은 결과가 충족으로 보일 수 있습니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "my-cheongyak.rate-limit.policies.recommendation.period=1h")
@ActiveProfiles("test")
@Testcontainers
class RecommendationApiTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();
    private static final String ORIGIN = "http://localhost:8080";
    private static final String NOTICE_DAY = "2026-11-12T15:00:00Z";
    private static final String DAY_BEFORE_NOTICE = "2026-11-12T14:59:59Z";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        FirstIntegrationTest.configure(registry, POSTGRES, true);
    }

    @MockitoSpyBean Clock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired RequestSchemaValidator schemas;
    @LocalServerPort int port;

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        new JdbcTemplate(dataSource).execute("create table quantity_backup as select * from housing_model_supply");
    }

    @BeforeEach
    void startOnNoticeDay() {
        atSeoulTime(NOTICE_DAY);
    }

    @AfterEach
    void restoreQuantities() {
        jdbc.update("""
                update housing_model_supply s set household_count = b.household_count, status = b.status
                from quantity_backup b where b.housing_model_id = s.housing_model_id and b.supply_id = s.supply_id""");
    }

    @Test
    void confirmedEligibilityKeepsAssumedGroupsVisible() throws Exception {
        // Given: 필수 조건을 갖췄지만 주택 정보의 확인일이 공고일과 다르다.
        var item = onlyItem(search(member("2026-11-13", "2026-11-12"), "CANDIDATE"));

        // Then: 충족 상태는 유지하되, 현재 상태로 가정한 근거와 확인하지 못한 순위를 구분할 수 있다.
        assertThat(item.path("analysisState").asString()).isEqualTo("ELIGIBLE");
        assertThat(item.path("evaluationBasis").asString()).isEqualTo("CONFIRMED");
        var general = item.path("candidateBases").valueStream()
                .filter(basis -> "2050".equals(basis.path("supplyId").asString())).toList();
        assertThat(general).hasSize(3).allSatisfy(basis -> {
            assertThat(basis.path("basisStatus").asString()).isEqualTo("ELIGIBLE");
            assertThat(texts(basis.path("assumedCurrentStateGroups"))).contains("HOUSING");
            assertThat(basis.path("rankGroup").isNull()).isTrue();
            assertThat(basis.path("receiptScheduleIds").isEmpty()).isTrue();
        });
        // 기관추천은 자동 판정하지 않으므로 충족으로 묶이지 않는다.
        assertThat(item.path("candidateBases").valueStream()
                .filter(basis -> "2051".equals(basis.path("supplyId").asString())))
                .isNotEmpty().allSatisfy(basis ->
                        assertThat(basis.path("basisStatus").asString()).isEqualTo("NEEDS_REVIEW"));
    }

    @Test
    void futureNoticeIsNeverShownAsEligible() throws Exception {
        // Given: 같은 회원이 공고일 하루 전에 검색한다.
        String token = member("2026-11-13", "2026-11-13");
        atSeoulTime(DAY_BEFORE_NOTICE);

        var item = onlyItem(search(token, "CANDIDATE"));

        assertThat(item.path("eligibilityStatus").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(item.path("analysisState").asString()).isNotIn("ELIGIBLE", "INELIGIBLE");
        assertThat(item.path("evaluationBasis").asString()).isEqualTo("PROJECTED_FUTURE");
        assertThat(texts(item.path("deferralCauses"))).contains("FUTURE_REFERENCE_DATE");
        assertThat(item.path("candidateBases").valueStream()).isNotEmpty().allSatisfy(basis ->
                assertThat(basis.path("basisStatus").asString()).isEqualTo("PROJECTED_FUTURE"));
    }

    @Test
    void oneDeferredSupplyPreventsExclusion() throws Exception {
        // Given: 청약통장이 없어 일반공급은 확정 미충족이고, 기관추천은 자동 판정하지 않는다.
        String token = member("2026-11-13", "2026-11-13");
        jdbc.update("update member_profile set account_has_account = false, account_type = 'NONE', "
                + "account_qualifying_joined_on = null, account_opened_on = null, account_deposit_won = null, "
                + "account_was_used_for_winning = null where member_id = (select max(member_id) from member_profile)");
        keepSupplies(2050, 2051);

        // Then: 보류 사유와 함께 후보에 남는다.
        var item = onlyItem(search(token, "CANDIDATE"));
        assertThat(item.path("analysisState").asString()).isEqualTo("UNSUPPORTED");
        assertThat(texts(item.path("deferralCauses"))).containsExactly("UNSUPPORTED_SUPPLY");
        assertThat(search(token, "EXCLUDED").path("totalElements").asInt()).isZero();

        // When: 확정 미충족인 일반공급만 남는다. Then: 미충족 목록으로 옮긴다.
        keepSupplies(2050);
        assertThat(search(token, "CANDIDATE").path("totalElements").asInt()).isZero();
        assertThat(onlyItem(search(token, "EXCLUDED")).path("eligibilityStatus").asString()).isEqualTo("NOT_MET");
    }

    @Test
    void unconfirmedQuantityExplainsWhyTheNoticeIsDeferred() throws Exception {
        String token = member("2026-11-13", "2026-11-13");
        keepSupplies(2050);
        jdbc.update("update housing_model_supply set household_count = null, status = 'UNVERIFIED_MAPPING' where supply_id = 2050");

        var item = onlyItem(search(token, "CANDIDATE"));

        assertThat(item.path("analysisState").asString()).isEqualTo("NOTICE_RULE_CHECK_NEEDED");
        assertThat(texts(item.path("deferralCauses"))).containsExactly("NOTICE_DATA_MISSING");
        assertThat(item.path("confirmationItems").valueStream()).singleElement().satisfies(guide -> {
            assertThat(guide.path("conditionCode").asString()).isEqualTo("SUPPLY_QUANTITY_UNCONFIRMED");
            assertThat(guide.path("action").asString()).isEqualTo("OFFICIAL_NOTICE");
        });
    }

    @Test
    void noticeWithoutAnyAnalysisResultStaysCandidate() throws Exception {
        // Given: 모든 공급의 수량이 0으로 확인돼 판정 결과가 빈 목록이다.
        String token = member("2026-11-13", "2026-11-13");
        keepSupplies();

        var item = onlyItem(search(token, "CANDIDATE"));

        assertThat(item.path("analysisState").asString()).isEqualTo("NOTICE_RULE_CHECK_NEEDED");
        assertThat(item.path("candidateBases").isEmpty()).isTrue();
        assertThat(search(token, "EXCLUDED").path("totalElements").asInt()).isZero();
    }

    @Test
    void guestDraftIsEnoughButAnonymousIsRejected() throws Exception {
        var draft = send(request("/guest/draft", ORIGIN), "{}");
        assertThat(draft.statusCode()).isEqualTo(201);
        String cookie = draft.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

        // Then: 답하지 않은 비회원의 공고를 미충족으로 빼지 않는다.
        var response = send(request("/recommendations", ORIGIN).header("Cookie", cookie), "{\"scope\":\"CANDIDATE\"}");
        assertThat(onlyItem(page(response)).path("analysisState").asString()).isEqualTo("USER_INPUT_NEEDED");

        assertThat(send(request("/recommendations", ORIGIN), "{\"scope\":\"ALL\"}").statusCode()).isEqualTo(401);
        assertThat(send(request("/recommendations", "https://evil.example").header("Cookie", cookie),
                "{\"scope\":\"ALL\"}").statusCode()).isEqualTo(403);
    }

    @Test
    void districtCodeIsNotImplementedUntilCodesAreAvailable() throws Exception {
        var response = send(authorized(member("2026-11-13", "2026-11-13")),
                "{\"scope\":\"ALL\",\"districtCode\":\"11560\"}");

        assertThat(response.statusCode()).isEqualTo(501);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("NOT_IMPLEMENTED");
    }

    @Test
    void recommendationHasItsOwnLimitPerMember() throws Exception {
        String token = member("2026-11-13", "2026-11-13");
        for (int count = 0; count < 20; count++) {
            search(token, "ALL");
        }

        var limited = send(authorized(token), "{\"scope\":\"ALL\"}");

        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After").orElseThrow()).matches("[1-9][0-9]*");
        // 다른 회원과 다른 분석 API의 한도는 쓰지 않는다.
        search(member("2026-11-13", "2026-11-13"), "ALL");
        var summary = request("/eligibility/summary", ORIGIN).header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        assertThat(HTTP.send(summary, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
    }

    private void atSeoulTime(String instant) {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse(instant), seoul)).when(clock).withZone(seoul);
    }

    /** 나머지 공급은 모집 세대수 0으로 확인된 상태로 만들어 신청 경로에서 뺍니다. */
    private void keepSupplies(Integer... supplyIds) {
        jdbc.update("update housing_model_supply set household_count = 0, status = 'CONFIRMED' where supply_id <> all (?)",
                (Object) supplyIds);
    }

    /** 문래 일반공급의 필수 조건을 갖춘 단독 신청 회원입니다. */
    private String member(String confirmedOn, String housingConfirmedOn) throws Exception {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, current_sido_code, continuous_sido_code, continuous_sido_since,
                    overseas_stay_exceeded, account_has_account, account_type, account_qualifying_joined_on,
                    account_opened_on, account_deposit_won, account_was_used_for_winning, has_winning_history,
                    has_disqualified_win_cancellation, household_size, child_count, unborn_child_count)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        ?::date, ?::date, ?::date, '11', '11', '2020-01-01', 'NO', true,
                        'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000, false, false, false, 1, 0, 0)
                """, id, confirmedOn, housingConfirmedOn, confirmedOn);
        return FirstIntegrationTest.sessionToken(jdbc, id, "USER");
    }

    private JsonNode search(String token, String scope) throws Exception {
        return page(send(authorized(token), "{\"scope\":\"" + scope + "\"}"));
    }

    private JsonNode page(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        var page = JSON.readTree(response.body());
        for (var item : page.path("items")) {
            schemas.validateQueryValue(matchItemSchema(), item);
        }
        return page;
    }

    /** MatchItem은 allOf라 요청 검증기가 읽을 수 있게 두 스키마를 합칩니다. */
    private static JsonNode matchItemSchema() throws Exception {
        try (var input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            var all = new YAMLMapper().readTree(input).at("/components/schemas");
            var merged = (ObjectNode) all.path("AnnouncementSummary").deepCopy();
            var own = all.at("/MatchItem/allOf/1");
            own.path("required").forEach(name -> merged.withArray("required").add(name));
            ((ObjectNode) merged.path("properties")).setAll((ObjectNode) own.path("properties"));
            return merged.put("additionalProperties", false);
        }
    }

    private static JsonNode onlyItem(JsonNode page) {
        assertThat(page.path("totalElements").asInt()).isEqualTo(1);
        return page.path("items").get(0);
    }

    private static List<String> texts(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }

    private HttpRequest.Builder authorized(String token) {
        return request("/recommendations", ORIGIN).header("Authorization", "Bearer " + token);
    }

    private HttpRequest.Builder request(String path, String origin) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", origin).header("Content-Type", "application/json");
    }

    private static HttpResponse<String> send(HttpRequest.Builder request, String body) throws Exception {
        return HTTP.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
