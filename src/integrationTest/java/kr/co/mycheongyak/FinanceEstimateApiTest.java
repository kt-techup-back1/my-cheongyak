package kr.co.mycheongyak;

import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 자금 계산 API(#188)의 주택형 소속·납부 회차 revision·입력 거부를 실제 PostgreSQL과 HTTP로 확인합니다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class FinanceEstimateApiTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String ORIGIN = "http://localhost:8080";
    private static final String EXAMPLE = """
            {"assumedLoanWon":200000000,"annualInterestPercent":6,"assumedContractWon":40000000}""";

    @Autowired JdbcTemplate jdbc;
    @Autowired RequestSchemaValidator schemas;
    @LocalServerPort int port;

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

    /** 분양가 4억 원인 주택형 11(공고 1)과 다른 공고의 주택형 12(공고 2)를 준비합니다. */
    @BeforeEach
    void seed() {
        jdbc.execute("TRUNCATE announcement CASCADE");
        for (int id : List.of(1, 2)) {
            jdbc.update("""
                    insert into announcement (id, source, house_manage_no, notice_no, title, region, housing_type,
                        source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                    values (?, 'FIXTURE', ?, ?, '자금 계산 표본', 'SEOUL', 'PRIVATE_APT', 'ACTIVE', 1, 'finance', now(), now())
                    """, id, "finance-" + id, "finance-" + id);
            jdbc.update("""
                    insert into housing_model (id, announcement_id, model_key, model_no, top_price_won, source_supply_counts)
                    values (?, ?, '84A', '84A', 400000000, '{}')
                    """, 10 + id, id);
        }
    }

    @Test
    void separatesOfficialAssumedAndUnknownValuesWithoutStoringAssumptions(CapturedOutput output) throws Exception {
        // 4천만 + 3억6천만 = 4억
        installment(1, 1, "CONTRACT", 40_000_000L, "CONFIRMED");
        installment(1, 2, "BALANCE", 360_000_000L, "CONFIRMED");
        var before = financeTables();

        var body = estimate("{\"assumedLoanWon\":199999977,\"annualInterestPercent\":6}");

        assertThat(body.path("contractSource").asString()).isEqualTo("OFFICIAL_NOTICE");
        assertThat(body.path("contractWon").longValue()).isEqualTo(40_000_000L);
        assertThat(body.path("loanWon").longValue()).isEqualTo(199_999_977L);
        // 4억 - 199,999,977
        assertThat(body.path("ownFundsWon").longValue()).isEqualTo(200_000_023L);
        // 199,999,977 x 0.06 / 12 = 999,999.885
        assertThat(body.path("monthlyInterestWon").longValue()).isEqualTo(1_000_000L);
        assertThat(body.path("paymentScheduleMatchesPrice").booleanValue()).isTrue();
        assertThat(body.path("paymentSchedule")).extracting(row -> row.path("dueConditionText").asString())
                .containsExactly("입주지정기간", "입주지정기간");
        assertThat(body.path("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(body.path("policyLimitWon").isNull()).isTrue();
        assertThat(financeTables()).isEqualTo(before);
        assertThat(output.getAll()).doesNotContain("199999977");
    }

    /** 공고가 정정돼 revision이 오르면 옛 납부 금액은 응답 어디에도 없고 미확인으로 안내합니다. */
    @Test
    void hidesPreviousRevisionInstallments() throws Exception {
        installment(1, 1, "CONTRACT", 41_234_567L, "CONFIRMED");
        installment(1, 2, "BALANCE", 358_765_433L, "CONFIRMED");
        jdbc.update("update announcement set revision = 2 where id = 1");

        var body = estimate("{}");

        assertThat(body.toString()).doesNotContain("41234567", "358765433");
        assertThat(body.path("contractWon").isNull()).isTrue();
        assertThat(body.path("contractSource").asString()).isEqualTo("UNKNOWN");
        assertThat(body.path("paymentScheduleMatchesPrice").isNull()).isTrue();
        assertThat(body.path("paymentSchedule")).singleElement()
                .satisfies(row -> assertThat(row.path("amountStatus").asString()).isEqualTo("UNKNOWN"));
        assertThat(body.path("notes").toString()).contains("정정").contains("다시 확인");
    }

    /** 정정공고로 대체된 공고도 404로 막지 않고, 정정 전 공고 기준 금액이라고 안내합니다. */
    @Test
    void explainsAmountsOfSupersededAnnouncement() throws Exception {
        assertThat(estimate(EXAMPLE).path("notes").toString()).doesNotContain("정정 전 공고 기준");
        jdbc.update("update announcement set superseded_by_announcement_id = 2 where id = 1");

        var body = estimate(EXAMPLE);

        assertThat(body.path("priceWon").longValue()).isEqualTo(400_000_000L);
        assertThat(body.path("notes").toString()).contains("공고에서 가져온 금액은 정정 전 공고 기준입니다.");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void supersededScheduleWithOnlyDueDateDoesNotExplainAmountBasis(boolean assumesContract) throws Exception {
        jdbc.update("update announcement set superseded_by_announcement_id = 2 where id = 1");
        jdbc.update("update housing_model set top_price_won = null where id = 11");
        installment(1, 1, "CONTRACT", null, "UNKNOWN");

        var body = estimate(assumesContract ? "{\"assumedContractWon\":40000000}" : "{}");

        assertThat(body.path("priceWon").isNull()).isTrue();
        assertThat(body.path("paymentSchedule")).singleElement().satisfies(row -> {
            assertThat(row.path("amountWon").isNull()).isTrue();
            assertThat(row.path("dueConditionText").asString()).isEqualTo("입주지정기간");
        });
        assertThat(body.path("contractSource").asString()).isEqualTo(assumesContract ? "USER_ASSUMPTION" : "UNKNOWN");
        assertThat(body.path("notes").toString()).contains("최신 공고를 확인").doesNotContain("정정 전 공고 기준");
    }

    @Test
    void supersededInstallmentAmountKeepsAmountBasisWithoutSalePrice() throws Exception {
        jdbc.update("update announcement set superseded_by_announcement_id = 2 where id = 1");
        jdbc.update("update housing_model set top_price_won = null where id = 11");
        installment(1, 1, "CONTRACT", 40_000_000L, "CONFIRMED");

        var body = estimate("{}");

        assertThat(body.path("priceWon").isNull()).isTrue();
        assertThat(body.path("paymentSchedule")).singleElement()
                .satisfies(row -> assertThat(row.path("amountWon").longValue()).isEqualTo(40_000_000L));
        assertThat(body.path("notes").toString()).contains("공고에서 가져온 금액은 정정 전 공고 기준입니다.");
    }

    @Test
    void keepsPartiallyConfirmedScheduleUncompared() throws Exception {
        installment(1, 1, "CONTRACT", 40_000_000L, "CONFIRMED");
        installment(1, 2, "BALANCE", null, "UNKNOWN");

        var body = estimate(EXAMPLE);

        assertThat(body.path("paymentScheduleMatchesPrice").isNull()).isTrue();
        assertThat(body.path("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(body.path("paymentSchedule")).extracting(row -> row.path("amountStatus").asString())
                .containsExactly("CONFIRMED", "UNKNOWN");
    }

    @Test
    void returnsRentalWithoutSalePriceOrLoan() throws Exception {
        jdbc.update("update announcement set housing_type = 'HAPPY_RENTAL' where id = 1");

        var body = estimate(EXAMPLE);

        assertThat(body.path("status").asString()).isEqualTo("RENTAL_PRICE_ONLY");
        for (String field : List.of("priceWon", "depositWon", "monthlyRentWon", "loanWon", "ownFundsWon")) {
            assertThat(body.path(field).isNull()).as(field).isTrue();
        }
    }

    @Test
    void rejectsModelOfAnotherAnnouncement() throws Exception {
        for (String path : List.of("1/housing-models/12", "2/housing-models/11", "9/housing-models/11")) {
            var response = post(path, EXAMPLE);
            assertThat(response.statusCode()).as(path).isEqualTo(404);
            assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"assumedLoanWon\":-1}", "{\"assumedContractWon\":-1}", "{\"loanRatioPercent\":-0.01}",
            "{\"loanRatioPercent\":100.01}", "{\"annualInterestPercent\":100.01}", "{\"assumedLoanWon\":400000001}",
            "{\"assumedContractWon\":400000001}", "{\"assumedLoanWon\":9223372036854775808}", "{\"unknown\":1}"})
    void rejectsInvalidAssumptions(String input) throws Exception {
        var response = post("1/housing-models/11", input);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_REQUEST");
    }

    private JsonNode estimate(String input) throws Exception {
        var response = post("1/housing-models/11", input);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        return schemas.validateResponse("FinanceResult", JSON.readTree(response.body()));
    }

    private HttpResponse<String> post(String path, String input) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/api/v1/announcements/" + path + "/finance"))
                    .header("Origin", ORIGIN).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(input)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private void installment(int revision, int order, String stage, Long amount, String status) {
        jdbc.update("""
                insert into housing_model_payment_schedule (announcement_id, housing_model_id, announcement_revision,
                    installment_order, stage, amount_won, amount_status, due_condition_text, due_date_status, data_origin)
                values (1, 11, ?, ?, ?, ?, ?, '입주지정기간', 'CONFIRMED', 'MANUAL_CURATED')
                """, revision, order, stage, amount, status);
    }

    private List<String> financeTables() {
        return jdbc.queryForList("""
                select s::text from housing_model_payment_schedule s
                union all select p::text from finance_policy p
                union all select m::text from housing_model m order by 1
                """, String.class);
    }
}
