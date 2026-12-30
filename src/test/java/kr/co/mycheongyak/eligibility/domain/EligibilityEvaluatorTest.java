package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 문래 공고의 S03 정답 데이터로 자격 판정의 경계값과 보류 사유를 확인합니다. */
class EligibilityEvaluatorTest {
    private static final String REGIONAL_PRIORITY = "REGIONAL_RESIDENCE_PRIORITY";
    private static final String ACCOUNT_AMOUNT = "SUBSCRIPTION_ACCOUNT_AMOUNT";
    private static final String OFFICIAL_URL = "https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/"
            + "%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1";

    private final RuleSetCatalog catalog = new RuleSetCatalog();
    private final EligibilityEvaluator evaluator = new EligibilityEvaluator(catalog);
    private JsonNode fixture;
    private EligibilitySource.Model model;
    private EligibilitySource munrae;

    @ParameterizedTest
    @CsvSource({
            "SEOUL, REGULATED, UNKNOWN, REGULATED",
            "GYEONGGI, NOT_REGULATED, REGULATED, REGULATED",
            "GYEONGGI, NOT_REGULATED, NOT_REGULATED, NOT_REGULATED",
            "SEOUL, UNKNOWN, NOT_REGULATED, UNKNOWN",
            "SEOUL, UNKNOWN, UNKNOWN, UNKNOWN",
            "BUSAN, REGULATED, REGULATED, UNKNOWN"
    })
    void selectsCommonGeneralRules(String region, RegulationStatus speculative, RegulationStatus adjustment,
                                   RegulationStatus expected) {
        var source = new EligibilitySource(1, 1, "other", munrae.noticeDate(), OFFICIAL_URL, region, "ACTIVE",
                "PRIVATE", null, 1, "GENERAL", model, List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null),
                HousingType.PRIVATE_APT, new EligibilitySource.RegulatedArea(speculative, adjustment));

        var selection = catalog.select(source);

        assertThat(selection.lawRuleSetKey()).isEqualTo(catalog.select(munrae).lawRuleSetKey());
        assertThat(selection.noticeRuleSetKey()).isNull();
        assertThat(selection.commonGeneralRegulation()).isEqualTo(expected);
        assertThat(catalog.verifiedNotice(source, selection)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "MULTI_CHILD, REGULATED, 5, NOT_MET",
            "MULTI_CHILD, REGULATED, 6, MET",
            "NEWLYWED, NOT_REGULATED, 6, MET",
            "ELDERLY_PARENT_SUPPORT, NOT_REGULATED, 11, NOT_MET",
            "ELDERLY_PARENT_SUPPORT, NOT_REGULATED, 12, UNKNOWN",
            "FIRST_TIME_BUYER, REGULATED, 23, NOT_MET",
            "FIRST_TIME_BUYER, NOT_REGULATED, 23, UNKNOWN",
            "FIRST_TIME_BUYER, NOT_REGULATED, 24, MET",
            "NEWBORN, REGULATED, 24, MET",
            "NEWBORN, NOT_REGULATED, 12, UNKNOWN"
    })
    void checksFamilyAccountPeriod(FamilySupply family, RegulationStatus status, int months, String expected) {
        var registered = new RuleSetCatalog(List.of(), List.of(), Set.of(family));
        var date = munrae.noticeDate();
        var source = new EligibilitySource(1, 1, "other", date, OFFICIAL_URL, "GYEONGGI", "ACTIVE",
                "PRIVATE", null, 1, family.name(), model, List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null),
                HousingType.PRIVATE_APT, new EligibilitySource.RegulatedArea(status, status));
        var account = new Subscription(true, AccountType.HOUSING_SUBSCRIPTION_SAVINGS, date.minusMonths(months),
                null, null, null, null, 2_000_000L, null);
        var answers = new ApplicantRole.Personal(date.minusYears(30), false, null, account, null, null, null, null);

        var result = new EligibilityEvaluator(registered).evaluate(source, answers, registered.selectMember(source), true);

        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"NEWBORN, 85, true", "NEWBORN, 85.01, false", "FIRST_TIME_BUYER, 85.01, false",
            "MULTI_CHILD, 85.01, true", "ELDERLY_PARENT_SUPPORT, 85.01, true"})
    void checksCommonFamilyAreaLimit(String type, BigDecimal area, boolean supported) {
        var source = new EligibilitySource(1, 1, "other", munrae.noticeDate(), OFFICIAL_URL, "GYEONGGI", "ACTIVE",
                "PRIVATE", null, 1, type, new EligibilitySource.Model(3, area, 1, "CONFIRMED"), List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null),
                HousingType.PRIVATE_APT, new EligibilitySource.RegulatedArea(RegulationStatus.NOT_REGULATED,
                RegulationStatus.NOT_REGULATED));
        assertThat(catalog.selectMember(source).hasVerifiedRules()).isEqualTo(supported);
    }

    @ParameterizedTest
    @CsvSource({"SEOUL, REGULATED", "GYEONGGI, NOT_REGULATED"})
    void evaluatesVerifiedCommonFamilyOnlyForMembers(String region, RegulationStatus status) {
        var family = FamilySupply.NEWLYWED;
        var registered = new RuleSetCatalog(List.of(), List.of(), Set.of(family));
        var common = new EligibilityEvaluator(registered);
        var date = munrae.noticeDate();
        var source = new EligibilitySource(1, 1, "other", date, OFFICIAL_URL, region, "ACTIVE",
                "PRIVATE", null, 1, family.name(), model, List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null),
                HousingType.PRIVATE_APT, new EligibilitySource.RegulatedArea(status, status));
        var residence = new Residence("41", "41131", OverseasStay.NO, null, null, "41", date, "41130", date);
        var account = new Subscription(true, AccountType.HOUSING_SUBSCRIPTION_SAVINGS, date.minusMonths(6),
                null, null, null, null, 2_000_000L, null);
        var answers = new ApplicantRole.Personal(date.minusYears(30), null, residence, account, null, null, null, null);
        var rules = registered.selectMember(source);

        var result = common.evaluate(source, answers, rules, true);

        assertThat(result.checks()).extracting(ConditionCheck::conditionCode).containsExactly(
                "MINIMUM_ADULT_AGE", "APPLICATION_RESIDENCE", "SUBSCRIPTION_ACCOUNT_TYPE",
                "SUBSCRIPTION_ACCOUNT_PERIOD", ACCOUNT_AMOUNT);
        assertThat(result.checks()).extracting(ConditionCheck::status).containsOnly("MET");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(common.evaluate(source, answers, rules, false)).isEqualTo(result);
        var incheon = personal(scenario("incheonCurrentOnly").path("answers"));
        assertThat(common.evaluate(source, incheon, rules, false))
                .isEqualTo(common.evaluate(source, incheon, rules, true));
        var mismatch = new RuleSetCatalog.Selection(rules.lawRuleSetKey(), null, RegulationStatus.UNKNOWN);
        assertThat(common.evaluate(source, answers, mismatch, true).reason()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @ParameterizedTest
    @CsvSource({
            "REGULATED, 12, NOT_MET, 41131, UNKNOWN",
            "NOT_REGULATED, 11, NOT_MET, 41131, UNKNOWN",
            "NOT_REGULATED, 12, UNKNOWN, 41135, UNKNOWN",
            "NOT_REGULATED, 23, UNKNOWN, 41111, NOT_MET",
            "NOT_REGULATED, 24, MET, 41111, NOT_MET"
    })
    void evaluatesCommonRules(RegulationStatus status, int months, String period, String district, String priority) {
        var date = munrae.noticeDate();
        var source = new EligibilitySource(1, 1, "other", date, OFFICIAL_URL, "GYEONGGI", "ACTIVE",
                "PRIVATE", List.of("41131"), 1, "GENERAL", model, List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null),
                HousingType.PRIVATE_APT, new EligibilitySource.RegulatedArea(status, status));
        String city = "41111".equals(district) ? "41110" : "41130";
        var residence = new Residence("41", district, OverseasStay.NO, null, null, "41", date, city, date);
        var account = new Subscription(true, AccountType.HOUSING_SUBSCRIPTION_SAVINGS, date.minusMonths(months),
                null, null, null, null, 2_000_000L, null);
        var answers = new ApplicantRole.Personal(date.minusYears(30), null, residence, account, null, null, null, null);

        var result = evaluator.evaluate(source, answers, catalog.selectMember(source), true);

        assertThat(check(result, REGIONAL_PRIORITY).status()).isEqualTo(priority);
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo(period);
        assertThat(check(result, ACCOUNT_AMOUNT).status()).isEqualTo("MET");
    }

    @ParameterizedTest
    @CsvSource({
            "11, 85, 3000000", "11, 85.01, 6000000", "28, 102, 4000000",
            "28, 102.01, 7000000", "41, 135, 4000000", "41, 135.01, 5000000"
    })
    void depositUsesResidenceAndInclusiveAreaLimits(String sido, BigDecimal area, long expected) {
        assertThat(RuleSetCatalog.commonDepositMinimum(sido, area)).isEqualTo(expected);
    }

    // 06-3 §7 공고표 원 단위 상한 30개를 계산식과 독립적으로 비교한다.
    @ParameterizedTest
    @CsvSource({
            "3, 7533763, 9040516, 9793892, 10547268, 12054021",
            "4, 8802202, 10562642, 11442863, 12323083, 14083523",
            "5, 9326985, 11192382, 12125081, 13057779, 14923176",
            "6, 9906263, 11887516, 12878142, 13868768, 15850021",
            "7, 10485541, 12582649, 13631203, 14679757, 16776866",
            "8, 11064819, 13277783, 14384265, 15490747, 17703710"
    })
    void incomeMatchesPublishedThresholds(int persons, long base, long dual, long first, long single, long general) {
        var source = new EligibilitySource(munrae.announcementId(), munrae.revision(), munrae.noticeFingerprint(),
                munrae.noticeDate(), OFFICIAL_URL, munrae.region(), "ACTIVE", "PRIVATE", null, 2,
                FamilySupply.NEWLYWED.name(), model, List.of());
        var rules = catalog.incomeRules(source, catalog.selectMember(source));
        assertThat(rules.limit(persons, 100)).isEqualTo(base);
        assertThat(rules.limit(persons, 120)).isEqualTo(dual);
        assertThat(rules.limit(persons, 130)).isEqualTo(first);
        assertThat(rules.limit(persons, 140)).isEqualTo(single);
        assertThat(rules.limit(persons, 160)).isEqualTo(general);
    }

    @BeforeEach
    void loadMunraeFixture() throws IOException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            fixture = new JsonMapper().readTree(input);
        }
        model = new EligibilitySource.Model(Long.parseLong(fixture.path("housingModelId").asString()),
                fixture.path("exclusiveAreaM2").decimalValue(), 51, "CONFIRMED");
        munrae = source("PRIVATE", model, OFFICIAL_URL);
    }

    /** 서울 거주 기간이 딱 기준일이면 지역 우선, 하루 모자라면 아닌지 확인합니다. 지역 우선이 아니어도 신청은 가능해야 합니다. */
    @Test
    void appliesSeoulResidenceBoundary() {
        for (String name : List.of("seoulAtBoundary", "seoulNextDay")) {
            JsonNode scenario = scenario(name);
            var result = evaluate(scenario);
            assertThat(check(result, REGIONAL_PRIORITY).status()).as("%s 지역 우선", name)
                    .isEqualTo(scenario.path("expectedRegionalResidencePriority").asString());
            assertThat(check(result, "APPLICATION_RESIDENCE").assumedCurrentState()).isNull();
            assertThat(check(result, REGIONAL_PRIORITY).assumedCurrentState()).isNull();
            assertThat(result.priorityGroup()).as("%s 지역 그룹", name)
                    .isEqualTo(scenario.path("priorityGroup").asString());
            assertThat(check(result, "APPLICATION_RESIDENCE").status()).as("%s 신청 대상 지역", name)
                    .isEqualTo("MET");
        }
    }

    /** 예치금 300만 원은 충족, 299만 9,999원은 미충족인지 확인합니다. */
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

    /** 청약통장 가입 기간이 딱 채워진 날은 충족, 하루 모자라면 미충족인지 확인합니다. */
    @Test
    void appliesAccountPeriodBoundary() {
        assertConditionBoundary("accountPeriodAtBoundary");
        assertConditionBoundary("accountPeriodOneDayShort");
    }

    /** 성년 생일 당일과 하루 전을 구분하고, 확인하지 않은 미성년 예외 규칙은 단정하지 않는지 확인합니다. */
    @Test
    void appliesAdultAgeBoundaryAndHoldsUnverifiedMinorException() {
        assertConditionBoundary("adultAtBoundary");
        assertConditionBoundary("adultOneDayShort");
    }

    /** 예치금 규칙을 확인한 면적을 넘는 주택형은 추측하지 않고 보류하는지 확인합니다. */
    @Test
    void holdsDepositAboveVerifiedAreaLimit() {
        assertConditionBoundary("depositAreaAtLimit");
        assertConditionBoundary("depositAreaAboveLimit");
    }

    @ParameterizedTest
    @CsvSource({"84.9999, 2000000", "85, 2000000", "85.0001,"})
    void appliesGyeonggiMemberDepositThroughVerifiedArea(BigDecimal area, Long expectedMinimum) {
        var selected = new EligibilitySource.Model(3, area, 1, "CONFIRMED");
        var source = source("PRIVATE", selected, OFFICIAL_URL);

        assertThat(catalog.memberDepositMinimum(source, "41")).isEqualTo(expectedMinimum);
    }

    /** 경기 거주자를 서울 공고의 "수도권 기타"로 분류하는지 확인합니다. */
    @Test
    void classifiesVerifiedGyeonggiResidenceAsMetropolitanOther() {
        JsonNode gyeonggi = scenario("conditionBoundaryScenarios", "gyeonggiAtNotice");
        assertThat(gyeonggi.path("priorityGroup").asString()).as("gyeonggiAtNotice 지역 그룹 기대값")
                .isEqualTo("METROPOLITAN_OTHER");
        assertConditionBoundary(gyeonggi);
        // 신청 명의자의 거주지별 예치금(경기 200만 원)을 회원·비회원에 똑같이 적용합니다.
        assertThat(check(evaluate(gyeonggi), ACCOUNT_AMOUNT).status()).isEqualTo("MET");
    }

    /** 규칙에서 확인하지 않은 통장 종류는 충족·미충족을 단정하지 않는지 확인합니다. */
    @Test
    void holdsAccountTypeOutsideVerifiedRule() {
        assertConditionBoundary("verifiedAccountType");
        assertConditionBoundary("unverifiedAccountType");
    }

    /** 확인할 수 없는 답(UNKNOWN)과 답하지 않은 항목(생략·null, NOT_ANSWERED)을 구분하는지 확인합니다. */
    @Test
    void separatesUnknownFromNotAnswered() {
        for (String name : List.of("overseasStayExceeded", "overseasStayUnknown", "overseasStayNotAnswered",
                "incheonCurrentOnly")) {
            JsonNode scenario = scenario(name);
            boolean incheonCurrentOnly = "incheonCurrentOnly".equals(name);
            var result = evaluate(scenario);
            if (incheonCurrentOnly) {
                assertThat(check(result, "APPLICATION_RESIDENCE").status()).isEqualTo("MET");
                assertThat(check(result, REGIONAL_PRIORITY).status()).isEqualTo("NOT_MET");
                assertThat(result.priorityGroup()).isEqualTo("METROPOLITAN_OTHER");

                // 기존 표본의 미입력 기대값은 비회원에게 그대로 적용된다.
                result = evaluator.evaluate(munrae, personal(scenario.path("answers")), catalog.select(munrae), false);
            }
            assertDeposit(result, scenario);
            assertThat(check(result, "APPLICATION_RESIDENCE").assumedCurrentState()).isNull();
            assertThat(check(result, REGIONAL_PRIORITY).assumedCurrentState()).isNull();
            assertThat(result.priorityGroup()).as("%s 지역 그룹", name)
                    .isEqualTo(scenario.path("priorityGroup").asString());
            assertThat(check(result, REGIONAL_PRIORITY).status()).as("%s 지역 우선", name)
                    .isEqualTo(scenario.path("expectedRegionalResidencePriority").asString());
            if (incheonCurrentOnly) {
                assertThat(check(result, "APPLICATION_RESIDENCE").status()).isEqualTo("NOT_ANSWERED");
            }

            for (ConditionCheck condition : result.checks()) {
                var cause = assertThat(condition.unknownCause()).as("%s / %s", name, condition.conditionCode());
                if ("UNKNOWN".equals(condition.status())) {
                    cause.isIn("SOURCE_MISSING", "RULE_NOT_VERIFIED", "OUT_OF_INPUT_SCOPE");
                } else {
                    cause.isNull();
                }
            }
        }
    }

    /** 지원하지 않는 공급, 검증 안 한 규칙, 공고 근거가 없는 경우는 판정 대신 이유를 달아 보류하는지 확인합니다. */
    @Test
    void holdsUnsupportedOrUnverifiedConditions() {
        var answers = personal(scenario("seoulAtBoundary").path("answers"));
        var selectedRules = catalog.select(munrae);
        var noRules = new RuleSetCatalog.Selection(null, null);

        for (String classification : List.of("NATIONAL", "UNKNOWN")) {
            var unsupported = source(classification, model, OFFICIAL_URL);
            assertHeld(evaluator.evaluate(unsupported, answers, selectedRules, true), "UNSUPPORTED_SUPPLY");
        }
        assertHeld(evaluator.evaluate(munrae, answers, noRules, true), "RULE_NOT_VERIFIED");
        assertHeld(evaluator.evaluate(source("NATIONAL", model, null), answers, noRules, true), "UNSUPPORTED_SUPPLY");
        assertHeld(evaluator.evaluate(source("PRIVATE", model, null), answers, noRules, true), "MISSING_NOTICE_EVIDENCE");

        var withoutModel = source("PRIVATE", null, OFFICIAL_URL);
        assertHeld(evaluator.evaluate(withoutModel, answers, noRules, true), "RULE_NOT_VERIFIED");
    }

    /** 주택형을 안 골랐으면 통장 조건을 임의로 판정하지 않고 "입력 필요"로 두는지 확인합니다. */
    @Test
    void leavesAllAccountConditionsUnansweredWithoutSelectedModel() {
        var source = source("PRIVATE", null, OFFICIAL_URL);
        var answers = personal(scenario("seoulAtBoundary").path("answers"));

        var result = evaluator.evaluate(source, answers, catalog.select(source), true);

        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_TYPE").status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(result, ACCOUNT_AMOUNT).status()).isEqualTo("NOT_ANSWERED");
    }

    /** 공고에 면적 정보가 없으면 "답변 필요"보다 "공고 근거 없음"을 먼저 알려주는지 확인합니다. */
    @Test
    void givesMissingModelAreaPrecedenceOverUnansweredAccount() {
        var modelWithoutArea = new EligibilitySource.Model(model.id(), null, model.householdCount(),
                model.quantityStatus());
        var source = source("PRIVATE", modelWithoutArea, OFFICIAL_URL);
        var answers = personal(scenario("overseasStayNotAnswered").path("answers"));

        var result = evaluator.evaluate(source, answers, catalog.select(source), true);

        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(check(result, ACCOUNT_AMOUNT).status()).isEqualTo("UNKNOWN");
        assertThat(check(result, ACCOUNT_AMOUNT).unknownCause()).isEqualTo("SOURCE_MISSING");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_TYPE").status()).isEqualTo("NOT_ANSWERED");
    }

    /** 공고에 면적 정보가 없으면 "규칙 미검증"보다 "공고 근거 없음"을 먼저 알려주는지 확인합니다. */
    @Test
    void givesMissingModelAreaPrecedenceOverMissingRules() {
        var modelWithoutArea = new EligibilitySource.Model(model.id(), null, model.householdCount(),
                model.quantityStatus());
        var source = source("PRIVATE", modelWithoutArea, OFFICIAL_URL, "fixture:2026000560:revised", 2);
        var answers = personal(scenario("seoulAtBoundary").path("answers"));
        var noRules = new RuleSetCatalog.Selection(null, null);

        assertHeld(evaluator.evaluate(source, answers, noRules, true), "MISSING_NOTICE_EVIDENCE");
        var withLawOnly = evaluator.evaluate(source, answers, catalog.select(source), true);
        assertThat(withLawOnly.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(check(withLawOnly, "MINIMUM_ADULT_AGE").status()).isEqualTo("MET");
    }

    /** 공고 내용이 바뀌면 공고별 규칙은 버리되, 법령 공통 조건(성년)은 계속 판정하는지 확인합니다. */
    @Test
    void keepsVerifiedLawWhenNoticeFingerprintChanges() {
        var revised = source("PRIVATE", model, OFFICIAL_URL, "fixture:2026000560:revised", 2);
        var answers = personal(scenario("seoulAtBoundary").path("answers"));
        var originalRules = catalog.select(munrae);
        var revisedRules = catalog.select(revised);

        assertThat(originalRules.noticeRuleSetKey()).isNotNull();
        assertThat(revisedRules.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1592:PRIVATE_GENERAL");
        assertThat(revisedRules.noticeRuleSetKey()).isNull();
        var result = evaluator.evaluate(revised, answers, revisedRules, true);
        assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.checks()).extracting(ConditionCheck::conditionCode).containsExactly("MINIMUM_ADULT_AGE");
        assertThat(check(result, "MINIMUM_ADULT_AGE").status()).isEqualTo("MET");
        assertThat(evaluator.evaluate(revised, answers, originalRules, true)).isEqualTo(result);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-06-14,",
            "2026-06-15, LAW:HSR:MOLIT-1592:PRIVATE_GENERAL",
            "2026-11-23, LAW:HSR:MOLIT-1592:PRIVATE_GENERAL",
            "2026-11-24, LAW:HSR:MOLIT-1635:PRIVATE_GENERAL",
            "2026-11-25, LAW:HSR:MOLIT-1635:PRIVATE_GENERAL",
            "2027-11-23, LAW:HSR:MOLIT-1635:PRIVATE_GENERAL",
            "2027-11-24, LAW:HSR:MOLIT-1635:PRIVATE_GENERAL",
            "2027-11-25, LAW:HSR:MOLIT-1635-DEFERRED:PRIVATE_GENERAL",
            "2027-11-26, LAW:HSR:MOLIT-1635-DEFERRED:PRIVATE_GENERAL"
    })
    void selectsOnlyApplicableLawOutsideMunraeDate(LocalDate date, String expectedKey) {
        var dated = withNoticeDate(date);
        var answers = personal(scenario("seoulAtBoundary").path("answers"));
        var rules = catalog.select(dated);

        assertThat(rules.lawRuleSetKey()).isEqualTo(expectedKey);
        assertThat(rules.noticeRuleSetKey()).isNull();
        var result = evaluator.evaluate(dated, answers, rules, true);
        if (expectedKey == null) {
            assertHeld(result, "RULE_NOT_VERIFIED");
        } else {
            assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
            assertThat(result.checks()).extracting(ConditionCheck::conditionCode).containsExactly("MINIMUM_ADULT_AGE");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "2026-06-14,",
            "2026-11-23, LAW:HSR:MOLIT-1592:ELDERLY_PARENT_SUPPORT",
            "2026-11-24, LAW:HSR:MOLIT-1635:ELDERLY_PARENT_SUPPORT",
            "2026-11-25, LAW:HSR:MOLIT-1635:ELDERLY_PARENT_SUPPORT",
            "2027-11-23, LAW:HSR:MOLIT-1635:ELDERLY_PARENT_SUPPORT",
            "2027-11-24, LAW:HSR:MOLIT-1635:ELDERLY_PARENT_SUPPORT",
            "2027-11-25, LAW:HSR:MOLIT-1635-DEFERRED:ELDERLY_PARENT_SUPPORT",
            "2027-11-26, LAW:HSR:MOLIT-1635-DEFERRED:ELDERLY_PARENT_SUPPORT"
    })
    void selectsFamilyLawOnlyWithMatchingNotice(LocalDate date, String expectedKey) {
        var original = catalog.verifiedNotice(munrae, catalog.select(munrae));
        var registered = new RuleSetCatalog(new RuleSetCatalog.NoticeRules(date, "test:notice",
                "test:fingerprint", original.region(), original.localYears(), original.residence(),
                original.deposit(),
                original.accountPeriod(), null, "test:family:"));
        var source = new EligibilitySource(munrae.announcementId(), 2, "test:fingerprint", date,
                OFFICIAL_URL, "SEOUL", "ACTIVE", "PRIVATE", null, munrae.supplyId(),
                "ELDERLY_PARENT_SUPPORT", model, List.of());

        var selected = registered.selectMember(source);
        var general = withNoticeDate(date);
        var generalSelection = catalog.select(general);
        assertThat(catalog.selectMember(general)).isEqualTo(generalSelection);
        assertThat(registered.lawRules(source, selected)).isEqualTo(catalog.lawRules(general, generalSelection));
        assertThat(selected.lawRuleSetKey()).isEqualTo(expectedKey);
        assertThat(selected.noticeRuleSetKey()).isEqualTo(expectedKey == null ? null : "test:family:ELDERLY_PARENT_SUPPORT@v1");
        assertThat(catalog.selectMember(source)).isEqualTo(new RuleSetCatalog.Selection(null, null));
        assertThat(registered.select(source)).isEqualTo(new RuleSetCatalog.Selection(null, null));
    }

    @Test
    void evaluatesAnotherDateOnlyWithMatchingNoticeEvidence() {
        // 날짜에 따른 선택만 검증하기 위해 S03 조건을 테스트 전용 공고에 복사합니다.
        var original = catalog.verifiedNotice(munrae, catalog.select(munrae));
        var date = LocalDate.of(2026, 11, 23);
        var registered = new RuleSetCatalog(new RuleSetCatalog.NoticeRules(date, "test:notice",
                "test:fingerprint", original.region(), original.localYears(), original.residence(),
                original.deposit(), original.accountPeriod(), null, null));
        var dated = new EligibilitySource(munrae.announcementId(), 2, "test:fingerprint", date,
                OFFICIAL_URL, "SEOUL", "ACTIVE", "PRIVATE", null, munrae.supplyId(), "GENERAL", model, List.of());
        var answers = personal(scenario("seoulAtBoundary").path("answers"));
        var rules = registered.select(dated);

        assertThat(rules.noticeRuleSetKey()).isEqualTo("test:notice");
        var result = new EligibilityEvaluator(registered).evaluate(dated, answers, rules, true);
        assertThat(check(result, ACCOUNT_AMOUNT).status()).isEqualTo("MET");
        var unregistered = evaluator.evaluate(dated, answers, catalog.select(dated), true);
        assertThat(unregistered.reason()).isEqualTo("PARTIAL_RULES");
        assertThat(unregistered.checks()).extracting(ConditionCheck::conditionCode).containsExactly("MINIMUM_ADULT_AGE");
    }

    @Test
    void holdsAnotherDateWithoutOfficialEvidence() {
        var dated = new EligibilitySource(munrae.announcementId(), 2, "test:fingerprint", LocalDate.of(2026, 11, 23),
                null, "SEOUL", "ACTIVE", "PRIVATE", null, munrae.supplyId(), "GENERAL", model, List.of());
        var answers = personal(scenario("seoulAtBoundary").path("answers"));
        assertThat(catalog.select(dated)).isEqualTo(new RuleSetCatalog.Selection(null, null));
        assertHeld(evaluator.evaluate(dated, answers, catalog.select(dated), true), "MISSING_NOTICE_EVIDENCE");
    }

    @Test
    void holdsMissingNoticeDateEvenWithPreviouslySelectedRules() {
        var undated = withNoticeDate(null);
        var answers = personal(scenario("seoulAtBoundary").path("answers"));

        assertThat(catalog.select(undated)).isEqualTo(new RuleSetCatalog.Selection(null, null));
        assertHeld(evaluator.evaluate(undated, answers, catalog.select(munrae), true), "MISSING_NOTICE_EVIDENCE");
    }

    @Test
    void rejectsPreviousLawAfterAmendment() {
        var amended = withNoticeDate(LocalDate.of(2026, 11, 24));
        var answers = personal(scenario("seoulAtBoundary").path("answers"));

        assertHeld(evaluator.evaluate(amended, answers, catalog.select(munrae), true), "RULE_NOT_VERIFIED");
    }

    private EligibilitySource withNoticeDate(LocalDate date) {
        return new EligibilitySource(munrae.announcementId(), 1, munrae.noticeFingerprint(), date,
                OFFICIAL_URL, "SEOUL", "ACTIVE", "PRIVATE", null, munrae.supplyId(), "GENERAL", model, List.of());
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
        return evaluator.evaluate(source, personal(answers), catalog.select(source), true);
    }

    /** 회원·비회원 답변이 분석 직전에 바뀌는 모양으로 표본을 읽습니다. 생략과 null은 모두 미입력입니다. */
    private static ApplicantRole.Personal personal(JsonNode answers) {
        var area = answers.path("residence");
        var stay = area.path("overseasStayExceeded");
        var since = area.path("continuousSince").path(0);
        var residence = area.isObject() ? new Residence(text(area.path("current").path("sidoCode")),
                text(area.path("current").path("sigunguCode")),
                stay.isString() ? OverseasStay.valueOf(stay.asString()) : null, null, null,
                text(since.path("regionCode")), date(since.path("since")), null, null) : null;
        var account = answers.path("subscriptionAccount");
        var subscription = account.isObject() ? new Subscription(account.path("hasAccount").asBoolean(),
                AccountType.valueOf(account.path("type").asString()), date(account.path("qualifyingJoinedOn")),
                null, null, null, null, account.path("depositWon").asLong(), null) : null;
        return new ApplicantRole.Personal(date(answers.path("birthDate")), null, residence, subscription,
                null, null, null, null);
    }

    private static String text(JsonNode value) {
        return value.isString() ? value.asString() : null;
    }

    private static LocalDate date(JsonNode value) {
        return value.isString() ? LocalDate.parse(value.asString()) : null;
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
