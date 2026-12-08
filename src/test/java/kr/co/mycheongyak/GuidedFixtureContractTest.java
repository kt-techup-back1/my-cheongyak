package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GuidedFixtureContractTest {
    private static JsonNode contract;
    private static JsonNode detail;

    @BeforeAll
    static void loadContract() throws IOException {
        try (var input = new ClassPathResource("contracts/openapi-first-integration.yaml").getInputStream()) {
            contract = new YAMLMapper().readTree(input);
            detail = contract.at("/paths/~1announcements~1{announcementId}/get/responses/200/content/application~1json/example");
        }
    }

    @Test
    void s03BoundaryInputsAndExpectedResultsMatchThePublicContract() throws IOException {
        var fixture = fixture("s03.json");
        assertThat(fixture.path("syntheticAnswers").asBoolean()).isTrue();
        assertThat(fixture.path("announcementId")).isEqualTo(detail.path("id"));
        assertThat(fixture.path("referenceDate")).isEqualTo(detail.path("noticeDate"));
        assertThat(fixture.path("supplyId")).isEqualTo(detail.at("/supplies/0/id"));
        assertThat(fixture.path("housingModelId")).isEqualTo(detail.at("/complexes/0/housingModels/0/id"));
        assertThat(fixture.path("exclusiveAreaM2").decimalValue())
                .isEqualByComparingTo(detail.at("/complexes/0/housingModels/0/exclusiveAreaM2").decimalValue());

        var outputs = contract.at("/components/schemas/FirstEligibilityResult/properties");
        var checkStatus = strings(contract.at("/components/schemas/FirstConditionCheck/properties/status/enum"));
        assertThat(strings(outputs.at("/status/enum"))).contains(fixture.path("expectedStatus").asString());
        assertThat(strings(outputs.at("/rankGroup/enum"))).contains(fixture.path("expectedRank").asString());
        assertThat(fixture.path("expectedScheduleIds").size())
                .isEqualTo(outputs.at("/receiptRouteScheduleIds/maxItems").asInt());

        var scenarios = new HashMap<String, JsonNode>();
        fixture.path("scenarios").forEach(row -> {
            assertThat(scenarios.put(row.path("case").asString(), row)).isNull();
            var answers = row.path("answers");
            assertThat(answers.isObject()).isTrue();
            assertThat(LocalDate.parse(answers.path("birthDate").asString()))
                    .isBefore(LocalDate.parse(fixture.path("referenceDate").asString()));
            assertThat(checkStatus).contains(row.path("expectedDeposit").asString());
            if (row.has("expectedRegionalResidencePriority")) {
                assertThat(checkStatus).contains(row.path("expectedRegionalResidencePriority").asString());
            }
            assertThat(strings(outputs.at("/priorityGroup/enum"))).contains(row.path("priorityGroup").asString());
        });
        assertThat(scenarios.keySet()).isEqualTo(Set.of("seoulAtBoundary", "seoulNextDay", "depositOneWonShort",
                "overseasStayExceeded", "overseasStayUnknown", "overseasStayNotAnswered", "incheonCurrentOnly"));
        var at = scenarios.get("seoulAtBoundary");
        var after = scenarios.get("seoulNextDay");
        var shortDeposit = scenarios.get("depositOneWonShort");
        String since = "/answers/residence/continuousSince/0/since";
        String amount = "/answers/subscriptionAccount/recognizedAmountWon";
        assertThat(LocalDate.parse(at.at(since).asString())).isEqualTo(LocalDate.of(2024, 11, 13));
        assertThat(LocalDate.parse(after.at(since).asString())).isEqualTo(LocalDate.of(2024, 11, 14));
        assertThat(at.path("expectedRegionalResidencePriority").asString()).isEqualTo("MET");
        assertThat(after.path("expectedRegionalResidencePriority").asString()).isEqualTo("NOT_MET");
        assertThat(after.path("priorityGroup").asString()).isEqualTo("METROPOLITAN_OTHER");
        assertThat(at.at(amount).asInt()).isEqualTo(3_000_000);
        assertThat(shortDeposit.at(amount).asInt()).isEqualTo(2_999_999);
        assertThat(at.path("expectedDeposit").asString()).isEqualTo("MET");
        assertThat(shortDeposit.path("expectedDeposit").asString()).isEqualTo("NOT_MET");
        for (var scenario : List.of(at, after, shortDeposit)) {
            assertThat(scenario.at("/answers/residence/overseasStayExceeded").asString()).isEqualTo("NO");
            assertThat(scenario.at("/answers/subscriptionAccount/type").asString()).isEqualTo("HOUSING_SUBSCRIPTION_SAVINGS");
            assertThat(scenario.at("/answers/subscriptionAccount/qualifyingJoinedOn").asString()).isEqualTo("2020-01-01");
        }
        String overseas = "/answers/residence/overseasStayExceeded";
        assertThat(scenarios.get("overseasStayExceeded").at(overseas).asString()).isEqualTo("YES");
        assertThat(scenarios.get("overseasStayUnknown").at(overseas).isNull()).isTrue();
        assertThat(scenarios.get("overseasStayNotAnswered").at(overseas).isMissingNode()).isTrue();
        var incheon = scenarios.get("incheonCurrentOnly");
        assertThat(incheon.at("/answers/residence/current/sidoCode").asString()).isEqualTo("28");
        assertThat(incheon.at("/answers/residence/continuousSince").isMissingNode()).isTrue();
        for (String name : Set.of("overseasStayExceeded", "overseasStayUnknown", "overseasStayNotAnswered",
                "incheonCurrentOnly")) {
            assertThat(scenarios.get(name).path("priorityGroup").asString()).isEqualTo("UNKNOWN");
        }
        // TODO [자격 2] 이 입력을 실제 평가기에 연결해 각 기대 조건을 비교한다.
    }

    @Test
    void s06ExpectedTransitionsRetainPublicIdsAndCancellationEvidence() throws IOException {
        var fixture = fixture("s06.json");
        assertThat(fixture.path("announcementId")).isEqualTo(detail.path("id"));
        assertThat(fixture.path("scheduleId")).isEqualTo(detail.at("/schedules/2/id"));
        var states = strings(contract.at("/components/schemas/SourceStatus/enum"));
        var rows = fixture.path("steps");
        rows.forEach(row -> assertThat(states).contains(row.path("expectedState").asString()));
        JsonNode initial = rows.get(0);
        assertThat(initial.path("startsOn")).isEqualTo(detail.at("/schedules/2/startsOn"));
        for (int i = 1; i <= 4; i++) {
            assertThat(rows.get(i).path("revision")).isEqualTo(initial.path("revision"));
            assertThat(rows.get(i).path("expectedState")).isEqualTo(initial.path("expectedState"));
        }
        assertThat(rows.get(5).path("expectedState").asString()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(rows.get(6).path("expectedState").asString()).isEqualTo("ACTIVE");
        assertThat(rows.get(7).path("revision").asInt()).isGreaterThan(rows.get(6).path("revision").asInt());
        assertThat(rows.get(7).path("startsOn")).isNotEqualTo(initial.path("startsOn"));
        JsonNode partial = rows.get(8);
        JsonNode official = rows.get(9);
        assertThat(partial.path("expectedState").asString()).isEqualTo("ACTIVE");
        assertThat(partial.at("/cancellationEvidence/entireNotice").isBoolean()).isTrue();
        assertThat(partial.at("/cancellationEvidence/entireNotice").asBoolean()).isFalse();
        assertThat(partial.path("cancellationNoticeUrl").isMissingNode()).isTrue();
        assertThat(official.at("/cancellationEvidence/entireNotice").asBoolean()).isTrue();
        for (JsonNode event : List.of(partial, official)) {
            assertThat(event.at("/cancellationEvidence/key/houseManageNo")).isEqualTo(fixture.path("houseManageNo"));
            assertThat(event.at("/cancellationEvidence/key/noticeNo")).isEqualTo(fixture.path("noticeNo"));
            var published = LocalDate.parse(event.at("/cancellationEvidence/publishedOn").asString());
            assertThat(published).isAfterOrEqualTo(LocalDate.parse(detail.path("noticeDate").asString()));
            assertThat(Instant.parse(event.at("/cancellationEvidence/verifiedAt").asString()))
                    .isAfterOrEqualTo(published.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant());
        }
        assertThat(official.path("cancellationNoticeUrl")).isEqualTo(official.at("/cancellationEvidence/officialUrl"));
        for (int i = 9; i <= 10; i++) {
            JsonNode canceled = rows.get(i);
            assertThat(canceled.path("expectedState").asString()).isEqualTo("CANCELED_CONFIRMED");
            assertThat(canceled.path("revision").asInt()).isEqualTo(5);
            assertThat(canceled.path("listed").asBoolean()).isFalse();
            assertThat(canceled.path("cancellationNoticeUrl").asString()).startsWith("https://");
            assertThat(strings(contract.at("/components/schemas/FirstEligibilityResult/properties/reason/enum")))
                    .contains(canceled.path("eligibilityReason").asString());
        }
        // TODO [수집 3] 변형된 원천 페이지를 실제 서비스에 넣고 각 스냅샷을 DB에서 비교한다.
    }

    private static JsonNode fixture(String file) throws IOException {
        try (var input = new ClassPathResource("fixtures/" + file).getInputStream()) {
            return new JsonMapper().readTree(input);
        }
    }

    private static List<String> strings(JsonNode array) {
        var values = new ArrayList<String>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }
}
