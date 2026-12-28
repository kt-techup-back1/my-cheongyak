package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.Model;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Winning;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** #215 인하대역 수자인 로이센트(5쪽)와 고촌센트럴자이 15차(4쪽)의 신청 자격 및 제56조 제한을 검증한다. */
class OptionalSupplyConditionsTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 1, 19);
    private static final LocalDate GOCHON_DATE = LocalDate.of(2026, 12, 21);
    private static final LocalDate SEOUL_DATE = LocalDate.of(2026, 12, 10);
    private static final String SEOUL_KEY = "NOTICE:2026940273:REMAIN-OPTIONAL@v1";
    private static final String GOCHON_KEY = "NOTICE:2026940275:REMAIN-OPTIONAL@v1";
    private static final Model GOCHON_84A = new Model(1L, new BigDecimal("84.9109"), 4, "CONFIRMED");
    private static final String AGE = "MINIMUM_ADULT_AGE";
    private static final String DOMESTIC = "DOMESTIC_RESIDENCE";
    private static final String ARTICLE_56 = "SUPPLY_ORDER_RESTRICTION";
    private final Applicant applicant = mock(Applicant.class);
    private final RuleSetCatalog catalog = mock(RuleSetCatalog.class);
    private EligibilitySource source;
    private EligibilitySource.RegulatedArea gochonArea = new EligibilitySource.RegulatedArea(
            RegulationStatus.NOT_REGULATED, RegulationStatus.NOT_REGULATED);

    @BeforeEach
    void prepareVerifiedOptionalNotice() {
        // 공고 근거 대조는 RuleSetCatalogTest에서 검증한다. ID·revision·지문·링크는 테스트 전용이다.
        source = new EligibilitySource(42L, 7L, "test-only:2026940007:original", NOTICE,
                "https://example.org/optional/2026940007", "INCHEON", "ACTIVE", "PRIVATE", null, 2L,
                "GENERAL", null, List.of(), new EligibilitySource.Recruitment(
                        EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.OPTIONAL_SUPPLY),
                HousingType.PRIVATE_APT);
        when(catalog.remainingRules(source)).thenReturn(new RuleSetCatalog.RemainingRules(
                "LAW:HSR:MOLIT-1531:REMAIN-OPTIONAL", 19, "NOTICE:2026940007:REMAIN-OPTIONAL@v1"));
        when(applicant.birthDate()).thenReturn(LocalDate.of(1995, 1, 1));
        when(applicant.isHouseholder()).thenReturn(true);
        when(applicant.ownsHome()).thenReturn(false);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 0);
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.ownedHomesComplete()).thenReturn(true);
    }

    @Test
    void acceptsDomesticAdultForBothBasicConditions() {
        var result = evaluate();

        assertCondition(result, AGE, "MET");
        assertCondition(result, DOMESTIC, "MET");
    }

    @Test
    void acceptsNineteenthBirthdayOnNoticeDate() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 1, 19));

        assertCondition(evaluate(), AGE, "MET");
    }

    @Test
    void leavesMinorExceptionOpenWhenBirthdayIsOneDayLater() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 1, 20));

        assertUnverified(evaluate(), AGE);
    }

    @Test
    void requiresBirthDate() {
        when(applicant.birthDate()).thenReturn(null);

        assertCondition(evaluate(), AGE, "NOT_ANSWERED");
    }

    @Test
    void acceptsConfirmedDomesticResidenceWithoutSido() {
        assertCondition(evaluate(null, true, OverseasStay.NO, null), DOMESTIC, "MET");
    }

    @Test
    void doesNotInferDomesticResidenceFromOverseasStayLimit() {
        assertCondition(evaluate("28", null, OverseasStay.NO, null), DOMESTIC, "NOT_ANSWERED");
    }

    @Test
    void leavesCurrentOverseasStayOpenForExceptions() {
        assertUnverified(evaluate("28", false, OverseasStay.NO, null), DOMESTIC);
    }

    @Test
    void leavesExceededOverseasStayOpenForExceptions() {
        assertUnverified(evaluate("28", true, OverseasStay.YES, null), DOMESTIC);
    }

    @Test
    void doesNotDisqualifyHomeOwner() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);

        assertOnlyOptionalRequirements(evaluate());
    }

    @Test
    void doesNotRequireHouseholdHousingAnswers() {
        when(applicant.ownsHome()).thenReturn(null);
        when(applicant.householdOwnedHomeCount()).thenReturn(null);
        when(applicant.householdMembersComplete()).thenReturn(null);
        when(applicant.ownedHomesComplete()).thenReturn(null);

        assertOnlyOptionalRequirements(evaluate());
    }

    @Test
    void doesNotRequireIncheonResidenceForSeoulApplicant() {
        assertOnlyOptionalRequirements(evaluate("11", true, OverseasStay.NO, null));
    }

    @Test
    void acceptsAdultHouseholdMemberWithoutSubscriptionAccount() {
        when(applicant.isHouseholder()).thenReturn(false);
        var noAccount = new ProfileAnswersSnapshot.Subscription(false, ProfileAnswersSnapshot.AccountType.NONE,
                null, null, null, null, null, null, null);

        assertOnlyOptionalRequirements(evaluate("28", true, OverseasStay.NO, noAccount));
    }

    @Test
    void keepsEligibilityPendingWhenArticle56IsUnknown() {
        assertArticle56Pending(evaluate());
    }

    @Test
    void acceptsGyeonggiAdultForGochonBasicConditions() {
        var result = evaluateGochon();

        assertCondition(result, AGE, "MET");
        assertCondition(result, DOMESTIC, "MET");
        assertThat(result.referenceDate()).isEqualTo(GOCHON_DATE);
        assertThat(result.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL");
        assertThat(result.noticeRuleSetKey()).isEqualTo(GOCHON_KEY);
    }

    @Test
    void acceptsNineteenthBirthdayOnGochonNoticeDate() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 12, 21));

        assertCondition(evaluateGochon(), AGE, "MET");
    }

    @Test
    void leavesGochonMinorExceptionOpenUntilVerified() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 12, 22));

        var result = evaluateGochon();
        assertUnverified(result, AGE);
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void doesNotRequireGyeonggiResidenceForSeoulApplicant() {
        assertOnlyOptionalRequirements(evaluateGochon("11", true, OverseasStay.NO, null, List.of(), GOCHON_84A));
    }

    @Test
    void acceptsGochonApplicantOwningOneHome() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);

        assertOnlyOptionalRequirements(evaluateGochon());
    }

    @Test
    void doesNotRequireHouseholdHousingAnswersForGochon() {
        when(applicant.ownsHome()).thenReturn(null);
        when(applicant.householdOwnedHomeCount()).thenReturn(null);
        when(applicant.householdMembersComplete()).thenReturn(null);
        when(applicant.ownedHomesComplete()).thenReturn(null);

        assertOnlyOptionalRequirements(evaluateGochon());
    }

    @Test
    void acceptsGochonAdultWhoIsNotHouseholder() {
        when(applicant.isHouseholder()).thenReturn(false);

        assertOnlyOptionalRequirements(evaluateGochon());
    }

    @Test
    void acceptsGochonApplicantWithoutSubscriptionAccount() {
        var noAccount = new ProfileAnswersSnapshot.Subscription(false, ProfileAnswersSnapshot.AccountType.NONE,
                null, null, null, null, null, null, null);

        assertOnlyOptionalRequirements(evaluateGochon("41", true, OverseasStay.NO, noAccount, List.of(), GOCHON_84A));
    }

    @Test
    void excludesArticle54ForVerifiedNonRegulatedPrivateGochonSupply() {
        when(applicant.hasWinningHistory()).thenReturn(true);
        var facts = new ProfileAnswersSnapshot.WinningFacts(LocalDate.of(2024, 6, 30), null, null, null,
                LocalDate.of(2027, 6, 30));
        var win = new Winning(ProfileAnswersSnapshot.WinningOwner.APPLICANT, null, facts);

        assertOnlyOptionalRequirements(evaluateGochon("41", true, OverseasStay.NO, null, List.of(win), GOCHON_84A));
    }

    @Test
    void doesNotApplyFutureOwnershipRulesToCurrentGochonApplications() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);
        // 공고 2쪽의 계약 후 주택 소유 간주 여부가 달라도 현재 신청자의 무주택 요건은 없다.
        var models = List.of(GOCHON_84A, new Model(2L, new BigDecimal("84.3506"), 3, "CONFIRMED"),
                new Model(3L, new BigDecimal("105.9852"), 2, "CONFIRMED"));
        for (var model : models) {
            var result = evaluateGochon("41", true, OverseasStay.NO, null, List.of(), model);
            assertThat(result.housingModelId()).isEqualTo(Long.toString(model.id()));
            assertOnlyOptionalRequirements(result);
        }
    }

    @Test
    void requiresDomesticResidenceAnswerForGochon() {
        var result = evaluateGochon("41", null, OverseasStay.NO, null, List.of(), GOCHON_84A);

        assertCondition(result, DOMESTIC, "NOT_ANSWERED");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    void defersGochonOverseasStayUntilExceptionIsVerified() {
        var result = evaluateGochon("41", true, OverseasStay.YES, null, List.of(), GOCHON_84A);

        assertUnverified(result, DOMESTIC);
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void keepsGochonEligibilityPendingWhenArticle56IsUnknown() {
        assertArticle56Pending(evaluateGochon());
    }

    @ParameterizedTest(name = "고촌 15차 투기과열지구={0}, 조정대상지역={1} → {2}")
    @CsvSource({
            "NOT_REGULATED, NOT_REGULATED, PARTIAL_RULES",
            "NOT_REGULATED, REGULATED,     RULE_NOT_VERIFIED",
            "NOT_REGULATED, UNKNOWN,       RULE_NOT_VERIFIED",
            "REGULATED,     NOT_REGULATED, RULE_NOT_VERIFIED",
            "REGULATED,     REGULATED,     RULE_NOT_VERIFIED",
            "REGULATED,     UNKNOWN,       RULE_NOT_VERIFIED",
            "UNKNOWN,       NOT_REGULATED, RULE_NOT_VERIFIED",
            "UNKNOWN,       REGULATED,     RULE_NOT_VERIFIED",
            "UNKNOWN,       UNKNOWN,       RULE_NOT_VERIFIED"
    })
    void checksGochonRegulationBeforeApplyingArticle54Exemption(RegulationStatus speculativeOverheated,
                                                               RegulationStatus adjustmentArea,
                                                               String expectedReason) {
        gochonArea = new EligibilitySource.RegulatedArea(speculativeOverheated, adjustmentArea);

        var result = evaluateGochon();

        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo(expectedReason);
        if ("PARTIAL_RULES".equals(expectedReason)) {
            assertThat(result.noticeRuleSetKey()).isEqualTo(GOCHON_KEY);
            assertArticle56Pending(result);
        } else {
            assertThat(result.checks()).isEmpty();
            assertThat(result.receiptRouteScheduleIds()).isEmpty();
        }
    }

    @Test
    void acceptsNineteenthBirthdayOnSeoulNoticeDate() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 12, 10));

        assertCondition(evaluateSeoul(), AGE, "MET");
    }

    @Test
    void acceptsNineteenthBirthdayBeforeSeoulNoticeDate() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 12, 9));

        assertCondition(evaluateSeoul(), AGE, "MET");
    }

    @Test
    void leavesSeoulMinorExceptionOpenUntilVerified() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 12, 11));

        var result = evaluateSeoul();
        assertUnverified(result, AGE);
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void requiresBirthDateForSeoul() {
        when(applicant.birthDate()).thenReturn(null);

        var result = evaluateSeoul();
        assertCondition(result, AGE, "NOT_ANSWERED");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    void acceptsConfirmedDomesticResidenceForSeoulWithoutSido() {
        assertCondition(evaluateSeoul(null, true, null), DOMESTIC, "MET");
    }

    @Test
    void requiresDomesticResidenceAnswerForSeoul() {
        var result = evaluateSeoul("11", null, null);

        assertCondition(result, DOMESTIC, "NOT_ANSWERED");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    void acceptsGyeonggiResidentForSeoulNotice() {
        assertOnlyOptionalRequirements(evaluateSeoul("41", true, null));
    }

    @Test
    void acceptsSeoulApplicantOwningOneHome() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);

        assertOnlyOptionalRequirements(evaluateSeoul());
    }

    @Test
    void acceptsSeoulAdultWhoIsNotHouseholder() {
        when(applicant.isHouseholder()).thenReturn(false);

        assertOnlyOptionalRequirements(evaluateSeoul());
    }

    @Test
    void acceptsSeoulApplicantWithoutSubscriptionAccount() {
        var noAccount = new ProfileAnswersSnapshot.Subscription(false, ProfileAnswersSnapshot.AccountType.NONE,
                null, null, null, null, null, null, null);

        assertOnlyOptionalRequirements(evaluateSeoul("11", true, noAccount));
    }

    @Test
    void appliesSeoulNonRegulatedSupplyExceptionInSpeculativeOverheatedArea() {
        var result = evaluateSeoul();

        assertThat(result.referenceDate()).isEqualTo(SEOUL_DATE);
        assertThat(result.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL");
        assertThat(result.noticeRuleSetKey()).isEqualTo(SEOUL_KEY);
        assertOnlyOptionalRequirements(result);
    }

    @Test
    void marksSeoulArticle56UnknownOutsideProfileInputScope() {
        var result = evaluateSeoul();

        assertCondition(result, ARTICLE_56, "UNKNOWN");
        assertThat(result.checks()).filteredOn(check -> ARTICLE_56.equals(check.conditionCode()))
                .singleElement().extracting(ConditionCheck::unknownCause).isEqualTo("OUT_OF_INPUT_SCOPE");
    }

    @Test
    void keepsSeoulEligibilityPendingWhenArticle56IsUnknown() {
        assertArticle56Pending(evaluateSeoul());
    }

    @ParameterizedTest(name = "서울 2026940273 투기과열지구={0}, 조정대상지역={1} → 공급 특례 적용")
    @CsvSource({
            "NOT_REGULATED, NOT_REGULATED",
            "NOT_REGULATED, REGULATED",
            "NOT_REGULATED, UNKNOWN",
            "REGULATED,     NOT_REGULATED",
            "REGULATED,     REGULATED",
            "REGULATED,     UNKNOWN",
            "UNKNOWN,       NOT_REGULATED",
            "UNKNOWN,       REGULATED",
            "UNKNOWN,       UNKNOWN"
    })
    void appliesSeoulSupplyExceptionRegardlessOfAreaStatus(RegulationStatus speculativeOverheated,
                                                           RegulationStatus adjustmentArea) {
        var area = new EligibilitySource.RegulatedArea(speculativeOverheated, adjustmentArea);

        var result = evaluateSeoul("11", true, null, area);

        assertThat(result.noticeRuleSetKey()).isEqualTo(SEOUL_KEY);
        assertThat(result.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL");
        assertArticle56Pending(result);
    }

    private EligibilityResult evaluateSeoul() {
        return evaluateSeoul("11", true, null);
    }

    private EligibilityResult evaluateSeoul(String sido, Boolean inKorea,
                                             ProfileAnswersSnapshot.Subscription subscription) {
        // 공고 1쪽의 비규제지역 공급 특례는 공고 키로 구분하고 관악구의 투기과열지구 지정은 유지한다.
        var area = new EligibilitySource.RegulatedArea(RegulationStatus.REGULATED, RegulationStatus.UNKNOWN);
        return evaluateSeoul(sido, inKorea, subscription, area);
    }

    private EligibilityResult evaluateSeoul(String sido, Boolean inKorea,
                                             ProfileAnswersSnapshot.Subscription subscription,
                                             EligibilitySource.RegulatedArea area) {
        var model = new Model(1L, new BigDecimal("84.9843"), 1, "CONFIRMED");
        // 실제 수집 지문과 구분한 테스트 전용 근거이며 공고 대조는 RuleSetCatalogTest에서 검증한다.
        var seoul = new EligibilitySource(44L, 9L, "test-only:2026940273:original", SEOUL_DATE,
                "https://example.org/optional/2026940273", "SEOUL", "ACTIVE", "PRIVATE", null, 4L,
                "GENERAL", model, List.of(), new EligibilitySource.Recruitment(
                        EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.OPTIONAL_SUPPLY),
                HousingType.PRIVATE_APT, area);
        when(catalog.remainingRules(seoul)).thenReturn(new RuleSetCatalog.RemainingRules(
                "LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL", 19, SEOUL_KEY));
        return evaluate(seoul, sido, inKorea, OverseasStay.NO, subscription, List.of(), SEOUL_DATE);
    }

    private static void assertArticle56Pending(EligibilityResult result) {

        assertOnlyOptionalRequirements(result);
        assertCondition(result, ARTICLE_56, "UNKNOWN");
        assertThat(result.checks()).filteredOn(check -> ARTICLE_56.equals(check.conditionCode()))
                .singleElement().extracting(ConditionCheck::unknownCause).isEqualTo("OUT_OF_INPUT_SCOPE");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.score()).isNull();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    private EligibilityResult evaluate() {
        return evaluate("28", true, OverseasStay.NO, null);
    }

    private EligibilityResult evaluate(String sido, Boolean inKorea, OverseasStay stay,
                                       ProfileAnswersSnapshot.Subscription subscription) {
        return evaluate(source, sido, inKorea, stay, subscription, List.of(), NOTICE);
    }

    private EligibilityResult evaluateGochon() {
        return evaluateGochon("41", true, OverseasStay.NO, null, List.of(), GOCHON_84A);
    }

    private EligibilityResult evaluateGochon(String sido, Boolean inKorea, OverseasStay stay,
                                              ProfileAnswersSnapshot.Subscription subscription,
                                              List<Winning> winnings, Model model) {
        // 민영 분류는 고정하고 규제지역만 바꾼다. 실제 주택 분류 UNKNOWN 표본은 AnnouncementSyncTest에서 검증한다.
        var gochon = new EligibilitySource(43L, 8L, "test-only:2026940275:private", GOCHON_DATE,
                "https://example.org/optional/2026940275", "GYEONGGI", "ACTIVE", "PRIVATE", null, 3L,
                "GENERAL", model, List.of(), new EligibilitySource.Recruitment(
                        EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.OPTIONAL_SUPPLY),
                HousingType.PRIVATE_APT, gochonArea);
        when(catalog.remainingRules(gochon)).thenReturn(new RuleSetCatalog.RemainingRules(
                "LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL", 19, GOCHON_KEY));
        return evaluate(gochon, sido, inKorea, stay, subscription, winnings, LocalDate.of(2026, 12, 23));
    }

    private EligibilityResult evaluate(EligibilitySource notice, String sido, Boolean inKorea, OverseasStay stay,
                                       ProfileAnswersSnapshot.Subscription subscription, List<Winning> winnings,
                                       LocalDate today) {
        var date = notice.noticeDate();
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, date, date, null, date, null, null);
        var residence = new ProfileAnswersSnapshot.Residence(sido, null, stay, null, inKorea, null, null, null, null);
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.SINGLE, applicant, dates, residence, subscription,
                null, List.of(), List.of(), winnings);
        var clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        var service = new MemberEligibilityService(mock(AnnouncementQueryService.class), mock(ProfileAnswerReader.class),
                catalog, new EligibilityEvaluator(catalog), clock);
        return service.evaluate(notice, profile, ApplicantRole.SELF, today, true);
    }

    private static void assertOnlyOptionalRequirements(EligibilityResult result) {
        assertThat(result.checks()).extracting(ConditionCheck::conditionCode)
                .containsExactlyInAnyOrder(AGE, DOMESTIC, ARTICLE_56);
        assertCondition(result, AGE, "MET");
        assertCondition(result, DOMESTIC, "MET");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
    }

    private static void assertUnverified(EligibilityResult result, String code) {
        assertCondition(result, code, "UNKNOWN");
        assertThat(result.checks()).filteredOn(check -> code.equals(check.conditionCode()))
                .singleElement().extracting(ConditionCheck::unknownCause).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
    }

    private static void assertCondition(EligibilityResult result, String code, String expected) {
        assertThat(result.checks()).as("공고일 %s %s (판정 사유 %s)", result.referenceDate(), code, result.reason())
                .filteredOn(check -> code.equals(check.conditionCode())).singleElement()
                .extracting(ConditionCheck::scope, ConditionCheck::status).containsExactly("APPLICATION", expected);
    }
}
