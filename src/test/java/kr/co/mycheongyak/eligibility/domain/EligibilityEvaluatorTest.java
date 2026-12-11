package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 문래 S03 픽스처로 자격 평가 경계와 보류 사유를 검증합니다. */
class EligibilityEvaluatorTest {
    private static final String REGIONAL_PRIORITY = "REGIONAL_RESIDENCE_PRIORITY";
    private static final String ACCOUNT_AMOUNT = "SUBSCRIPTION_ACCOUNT_AMOUNT";
    private static final String OFFICIAL_URL = "https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/"
            + "%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1";

    private final GuestAnswersValidator validator = new GuestAnswersValidator();
    private final RuleSetCatalog catalog = new RuleSetCatalog();
    private final EligibilityEvaluator evaluator = new EligibilityEvaluator();
    private JsonNode fixture;
    private EligibilitySource.Model model;
    private EligibilitySource munrae;

    @BeforeEach
    void loadMunraeFixture() throws IOException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            fixture = new JsonMapper().readTree(input);
        }
        model = new EligibilitySource.Model(Long.parseLong(fixture.path("housingModelId").asString()),
                fixture.path("exclusiveAreaM2").decimalValue(), 51, "CONFIRMED");
        munrae = source("PRIVATE", model, OFFICIAL_URL);
    }

    @Test
    void appliesSeoulResidenceBoundary() {
        for (String name : List.of("seoulAtBoundary", "seoulNextDay")) {
            JsonNode scenario = scenario(name);
            var result = evaluate(scenario);
            assertThat(check(result, REGIONAL_PRIORITY).status()).as("%s 지역 우선", name)
                    .isEqualTo(scenario.path("expectedRegionalResidencePriority").asString());
            assertThat(result.priorityGroup()).as("%s 지역 그룹", name)
                    .isEqualTo(scenario.path("priorityGroup").asString());
            assertThat(check(result, "APPLICATION_RESIDENCE").status()).as("%s 신청 대상 지역", name)
                    .isEqualTo("MET");
        }
    }

    @Test
    void appliesDepositBoundary() {
        JsonNode boundary = scenario("seoulAtBoundary");
        JsonNode shortByOneWon = scenario("depositOneWonShort");
        var atBoundary = evaluate(boundary);
        var belowBoundary = evaluate(shortByOneWon);

        assertDeposit(atBoundary, boundary);
        assertDeposit(belowBoundary, shortByOneWon);
        assertThat(check(belowBoundary, REGIONAL_PRIORITY)).isEqualTo(check(atBoundary, REGIONAL_PRIORITY));
    }

    @Test
    void appliesAccountPeriodBoundary() {
        assertConditionBoundary("accountPeriodAtBoundary");
        assertConditionBoundary("accountPeriodOneDayShort");
    }

    @Test
    void appliesAdultAgeBoundaryAndHoldsUnverifiedMinorException() {
        assertConditionBoundary("adultAtBoundary");
        assertConditionBoundary("adultOneDayShort");
    }

    @Test
    void holdsDepositAboveVerifiedAreaLimit() {
        assertConditionBoundary("depositAreaAtLimit");
        assertConditionBoundary("depositAreaAboveLimit");
    }

    @Test
    void classifiesVerifiedGyeonggiResidenceAsMetropolitanOther() {
        JsonNode gyeonggi = scenario("conditionBoundaryScenarios", "gyeonggiAtNotice");
        assertThat(gyeonggi.path("priorityGroup").asString()).as("gyeonggiAtNotice 지역 그룹 기대값")
                .isEqualTo("METROPOLITAN_OTHER");
        assertConditionBoundary(gyeonggi);
    }

    @Test
    void holdsAccountTypeOutsideVerifiedRule() {
        assertConditionBoundary("verifiedAccountType");
        assertConditionBoundary("unverifiedAccountType");
    }

    @Test
    void separatesUnknownFromNotAnswered() {
        for (String name : List.of("overseasStayExceeded", "overseasStayUnknown", "overseasStayNotAnswered",
                "incheonCurrentOnly")) {
            JsonNode scenario = scenario(name);
            var result = evaluate(scenario);
            assertDeposit(result, scenario);
            assertThat(result.priorityGroup()).as("%s 지역 그룹", name)
                    .isEqualTo(scenario.path("priorityGroup").asString());
            assertThat(check(result, REGIONAL_PRIORITY).status()).as("%s 지역 우선", name)
                    .isEqualTo(scenario.path("expectedRegionalResidencePriority").asString());
            if ("incheonCurrentOnly".equals(name)) {
                assertThat(check(result, "APPLICATION_RESIDENCE").status()).isEqualTo("UNKNOWN");
            }

            for (ConditionCheck condition : result.checks()) {
                var cause = assertThat(condition.unknownCause()).as("%s / %s", name, condition.conditionCode());
                if ("UNKNOWN".equals(condition.status())) {
                    cause.isIn("USER_UNSURE", "SOURCE_MISSING", "RULE_NOT_VERIFIED", "OUT_OF_INPUT_SCOPE");
                } else {
                    cause.isNull();
                }
            }
        }
    }

    @Test
    void holdsUnsupportedOrUnverifiedConditions() {
        var answers = validator.validate(scenario("seoulAtBoundary").path("answers"));
        var selectedRules = catalog.select(munrae);
        var noRules = new RuleSetCatalog.Selection(null, null);

        for (String classification : List.of("NATIONAL", "UNKNOWN")) {
            var unsupported = source(classification, model, OFFICIAL_URL);
            assertHeld(evaluator.evaluate(unsupported, answers, selectedRules), "UNSUPPORTED_SUPPLY");
        }
        assertHeld(evaluator.evaluate(munrae, answers, noRules), "RULE_NOT_VERIFIED");
        assertHeld(evaluator.evaluate(source("NATIONAL", model, null), answers, noRules), "UNSUPPORTED_SUPPLY");
        assertHeld(evaluator.evaluate(source("PRIVATE", model, null), answers, noRules), "MISSING_NOTICE_EVIDENCE");

        var withoutModel = source("PRIVATE", null, OFFICIAL_URL);
        assertHeld(evaluator.evaluate(withoutModel, answers, noRules), "RULE_NOT_VERIFIED");
    }

    @Test
    void leavesAllAccountConditionsUnansweredWithoutSelectedModel() {
        var source = source("PRIVATE", null, OFFICIAL_URL);
        var answers = validator.validate(scenario("seoulAtBoundary").path("answers"));

        var result = evaluator.evaluate(source, answers, catalog.select(source));

        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_TYPE").status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(result, ACCOUNT_AMOUNT).status()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void givesMissingModelAreaPrecedenceOverUnansweredAccount() {
        var modelWithoutArea = new EligibilitySource.Model(model.id(), null, model.householdCount(),
                model.quantityStatus());
        var source = source("PRIVATE", modelWithoutArea, OFFICIAL_URL);
        var answers = validator.validate(scenario("overseasStayNotAnswered").path("answers"));

        var result = evaluator.evaluate(source, answers, catalog.select(source));

        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(check(result, ACCOUNT_AMOUNT).status()).isEqualTo("UNKNOWN");
        assertThat(check(result, ACCOUNT_AMOUNT).unknownCause()).isEqualTo("SOURCE_MISSING");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_TYPE").status()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void givesMissingModelAreaPrecedenceOverMissingRules() {
        var modelWithoutArea = new EligibilitySource.Model(model.id(), null, model.householdCount(),
                model.quantityStatus());
        var source = source("PRIVATE", modelWithoutArea, OFFICIAL_URL, "fixture:2026000560:revised", 2);
        var answers = validator.validate(scenario("seoulAtBoundary").path("answers"));
        var noRules = new RuleSetCatalog.Selection(null, null);

        assertHeld(evaluator.evaluate(source, answers, noRules), "MISSING_NOTICE_EVIDENCE");
        var withLawOnly = evaluator.evaluate(source, answers, catalog.select(source));
        assertThat(withLawOnly.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(check(withLawOnly, "MINIMUM_ADULT_AGE").status()).isEqualTo("MET");
    }

    @Test
    void keepsVerifiedLawWhenNoticeFingerprintChanges() {
        var revised = source("PRIVATE", model, OFFICIAL_URL, "fixture:2026000560:revised", 2);
        var answers = validator.validate(scenario("seoulAtBoundary").path("answers"));
        var originalRules = catalog.select(munrae);
        var revisedRules = catalog.select(revised);

        assertThat(originalRules.noticeRuleSetKey()).isNotNull();
        assertThat(revisedRules.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1592:PRIVATE_GENERAL");
        assertThat(revisedRules.noticeRuleSetKey()).isNull();
        var result = evaluator.evaluate(revised, answers, revisedRules);
        assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.checks()).extracting(ConditionCheck::conditionCode).containsExactly("MINIMUM_ADULT_AGE");
        assertThat(check(result, "MINIMUM_ADULT_AGE").status()).isEqualTo("MET");
        assertThat(evaluator.evaluate(revised, answers, originalRules)).isEqualTo(result);
    }

    private EligibilitySource source(String classification, EligibilitySource.Model selectedModel, String officialUrl) {
        return source(classification, selectedModel, officialUrl, "fixture:2026000560", 1);
    }

    private EligibilitySource source(String classification, EligibilitySource.Model selectedModel, String officialUrl,
                                     String fingerprint, long revision) {
        return new EligibilitySource(Long.parseLong(fixture.path("announcementId").asString()), revision,
                fingerprint, LocalDate.parse(fixture.path("referenceDate").asString()), officialUrl,
                "SEOUL", "ACTIVE", classification, null, Long.parseLong(fixture.path("supplyId").asString()),
                "GENERAL", selectedModel, List.of());
    }

    private JsonNode scenario(String name) {
        return scenario("scenarios", name);
    }

    private JsonNode scenario(String collection, String name) {
        for (JsonNode scenario : fixture.path(collection)) {
            if (name.equals(scenario.path("case").asString())) {
                return scenario;
            }
        }
        throw new AssertionError("S03 fixture case: " + name);
    }

    private EligibilityEvaluator.Evaluation evaluate(JsonNode scenario) {
        return evaluateAnswers(munrae, scenario.path("answers"));
    }

    private void assertConditionBoundary(String name) {
        assertConditionBoundary(scenario("conditionBoundaryScenarios", name));
    }

    private void assertConditionBoundary(JsonNode scenario) {
        String name = scenario.path("case").asString();
        EligibilitySource source = munrae;
        if (scenario.has("exclusiveAreaM2")) {
            var selectedModel = new EligibilitySource.Model(model.id(), scenario.path("exclusiveAreaM2").decimalValue(),
                    model.householdCount(), model.quantityStatus());
            source = source("PRIVATE", selectedModel, OFFICIAL_URL);
        }
        var result = evaluateAnswers(source, scenario.path("answers"));
        var expectedChecks = scenario.path("expectedChecks");
        assertThat(expectedChecks.isObject() && !expectedChecks.isEmpty()).as("%s 기대 조건", name).isTrue();
        for (var entry : expectedChecks.properties()) {
            var condition = check(result, entry.getKey());
            var expected = entry.getValue();
            assertThat(condition.status()).as("%s / %s", name, entry.getKey())
                    .isEqualTo(expected.path("status").asString());
            if (expected.has("unknownCause")) {
                assertThat(condition.unknownCause()).as("%s / %s", name, entry.getKey())
                        .isEqualTo(expected.path("unknownCause").asString());
            } else {
                assertThat(condition.unknownCause()).isNull();
            }
        }
        if (scenario.has("priorityGroup")) {
            assertThat(result.priorityGroup()).as("%s 지역 그룹", name)
                    .isEqualTo(scenario.path("priorityGroup").asString());
        }
    }

    private EligibilityEvaluator.Evaluation evaluateAnswers(EligibilitySource source, JsonNode answers) {
        return evaluator.evaluate(source, validator.validate(answers), catalog.select(source));
    }

    private static ConditionCheck check(EligibilityEvaluator.Evaluation result, String code) {
        return result.checks().stream().filter(condition -> code.equals(condition.conditionCode()))
                .findFirst().orElseThrow(() -> new AssertionError("Missing condition: " + code));
    }

    private static void assertDeposit(EligibilityEvaluator.Evaluation result, JsonNode scenario) {
        ConditionCheck deposit = check(result, ACCOUNT_AMOUNT);
        assertThat(deposit.scope()).isEqualTo("SUBSCRIPTION_ACCOUNT");
        assertThat(deposit.status()).as("%s 예치금", scenario.path("case").asString())
                .isEqualTo(scenario.path("expectedDeposit").asString());
    }

    private static void assertHeld(EligibilityEvaluator.Evaluation result, String expectedReason) {
        assertThat(result.reason()).isEqualTo(expectedReason);
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.checks()).extracting(ConditionCheck::status).doesNotContain("NOT_MET");
    }
}
