package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.GeneralNoticeFixture;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #192 문래 84A 공고 4-1~4-6 및 일반공급. R은 제47조 제3항 가상 공고다.
 * 수기 정답과 현재 입력·규칙의 한계로 허용한 차이를 같은 회원 서비스 응답에 대조한다.
 */
class SupplyTypeAcceptanceTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private static final LocalDate THREE_YEARS = LocalDate.of(2023, 11, 13);
    private static final LocalDate TEN_YEARS_OLD = LocalDate.of(2016, 11, 13);
    private final List<HouseholdMember> members = new ArrayList<>();
    private final List<Home> homes = new ArrayList<>();
    private LocalDate seoulSince = THREE_YEARS;
    private Subscription account = savings(THREE_YEARS, 3_000_000L);
    private Spouse spouse;
    private short unborn;
    private Boolean taxFiveYears;
    private boolean householder = true;
    private boolean homesComplete = true;
    private Boolean previouslyOwned = false;
    private LocalDate employment;
    private Long income = 6_780_387L;
    private Long assets;
    private ConfirmationDates dates = new ConfirmationDates(DATE, DATE, DATE, DATE, DATE, (short) 2025, (short) 2026);

    @ParameterizedTest(name = "{2} / {3} → {4}")
    @CsvSource({
            "3000000, 2023-11-13, FIRST,  LOCAL,              4103",
            "3000000, 2024-11-14, FIRST,  METROPOLITAN_OTHER, 4104",
            "2999999, 2023-11-13, SECOND, LOCAL,              4105",
            "2999999, 2024-11-14, SECOND, METROPOLITAN_OTHER, 4106"
    })
    void assumedNoCancellationPreservesGeneralRoute(long deposit, LocalDate since, String rank,
                                                    String priority, String schedule) {
        account = savings(THREE_YEARS, deposit);
        seoulSince = since;
        var confirmed = generalWithHistory(Cancellation.NONE);
        assertThat(confirmed.rankGroup()).isEqualTo(rank);
        assertThat(confirmed.priorityGroup()).isEqualTo(priority);
        assertThat(confirmed.receiptRouteScheduleIds()).containsExactly(schedule);
        assertThat(confirmed.status()).isEqualTo("MET");
        assertThat(confirmed.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
        assertThat(confirmed.assumedCurrentStateGroups()).isEmpty();
        assertThat(expect(confirmed, "DISQUALIFIED_WIN", "MET").assumedCurrentState()).isFalse();

        for (LocalDate housing : Arrays.asList(DATE.minusDays(1), DATE.plusDays(1), null)) {
            dates = new ConfirmationDates(DATE, DATE, housing, DATE, DATE, (short) 2025, (short) 2026);
            var result = generalWithHistory(Cancellation.NONE);
            assertThat(expect(result, "DISQUALIFIED_WIN", "MET").assumedCurrentState()).isTrue();
            assertThat(result.assumedCurrentStateGroups()).containsExactly(AssumedGroup.HOUSING);
            assertThat(result.deferralCauses()).isEmpty();
            assertThat(result.checks()).filteredOn(c -> !"DISQUALIFIED_WIN".equals(c.conditionCode()))
                    .containsExactlyElementsOf(confirmed.checks().stream()
                            .filter(c -> !"DISQUALIFIED_WIN".equals(c.conditionCode())).toList());
            assertThat(result).as("주택 확인일 %s", housing)
                    .usingRecursiveComparison().ignoringFields("checks", "assumedCurrentStateGroups")
                    .isEqualTo(confirmed);
        }
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true", "true, true"})
    void otherRankAssumptionsRemainVisibleAlongsideCancellation(boolean household, boolean subscription) {
        var earlier = DATE.minusDays(1);
        dates = new ConfirmationDates(DATE, household ? earlier : DATE, earlier, DATE,
                subscription ? earlier : DATE, (short) 2025, (short) 2026);
        var result = generalWithHistory(Cancellation.NONE);
        var groups = new ArrayList<>(List.of(AssumedGroup.HOUSING));
        if (household) {
            groups.add(AssumedGroup.HOUSEHOLD);
        }
        if (subscription) {
            groups.add(AssumedGroup.SUBSCRIPTION);
        }
        assertThat(expect(result, "DISQUALIFIED_WIN", "MET").assumedCurrentState()).isTrue();
        assertThat(expect(result, "HOUSEHOLDER", "MET").assumedCurrentState()).isEqualTo(household);
        assertThat(expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "MET").assumedCurrentState()).isEqualTo(subscription);
        assertThat(result.assumedCurrentStateGroups()).containsExactlyInAnyOrderElementsOf(groups);
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @Test
    void housingGroupOccursOnceForOwnershipAndCancellation() {
        dates = new ConfirmationDates(DATE, DATE, DATE.minusDays(1), DATE, DATE, null, null);
        previouslyOwned = null;
        var result = generalWithHistory(Cancellation.NONE);
        for (String code : List.of("DISQUALIFIED_WIN", "APPLICANT_HOMELESS", "HOUSEHOLD_HOMELESS")) {
            assertThat(expect(result, code, "MET").assumedCurrentState()).as(code).isTrue();
        }
        assertThat(result.assumedCurrentStateGroups()).containsExactly(AssumedGroup.HOUSING);
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"UNANSWERED, NOT_ANSWERED, MORE_INPUT_REQUIRED", "ACTIVE, UNKNOWN, RULE_NOT_VERIFIED"})
    void unresolvedCancellationCannotCreateAssumedGroupOrReceipt(Cancellation input, String status, String reason) {
        dates = new ConfirmationDates(DATE, DATE, DATE.plusDays(1), DATE, DATE, null, null);
        var result = generalWithHistory(input);
        assertThat(expect(result, "DISQUALIFIED_WIN", status).assumedCurrentState()).isNull();
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo(reason);
        assertThat(result.rankGroup()).isEqualTo("FIRST");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "false, false, MET,     FIRST,   4103",
            "true,  false, UNKNOWN, UNKNOWN,",
            "true,  true,  NOT_MET, SECOND,  4105"
    })
    void separatedSpouseRankUsesConfirmedCoupleHomes(boolean withChild, boolean spouseOwns,
                                                     String status, String rank, String schedule) {
        var result = separatedSpouseAnalysis(withChild, spouseOwns);
        var count = expect(result, "HOUSEHOLD_UNDER_TWO_HOMES", status);
        assertThat(count.unknownCause()).isEqualTo(schedule == null ? "RULE_NOT_VERIFIED" : null);
        assertThat(result.rankGroup()).isEqualTo(rank);
        assertThat(result.priorityGroup()).isEqualTo("LOCAL");
        assertThat(result.receiptRouteScheduleIds()).isEqualTo(schedule == null ? List.of() : List.of(schedule));
    }

    @Test
    void assumedHouseholdDoesNotConfirmSecondRankForSeparatedSpouseWithTwoHomes() {
        dates = new ConfirmationDates(DATE, DATE.minusDays(1), DATE, DATE, DATE, (short) 2025, (short) 2026);
        var result = separatedSpouseAnalysis(true, true);

        var count = expect(result, "HOUSEHOLD_UNDER_TWO_HOMES", "NOT_MET");
        assertThat(count.assumedCurrentState()).isTrue();
        assertThat(count.unknownCause()).isNull();
        assertThat(result.assumedCurrentStateGroups()).containsExactly(AssumedGroup.HOUSEHOLD);
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.priorityGroup()).isEqualTo("LOCAL");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "1, 36, 3000000, MET,     FIRST,   4104",
            "2, 36, 3000000, NOT_MET, UNKNOWN,",
            "2, 36, 2900000, NOT_MET, SECOND,  4106",
            "2,  6, 3000000, NOT_MET, SECOND,  4106"
    })
    void unregulatedGyeonggiRank(int count, int months, long deposit, String status, String rank, String schedule) {
        for (int i = 0; i < count; i++) {
            ownHome(null);
        }
        account = savings(DATE.minusMonths(months), deposit);
        var result = unregulatedGyeonggi();

        var homesCheck = expect(result, "HOUSEHOLD_UNDER_TWO_HOMES", status);
        assertThat(result.rankGroup()).isEqualTo(rank);
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.receiptRouteScheduleIds()).isEqualTo(schedule == null ? List.of() : List.of(schedule));
        if ("UNKNOWN".equals(rank)) {
            assertThat(homesCheck.reason()).contains("공공주택지구");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "36, 3000000, UNKNOWN,",
            "36, 2900000, SECOND, 4106",
            "6, 3000000, SECOND, 4106"
    })
    void missingHomeCountStillAllowsConfirmedSecondRank(int months, long deposit, String rank, String schedule) {
        homesComplete = false;
        account = savings(DATE.minusMonths(months), deposit);
        var result = unregulatedGyeonggi();

        expect(result, "HOUSEHOLD_UNDER_TWO_HOMES", "NOT_ANSWERED");
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.rankGroup()).isEqualTo(rank);
        assertThat(result.receiptRouteScheduleIds()).isEqualTo(schedule == null ? List.of() : List.of(schedule));
    }

    @Test
    void assumedHouseholdWithOneHomeDoesNotConfirmUnregulatedFirstRank() {
        ownHome(null);
        dates = new ConfirmationDates(DATE, DATE.minusDays(1), DATE, DATE, DATE, (short) 2025, (short) 2026);
        var result = unregulatedGyeonggi();

        var count = expect(result, "HOUSEHOLD_UNDER_TWO_HOMES", "MET");
        assertThat(count.assumedCurrentState()).isTrue();
        expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "MET");
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    private EligibilityResult unregulatedGyeonggi() {
        var base = noticeSource(1024, 2050, "GENERAL", 3101, false);
        var status = RegulationStatus.NOT_REGULATED;
        var source = new EligibilitySource(1024, 1, "test:collected", DATE, base.officialUrl(), "GYEONGGI",
                "ACTIVE", "PRIVATE", List.of("41130"), 2050, "GENERAL", base.model(), base.schedules(),
                base.recruitment(), base.housingType(), new EligibilitySource.RegulatedArea(status, status));
        return analyzeSource(source, 2050, 3101L);
    }

    private EligibilityResult separatedSpouseAnalysis(boolean withChild, boolean spouseOwns) {
        ownHome(null);
        if (withChild) {
            child(TEN_YEARS_OLD, null);
        }
        if (spouseOwns) {
            homes.add(new Home("spouse-home", HomeOwner.SPOUSE, null, homes.getFirst().facts(), false));
        }
        var facts = new SpouseFacts(THREE_YEARS, false, spouseOwns, false, null, false, 0L,
                DATE.minusYears(35), true, null, null, null);
        spouse = new Spouse(facts, profile().residence(), account);

        return generalWithHistory(Cancellation.NONE, ApplicantRole.SPOUSE);
    }

    private EligibilityResult generalWithHistory(Cancellation input) {
        return generalWithHistory(input, ApplicantRole.SELF);
    }

    private EligibilityResult generalWithHistory(Cancellation input, ApplicantRole role) {
        var rules = new RuleSetCatalog();
        var clock = Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(mock(AnnouncementQueryService.class), mock(ProfileAnswerReader.class),
                rules, new EligibilityEvaluator(rules), clock);
        var source = noticeSource(1024, 2050, "GENERAL", 3101, false);
        var answers = role == ApplicantRole.SELF ? new DisqualifiedWinPolicy.Answers(input.history, null)
                : new DisqualifiedWinPolicy.Answers(null, input.history);
        return service.evaluate(source, profile(), role, LocalDate.now(clock), answers, true);
    }

    @Test
    void legacyNoticeDatePreservesFirstRankAndLocalReceipt() {
        dates = new ConfirmationDates(DATE, null, null, null, null, null, null);
        account = savings(DATE.minusYears(2), 3_000_000L);
        ownHome(null);
        var result = legacyGeneral(GoldenCase.G01);
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
        assertThat(expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "MET").assumedCurrentState()).isFalse();
    }

    @Test
    void legacyNoticeDatePreservesSecondRankAndLocalReceipt() {
        dates = new ConfirmationDates(DATE, null, null, null, null, null, null);
        account = savings(THREE_YEARS, 2_999_999L);
        var result = legacyGeneral(GoldenCase.G02);
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
        assertThat(expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "NOT_MET").assumedCurrentState()).isFalse();
    }

    @Test
    @DisplayName("G01 2024-11-13 가입, 300만원, 세대 1주택 → 수기 충족 (24개월 경계, 1순위 가능)")
    void g01OneHomeAtAccountBoundary() {
        account = savings(LocalDate.of(2024, 11, 13), 3_000_000L);
        ownHome(null);
        var result = analyze(GoldenCase.G01, 2050, "GENERAL");
        expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "MET");
        expect(result, "HOUSEHOLD_HOMELESS", "NOT_MET");
    }

    @Test
    @DisplayName("G02 예치금 2,999,999원 → 수기 충족 (1순위 미달, 2순위 가능)")
    void g02DepositShortByOneWon() {
        account = savings(THREE_YEARS, 2_999_999L);
        var result = analyze(GoldenCase.G02, 2050, "GENERAL");
        expect(result, "SUBSCRIPTION_ACCOUNT_TYPE", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "NOT_MET");
    }

    @Test
    @DisplayName("G03 적격 통장 미가입 → 수기 미충족 (두 순위 모두 불가)")
    void g03NoAccount() {
        account = new Subscription(false, null, null, null, null, null, null, null, null);
        var result = analyze(GoldenCase.G03, 2050, "GENERAL");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_AVAILABLE", "NOT_MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_TYPE", "NOT_MET");
    }

    @Test
    @DisplayName("G04 가입 여부 미확인 → 수기 보류 (2순위도 판단 불가)")
    void g04MissingAccount() {
        account = null;
        expect(analyze(GoldenCase.G04, 2050, "GENERAL"), "SUBSCRIPTION_ACCOUNT_TYPE", "NOT_ANSWERED");
    }

    @Test
    @DisplayName("G05 서울 전입 2024-11-14, 이전 경기 거주 → 수기 충족 (1순위 유지, 서울 2년 우선 제외)")
    void g05SeoulOneDayShort() {
        seoulSince = LocalDate.of(2024, 11, 14);
        var result = analyze(GoldenCase.G05, 2050, "GENERAL");
        expect(result, "APPLICATION_RESIDENCE", "MET");
        expect(result, "REGIONAL_RESIDENCE_PRIORITY", "NOT_MET");
    }

    @Test
    @DisplayName("F01 기혼 근로자, 인정 5개년, 소득 160% → 수기 충족 (일반 단계 상한)")
    void f01FiveTaxYears() {
        marry(THREE_YEARS, false);
        employment = DATE.minusYears(5);
        taxFiveYears = true;
        income = 12_054_021L;
        var result = analyze(GoldenCase.F01, 2055, "FIRST_TIME_BUYER");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "MET").reason()).contains("일반공급", "160%");
        expect(result, "SP-FIRST", "MET");
        expect(result, "FIRST_INCOME_TAX", "MET");
        expect(result, "FIRST_SINGLE_AREA", "MET");
        expect(result, "HOUSEHOLD_HOMELESS", "MET");
        expect(result, "HOUSEHOLDER", "MET");
        expect(result, "NO_RECENT_WIN", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "MET");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
    }

    @Test
    @DisplayName("F02 기혼 근로자, 인정 총 4개년 → 수기 미충족 (5개년 미달)")
    void f02FourTaxYears() {
        marry(THREE_YEARS, false);
        employment = DATE.minusYears(4);
        taxFiveYears = false;
        var result = analyze(GoldenCase.F02, 2055, "FIRST_TIME_BUYER");
        expect(result, "SP-FIRST", "MET");
        assertThat(expect(result, "FIRST_INCOME_TAX", "NOT_MET").reason()).contains("하나 이상");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    @DisplayName("F03 기혼, 인정 5개년, 현재 직업과 최근 1년 납세 불명 → 수기 보류 (직업 또는 최근 납세 확인 필요)")
    void f03UnknownEmployment() {
        marry(THREE_YEARS, false);
        // 누적 연수만 확인한 경우 OpenAPI의 결합 질문에 true로 답할 수 없다.
        taxFiveYears = null;
        var result = analyze(GoldenCase.F03, 2055, "FIRST_TIME_BUYER");
        assertThat(expect(result, "FIRST_INCOME_TAX", "NOT_ANSWERED").reason()).contains("최근 1년", "5개년");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    void singleBuyerWithoutModelNeedsUserSelection() {
        var result = singleBuyer(null);
        var area = expect(result, "FIRST_SINGLE_AREA", "NOT_ANSWERED");
        assertThat(area.unknownCause()).isNull();
        assertThat(area.reason()).contains("주택형을 선택");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(result.deferralCauses()).containsExactly(DeferralCause.USER_INPUT_MISSING);
    }

    @ParameterizedTest
    @CsvSource({", missing", "0, zero", "-1, negative"})
    void selectedModelWithInvalidAreaNeedsNoticeEvidence(BigDecimal area, String scenario) {
        var result = singleBuyer(new EligibilitySource.Model(3101, area, 1, "CONFIRMED"));
        var check = expect(result, "FIRST_SINGLE_AREA", "UNKNOWN");
        assertThat(check.unknownCause()).as(scenario).isEqualTo("SOURCE_MISSING");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(result.deferralCauses()).containsExactly(DeferralCause.NOTICE_DATA_MISSING);
    }

    @Test
    void singleBuyerAtSixtySquareMetersMeetsAreaLimit() {
        var result = singleBuyer(new EligibilitySource.Model(3101, BigDecimal.valueOf(60), 1, "CONFIRMED"));
        expect(result, "FIRST_SINGLE_AREA", "MET");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
    }

    private EligibilityResult singleBuyer(EligibilitySource.Model model) {
        taxFiveYears = true;
        employment = DATE.minusYears(5);
        Long modelId = model == null ? null : model.id();
        var source = new EligibilitySource(1024, 1, "fixture:2026000560", DATE, "https://example.com/notice",
                "SEOUL", "ACTIVE", "PRIVATE", List.of("11"), 2055, "FIRST_TIME_BUYER", model, List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null), HousingType.PRIVATE_APT,
                null, EligibilitySource.SupplyQuantity.POSITIVE);
        return analyzeSource(source, 2055, modelId);
    }

    private EligibilityResult analyzeSource(EligibilitySource source, long id, Long modelId) {
        return analyzeSource(source, id, modelId, new AnalysisIdentity.Member(42));
    }

    private EligibilityResult analyzeSource(EligibilitySource source, long id, Long modelId, AnalysisIdentity identity) {
        var announcements = mock(AnnouncementQueryService.class);
        var profiles = mock(ProfileAnswerReader.class);
        when(announcements.requireEligibilitySource(1024, id, modelId)).thenReturn(source);
        if (identity instanceof AnalysisIdentity.Guest guest) {
            when(profiles.fromGuestAnswers(guest.answers())).thenReturn(profile());
        } else {
            when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile()));
        }
        var rules = new RuleSetCatalog();
        var clock = Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(announcements, profiles, rules, new EligibilityEvaluator(rules), clock);
        return service.analyzeSupply(identity, 1024, id, modelId);
    }

    @Test
    @DisplayName("F04 1인 가구 단독세대 → 수기 미충족 (84A는 60㎡ 초과)")
    void f04SingleOverSixty() {
        taxFiveYears = true;
        employment = DATE.minusYears(5);
        var result = analyze(GoldenCase.F04, 2055, "FIRST_TIME_BUYER");
        expect(result, "FIRST_INCOME_TAX", "MET");
        expect(result, "FIRST_SINGLE_AREA", "NOT_MET");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "MET").reason()).contains("1인 가구 추첨공급");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    @DisplayName("F05 기혼, 배우자 혼인 전 소유·처분 시점 미상 → 수기 보류 (혼인 특례 적용 확인)")
    void f05SpouseSaleDateUnknown() {
        marry(THREE_YEARS, true);
        taxFiveYears = true;
        employment = DATE.minusYears(5);
        var result = analyze(GoldenCase.F05, 2055, "FIRST_TIME_BUYER");
        expect(result, "FIRST_INCOME_TAX", "MET");
        expect(result, "SP-FIRST", "NOT_ANSWERED");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    @DisplayName("W01 혼인신고 2019-11-13, 무자녀 → 수기 충족 (7년 당일, 무자녀는 순위에 반영)")
    void w01SevenYearAnniversary() {
        marry(LocalDate.of(2019, 11, 13), false);
        account = savings(LocalDate.of(2026, 5, 13), 3_000_000L);
        var result = analyze(GoldenCase.W01, 2053, "NEWLYWED");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "MET").reason()).contains("우선공급", "100%");
        expect(result, "SP-MARRY", "MET");
        expect(result, "HOUSEHOLD_HOMELESS", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "MET");
        assertThat(result.checks()).extracting(ConditionCheck::conditionCode).doesNotContain("HOUSEHOLDER");
        assertThat(result.noticeRuleSetKey()).contains("NEWLYWED");
    }

    @Test
    @DisplayName("W02 혼인신고 2019-11-12 → 수기 미충족 (7년 초과)")
    void w02PastSevenYears() {
        marry(LocalDate.of(2019, 11, 12), false);
        var result = analyze(GoldenCase.W02, 2053, "NEWLYWED");
        expect(result, "SP-MARRY", "NOT_MET");
        expect(result, "HOUSEHOLD_HOMELESS", "MET");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    @DisplayName("W03 혼인신고일 미상 → 수기 보류 (기간 산정 불가)")
    void w03MissingMarriageDate() {
        marry(null, false);
        var result = analyze(GoldenCase.W03, 2053, "NEWLYWED");
        expect(result, "SP-MARRY", "NOT_ANSWERED");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(result.deferralCauses()).contains(DeferralCause.USER_INPUT_MISSING);
    }

    @Test
    @DisplayName("W04 혼인 3년, 외벌이 141%, 부동산 331,000,000원 → 수기 충족 (추첨 자산 상한 포함)")
    void w04AssetCeiling() {
        marry(THREE_YEARS, false);
        income = 10_622_606L;
        assets = 331_000_000L;
        var result = analyze(GoldenCase.W04, 2053, "NEWLYWED");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "MET").reason()).contains("추첨공급");
        expect(result, "SP-MARRY", "MET");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
    }

    @Test
    @DisplayName("W05 혼인 3년, 외벌이 141%, 부동산 331,000,001원 → 수기 미충족 (소득·자산 경로 모두 초과)")
    void w05AssetOverByOneWon() {
        marry(THREE_YEARS, false);
        income = 10_622_606L;
        assets = 331_000_001L;
        var result = analyze(GoldenCase.W05, 2053, "NEWLYWED");
        expect(result, "SP-MARRY", "MET");
        expect(result, "INCOME_OR_REAL_ESTATE", "NOT_MET");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    @DisplayName("M01 자녀 10세와 2007-11-14생, 통장 2026-05-13 가입 → 수기 충족 (미성년 2명, 6개월 당일)")
    void m01TwoMinors() {
        child(TEN_YEARS_OLD, null);
        child(LocalDate.of(2007, 11, 14), null);
        account = savings(LocalDate.of(2026, 5, 13), 3_000_000L);
        var result = analyze(GoldenCase.M01, 2052, "MULTI_CHILD");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
        expect(result, "SP-MULTI", "MET");
        expect(result, "HOUSEHOLD_HOMELESS", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_AMOUNT", "MET");
    }

    @Test
    @DisplayName("M02 자녀 10세와 2007-11-13생뿐 → 수기 미충족 (19세 도달로 미성년 1명)")
    void m02AdultBirthday() {
        child(TEN_YEARS_OLD, null);
        child(LocalDate.of(2007, 11, 13), null);
        multi(GoldenCase.M02, "NOT_MET");
    }

    @Test
    @DisplayName("M03 10세 1명과 임신 주장, 공고일 임신 증빙 불명 → 수기 보류 (두 번째 자녀 인정 미확정)")
    void m03PregnancyPending() {
        child(TEN_YEARS_OLD, null);
        unborn = 1;
        var result = analyze(GoldenCase.M03, 2052, "MULTI_CHILD");
        var children = expect(result, "SP-MULTI", "UNKNOWN");
        assertThat(children.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(children.reason()).contains("임신진단서").doesNotContain("입양");
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    @DisplayName("M04 미성년 2명, 통장 2026-05-14 가입 → 수기 미충족 (6개월 하루 부족)")
    void m04ShortAccount() {
        child(TEN_YEARS_OLD, null);
        child(DATE.minusYears(8), null);
        account = savings(LocalDate.of(2026, 5, 14), 3_000_000L);
        var result = analyze(GoldenCase.M04, 2052, "MULTI_CHILD");
        expect(result, "SP-MULTI", "MET");
        expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "NOT_MET");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    @DisplayName("E01 배우자의 모 1961-11-13생, 2023-11-13부터 계속 동거·등재 → 수기 충족 (65세와 3년 모두 경계 포함)")
    void e01InLawAtBothBoundaries() {
        marry(DATE.minusYears(5), false);
        parent(Relationship.SPOUSE_LINEAL_ASCENDANT, LocalDate.of(1961, 11, 13), THREE_YEARS, false, false);
        assertThat(elder(GoldenCase.E01, "MET").reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
    }

    @Test
    @DisplayName("E02 70세 부친 2023-11-14부터 동거·등재 → 수기 미충족 (연속 3년 하루 부족)")
    void e02SupportOneDayShort() {
        parent(Relationship.LINEAL_ASCENDANT, DATE.minusYears(70), LocalDate.of(2023, 11, 14), false, false);
        elder(GoldenCase.E02, "NOT_MET");
    }

    @Test
    @DisplayName("E03 70세 부친 등본 이력 중간 누락 → 수기 보류 (연속성 불명)")
    void e03MissingSupportStart() {
        parent(Relationship.LINEAL_ASCENDANT, DATE.minusYears(70), null, false, false);
        assertThat(elder(GoldenCase.E03, "NOT_ANSWERED").reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    @DisplayName("E04 70세 피부양자 1주택, 고령 외 예외 없음 → 수기 미충족 (제53조 제6호 적용 제외)")
    void e04ElderHome() {
        parent(Relationship.LINEAL_ASCENDANT, DATE.minusYears(70), THREE_YEARS, true, false);
        ownHome("parent");
        var result = analyze(GoldenCase.E04, 2054, "ELDERLY_PARENT_SUPPORT");
        expect(result, "SP-ELDER", "MET");
        expect(result, "HOUSEHOLD_HOMELESS", "NOT_MET");
    }

    @Test
    @DisplayName("E05 70세 피부양자의 분리 거주 배우자 유주택 → 수기 미충족 (피부양자 배우자도 확인)")
    void e05SpouseOfParentOwns() {
        parent(Relationship.LINEAL_ASCENDANT, DATE.minusYears(70), THREE_YEARS, false, true);
        elder(GoldenCase.E05, "NOT_MET");
    }

    @Test
    @DisplayName("I01 장애인 추천 확정, 통장 없음 → 수기 충족 (문래 통장 면제)")
    void i01ExemptAccount() {
        account = new Subscription(false, null, null, null, null, null, null, null, null);
        unsupported(GoldenCase.I01, 2051, "INSTITUTION_RECOMMENDATION");
    }

    @Test
    @DisplayName("I02 기관에서 추천 제외 확정, 예비도 아님 → 수기 미충족 (추천 경로 없음)")
    void i02ExcludedRecommendation() {
        unsupported(GoldenCase.I02, 2051, "INSTITUTION_RECOMMENDATION");
    }

    @Test
    @DisplayName("I03 기관 심사 중, 명단 미확인 → 수기 보류 (미추천 확정 전)")
    void i03PendingRecommendation() {
        account = null;
        unsupported(GoldenCase.I03, 2051, "INSTITUTION_RECOMMENDATION");
    }

    @Test
    @DisplayName("R01 ③항 혁신도시예정지역, 해당 이전 공공기관 종사자, 무주택, 기타 요건 충족 가정 → 수기 충족 (가상 사례의 법정 조건 통과)")
    void r01RelocatedWorker() {
        unsupported(GoldenCase.R01, 9001, "RELOCATED_INSTITUTION");
    }

    @Test
    @DisplayName("R02 R01과 동일하나 세대 2주택 → 수기 미충족 (③항 명시적 제외)")
    void r02TwoHomes() {
        ownHome(null);
        ownHome(null);
        unsupported(GoldenCase.R02, 9001, "RELOCATED_INSTITUTION");
    }

    @Test
    @DisplayName("R03 ③항 해당 지역, 근무 기관의 이전 대상 여부 불명 → 수기 보류 (대상 기관 확인 필요)")
    void r03UnknownInstitution() {
        employment = null;
        unsupported(GoldenCase.R03, 9001, "RELOCATED_INSTITUTION");
    }

    @Test
    @DisplayName("N01 유일 자녀 2024-11-13생, 소득 130% → 수기 충족 (두 번째 생일 포함, 우선 단계)")
    void n01SecondBirthday() {
        child(LocalDate.of(2024, 11, 13), null);
        income = 9_793_892L;
        var result = newborn(GoldenCase.N01, "MET");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "MET").reason()).contains("우선공급", "130%");
    }

    @Test
    @DisplayName("N02 유일 자녀 2024-11-12생, 임신 없음 → 수기 미충족 (두 번째 생일 하루 경과)")
    void n02AfterSecondBirthday() {
        child(LocalDate.of(2024, 11, 12), null);
        newborn(GoldenCase.N02, "NOT_MET");
    }

    @Test
    @DisplayName("N03 공고일 임신 확인, 소득 161%, 부동산 미상 → 수기 보류 (자녀 요건 충족, 추첨 경로 미확정)")
    void n03PregnancyMissingAssets() {
        unborn = 1;
        income = 12_129_358L;
        var result = newborn(GoldenCase.N03, "UNKNOWN");
        assertThat(expect(result, "SP-NEW", "UNKNOWN").reason()).contains("임신진단서").doesNotContain("입양");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "NOT_ANSWERED").reason()).contains("부동산");
        assertThat(result.deferralCauses()).contains(DeferralCause.USER_INPUT_MISSING);
    }

    @Test
    @DisplayName("N04 입양 완료한 1세 자녀, 소득 161%, 부동산 331,000,000원 → 수기 충족 (입양 인정, 추첨 가능)")
    void n04AdoptedChild() {
        child(DATE.minusYears(1), DATE.minusMonths(6));
        income = 12_129_358L;
        assets = 331_000_000L;
        var result = newborn(GoldenCase.N04, "UNKNOWN");
        assertThat(expect(result, "SP-NEW", "UNKNOWN").reason()).contains("입양관계증명서").doesNotContain("임신");
        assertThat(expect(result, "INCOME_OR_REAL_ESTATE", "MET").reason()).contains("추첨공급");
    }

    @ParameterizedTest
    @CsvSource({"2007-11-14, 0, PASS", "2007-11-13, 0, FAIL", ", 1, RULE"})
    void collectedMultiChild(LocalDate secondBirth, short unbornCount, Outcome expected) {
        child(TEN_YEARS_OLD, null);
        if (secondBirth != null) {
            child(secondBirth, null);
        }
        unborn = unbornCount;
        verifyCollectedFamily(2052, FamilySupply.MULTI_CHILD, expected);
    }

    @ParameterizedTest
    @CsvSource({"2023-11-13, PASS", "2023-11-14, FAIL", ", INPUT"})
    void collectedElderSupport(LocalDate joined, Outcome expected) {
        parent(Relationship.LINEAL_ASCENDANT, DATE.minusYears(70), joined, false, false);
        verifyCollectedFamily(2054, FamilySupply.ELDERLY_PARENT_SUPPORT, expected);
    }

    @ParameterizedTest
    @CsvSource({"true, PASS", "false, FAIL", ", INPUT"})
    void collectedFirstPurchase(Boolean declared, Outcome expected) {
        marry(THREE_YEARS, false);
        taxFiveYears = declared;
        verifyCollectedFamily(2055, FamilySupply.FIRST_TIME_BUYER, expected);
    }

    @ParameterizedTest
    @CsvSource({"2024-11-13, 9793892, PASS", "2024-11-12, 9793892, FAIL", "2024-11-13, 12054022, INPUT"})
    void collectedNewborn(LocalDate birth, long monthlyIncome, Outcome expected) {
        child(birth, null);
        income = monthlyIncome;
        verifyCollectedFamily(2056, FamilySupply.NEWBORN, expected);
    }

    @Test
    void collectedNewlywedStaysUnverifiedEvenWithMarriageDate() {
        marry(THREE_YEARS, false);
        verifyCollectedFamily(2053, FamilySupply.NEWLYWED, Outcome.INPUT);
    }

    @ParameterizedTest
    @CsvSource({"2019-11-13, false, PASS", "2019-11-13, true, INPUT", "2019-11-13, , INPUT",
            "2019-11-12, , FAIL", "2019-11-12, true, FAIL", "2023-11-13, false, PASS"})
    void collectedNewlywed(LocalDate marriedOn, Boolean remarried, Outcome expected) {
        spouse = new Spouse(new SpouseFacts(marriedOn, true, false, false, null, false, 0L,
                DATE.minusYears(35), false, null, null, null, remarried), null, null);
        verifyCollectedFamily(2053, FamilySupply.NEWLYWED, expected);
    }

    private void verifyCollectedFamily(long id, FamilySupply family, Outcome expected) {
        var base = noticeSource(1024, id, family.name(), 3101, false);
        for (var status : List.of(RegulationStatus.REGULATED, RegulationStatus.NOT_REGULATED)) {
            boolean regulated = status == RegulationStatus.REGULATED;
            householder = regulated || family == FamilySupply.ELDERLY_PARENT_SUPPORT;
            var source = new EligibilitySource(1024, 1, "test:collected", DATE, base.officialUrl(),
                    regulated ? "SEOUL" : "GYEONGGI", "ACTIVE", "PRIVATE", null, id, family.name(),
                    base.model(), List.of(), base.recruitment(), base.housingType(),
                    new EligibilitySource.RegulatedArea(status, status));

            var result = analyzeSource(source, id, 3101L);
            var guest = analyzeSource(source, id, 3101L, new AnalysisIdentity.Guest(mock(GuestAnswers.class)));
            assertThat(guest.status()).as("%s %s", family, status).isEqualTo(result.status());
            assertThat(guest.reason()).isEqualTo(result.reason());
            assertThat(guest.checks()).containsExactlyElementsOf(result.checks());

            assertThat(result.status()).as("%s %s", family, status).isEqualTo(expected.status);
            assertThat(result.reason()).as("%s %s", family, status).isEqualTo(expected.reason);
            assertThat(result.deferralCauses()).containsExactlyInAnyOrderElementsOf(expected.causes);
            assertThat(result.noticeRuleSetKey()).isNull();
            assertThat(result.lawRuleSetKey()).endsWith(":" + family.name());
            expect(result, "SUBSCRIPTION_ACCOUNT_PERIOD", "MET");
            if (family == FamilySupply.NEWLYWED && expected == Outcome.INPUT) {
                assertThat(expect(result, "SP-MARRY", "NOT_ANSWERED").reason()).contains("이전 혼인기간을 합산");
            }
        }
    }

    private ConditionCheck multi(GoldenCase scenario, String status) {
        var result = analyze(scenario, 2052, "MULTI_CHILD");
        expect(result, "HOUSEHOLD_HOMELESS", "MET");
        return expect(result, "SP-MULTI", status);
    }

    private EligibilityResult elder(GoldenCase scenario, String status) {
        var result = analyze(scenario, 2054, "ELDERLY_PARENT_SUPPORT");
        expect(result, "HOUSEHOLDER", "MET");
        expect(result, "SP-ELDER", status);
        return result;
    }

    private EligibilityResult newborn(GoldenCase scenario, String status) {
        var result = analyze(scenario, 2056, "NEWBORN");
        expect(result, "HOUSEHOLDER", "MET");
        expect(result, "HOUSEHOLD_HOMELESS", "MET");
        var child = expect(result, "SP-NEW", status);
        if ("UNKNOWN".equals(status)) {
            assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
            assertThat(result.deferralCauses()).contains(DeferralCause.RULE_UNVERIFIED);
            assertThat(child.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        }
        return result;
    }

    private static ConditionCheck expect(EligibilityResult result, String code, String status) {
        var checks = result.checks().stream().filter(c -> code.equals(c.conditionCode())).toList();
        assertThat(checks).as(code).hasSize(1);
        assertThat(checks.getFirst().status()).as(code).isEqualTo(status);
        return checks.getFirst();
    }

    private void unsupported(GoldenCase scenario, long id, String type) {
        var result = analyze(scenario, id, type);
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.deferralCauses()).containsExactly(DeferralCause.UNSUPPORTED_SUPPLY);
        assertThat(result.checks()).isEmpty();
        assertThat(result.noticeRuleSetKey()).isNull();
        assertThat(result.lawRuleSetKey()).isNull();
        assertThat(result.officialUrl()).isEqualTo("https://example.com/notice");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
        assertThat(result.score()).isNull();
    }

    private static EligibilitySource.Schedule slot(long id, String type, int day, String area) {
        var date = DATE.withDayOfMonth(day);
        return new EligibilitySource.Schedule(id, type, date, date, area);
    }

    private EligibilityResult legacyGeneral(GoldenCase scenario) {
        var result = analyzeSource(noticeSource(1024, 2050, "GENERAL", 3101, false), 2050, 3101L);
        scenario.verify(result);
        return result;
    }

    private static EligibilitySource noticeSource(long notice, long id, String type, long model, boolean relocated) {
        return new EligibilitySource(notice, 1, relocated ? "example:relocated" : "fixture:2026000560",
                DATE, "https://example.com/notice", relocated ? "GANGWON" : "SEOUL", "ACTIVE", "PRIVATE",
                List.of(relocated ? "51" : "11"), id, type,
                new EligibilitySource.Model(model, new BigDecimal("84.9409"), 1, "CONFIRMED"),
                id == 2050 ? List.of(
                        slot(4103, "PRIORITY_1_RECEIPT", 24, "LOCAL"),
                        slot(4104, "PRIORITY_1_RECEIPT", 25, "OTHER_AREA"),
                        slot(4105, "PRIORITY_2_RECEIPT", 26, "LOCAL"),
                        slot(4106, "PRIORITY_2_RECEIPT", 26, "OTHER_AREA")) : List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null), HousingType.PRIVATE_APT);
    }

    private EligibilityResult analyze(GoldenCase scenario, long id, String type) {
        boolean relocated = type.equals("RELOCATED_INSTITUTION");
        long notice = relocated ? 9000 : 1024;
        long model = relocated ? 9002 : 3101;
        var source = noticeSource(notice, id, type, model, relocated);
        var announcements = mock(AnnouncementQueryService.class);
        var profiles = mock(ProfileAnswerReader.class);
        when(announcements.requireEligibilitySource(notice, id, model)).thenReturn(source);
        var snapshot = profile();
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(snapshot));
        var rules = new RuleSetCatalog();
        var clock = Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(announcements, profiles, rules, new EligibilityEvaluator(rules), clock);

        var result = service.analyzeSupply(new AnalysisIdentity.Member(42), notice, id, model);

        if (id == 2050 || id >= 2052 && id <= 2056) {
            expect(result, "MINIMUM_ADULT_AGE", "MET");
            expect(result, "APPLICATION_RESIDENCE", "MET");
            expect(result, "DISQUALIFIED_WIN", "MET");
            String history = spouse != null && spouse.facts().marriedOn() == null ? "NOT_ANSWERED" : "MET";
            expect(result, "REWINNING_RESTRICTION", history);
            if (id != 2050) {
                expect(result, "SPECIAL_SUPPLY_ONCE", history);
            }
        }
        scenario.verify(result);
        // 제58조 답변만 교체해 실제 회원 조회와 명의별 매핑을 함께 검증한다.
        assertAll(scenario.name(), Arrays.stream(Cancellation.values()).map(input -> () -> {
            when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(input.history)));
            var connected = service.analyzeSupply(new AnalysisIdentity.Member(42), notice, id, model);
            scenario.verifyConnected(result, connected, input);
            if (input == Cancellation.NONE && !"UNSUPPORTED_SUPPLY".equals(scenario.knownDeferral())) {
                scenario.verifyGoldenDecision(connected.checks(), type);
            }
        }));
        assertThat(result.referenceDate()).isEqualTo(DATE);
        assertThat(result.supplyId()).isEqualTo(Long.toString(id));
        return result;
    }

    private ProfileAnswersSnapshot profile() {
        return profile(Cancellation.NONE.history);
    }

    private ProfileAnswersSnapshot profile(DisqualifiedWinPolicy.History history) {
        boolean owns = homes.stream().anyMatch(h -> h.role() == HomeOwner.APPLICANT);
        int children = (int) members.stream()
                .filter(m -> m.facts().relationship() == Relationship.LINEAL_DESCENDANT).count();
        var applicant = new Applicant(DATE.minusYears(35), householder, owns, previouslyOwned, null, false,
                1 + members.size() + (spouse == null ? 0 : 1), children, true,
                homesComplete ? (short) homes.size() : null, homesComplete,
                income, unborn, null, employment, null, null, taxFiveYears, income, null, assets,
                null, false, null, null, null, null, null,
                history.hasDisqualifiedWinCancellation(), history.disqualifiedWonOn());
        var area = new Residence("11", null, ProfileAnswersSnapshot.OverseasStay.NO, null, true,
                "11", seoulSince, null, null);
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                spouse == null ? MaritalStatus.SINGLE : MaritalStatus.MARRIED, applicant, dates, area, account,
                spouse, List.copyOf(members), List.copyOf(homes), List.of());
    }

    private static Subscription savings(LocalDate joined, long deposit) {
        return new Subscription(true, ProfileAnswersSnapshot.AccountType.HOUSING_SUBSCRIPTION_SAVINGS,
                joined, null, joined, null, null, deposit, false);
    }

    private void marry(LocalDate date, boolean previouslyOwned) {
        spouse = new Spouse(new SpouseFacts(date, true, false, previouslyOwned, null, false, 0L,
                DATE.minusYears(35), false, null, null, null), null, null);
    }

    private void child(LocalDate birth, LocalDate adopted) {
        var facts = new HouseholdFacts(Relationship.LINEAL_DESCENDANT, birth, false, adopted == null ? birth : adopted,
                false, null, true, RegisteredWith.APPLICANT, true, true, ProfileAnswersSnapshot.OverseasStay.NO,
                false, adopted != null, adopted);
        members.add(new HouseholdMember("child-" + members.size(), facts));
    }

    private void parent(Relationship relation, LocalDate birth, LocalDate joined, boolean owns, boolean spouseOwns) {
        var facts = new HouseholdFacts(relation, birth, owns, joined, false, null, true, RegisteredWith.APPLICANT,
                true, false, ProfileAnswersSnapshot.OverseasStay.NO, spouseOwns, false, null);
        members.add(new HouseholdMember("parent", facts));
    }

    private void ownHome(String key) {
        var facts = new HomeFacts(ProfileAnswersSnapshot.AssetKind.HOUSE, ProfileAnswersSnapshot.HousingKind.APARTMENT,
                BigDecimal.valueOf(95), 500_000_000L, (short) 2026, null, BigDecimal.valueOf(100),
                ProfileAnswersSnapshot.AcquisitionReason.PURCHASE, false, true, false, false, false,
                null, null, DATE.minusYears(1), false);
        homes.add(new Home("home-" + homes.size(), key == null ? HomeOwner.APPLICANT : HomeOwner.HOUSEHOLD_MEMBER,
                key, facts, false));
    }

    private enum Cancellation {
        NONE(false, null, "MET", null, Outcome.PASS),
        ACTIVE(true, "2025-11-14", "NOT_MET", null, Outcome.FAIL),
        EXPIRED(true, "2025-11-12", "MET", null, Outcome.PASS),
        ANNIVERSARY(true, "2025-11-13", "UNKNOWN", "RULE_NOT_VERIFIED", Outcome.RULE),
        DATE_MISSING(true, null, "UNKNOWN", "RULE_NOT_VERIFIED", Outcome.RULE),
        UNANSWERED(null, null, "NOT_ANSWERED", null, Outcome.INPUT);

        private final DisqualifiedWinPolicy.History history;
        private final String status;
        private final String cause;
        private final Outcome whenOtherwiseEligible;

        Cancellation(Boolean canceled, String date, String status, String cause, Outcome whenOtherwiseEligible) {
            this.whenOtherwiseEligible = whenOtherwiseEligible;
            this.history = new DisqualifiedWinPolicy.History(canceled, date == null ? null : LocalDate.parse(date));
            this.status = status;
            this.cause = cause;
        }
    }

    private enum Outcome {
        PASS("MET", "ALL_REQUIRED_CONDITIONS_MET"),
        FAIL("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        INPUT("NEEDS_REVIEW", "MORE_INPUT_REQUIRED", DeferralCause.USER_INPUT_MISSING),
        RULE("NEEDS_REVIEW", "RULE_NOT_VERIFIED", DeferralCause.RULE_UNVERIFIED),
        BOTH("NEEDS_REVIEW", "RULE_NOT_VERIFIED", DeferralCause.USER_INPUT_MISSING, DeferralCause.RULE_UNVERIFIED);

        private final String status;
        private final String reason;
        private final List<DeferralCause> causes;

        Outcome(String status, String reason, DeferralCause... causes) {
            this.status = status;
            this.reason = reason;
            this.causes = List.of(causes);
        }
    }

    private enum GoldenCase {
        G01("MET"),
        G02("MET"),
        G03("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        G04("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        G05("MET"),
        F01("MET"),
        F02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        F03("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        F04("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        F05("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        W01("MET"),
        W02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        W03("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        W04("MET"),
        W05("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        M01("MET"),
        M02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        M03("NEEDS_REVIEW", "RULE_NOT_VERIFIED"),
        M04("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        E01("MET"),
        E02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        E03("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        E04("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        E05("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        I01("MET"),
        I02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        I03("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        R01("MET"),
        R02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        R03("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        N01("MET"),
        N02("NOT_MET", "REQUIRED_CONDITION_NOT_MET"),
        N03("NEEDS_REVIEW", "MORE_INPUT_REQUIRED"),
        N04("MET");

        private final String targetStatus;
        private final String targetReason;

        GoldenCase(String targetStatus) {
            this(targetStatus, "ALL_REQUIRED_CONDITIONS_MET");
        }

        GoldenCase(String targetStatus, String targetReason) {
            this.targetStatus = targetStatus;
            this.targetReason = targetReason;
        }

        // #192 입력이나 지원 범위가 확장되면 해당 사례만 제거하고 수기 정답은 유지한다.
        private String knownDeferral() {
            return switch (this) {
                case I01, I02, I03, R01, R02, R03 -> "UNSUPPORTED_SUPPLY";
                case N03, N04 -> "RULE_NOT_VERIFIED";
                default -> null;
            };
        }

        void verify(EligibilityResult result) {
            String deferral = knownDeferral();
            String context = name() + " 수기 정답 " + targetStatus + ", 허용 보류 " + deferral;
            if (deferral == null) {
                assertThat(result.status()).as(context).isEqualTo(targetStatus);
                assertThat(result.reason()).as(context).isEqualTo(targetReason);
            } else {
                assertThat(result.status()).as(context).isEqualTo("NEEDS_REVIEW");
                assertThat(result.reason()).as(context).isEqualTo(deferral);
                if (this == I03 || this == R03 || this == N03) {
                    assertThat(result.status()).as(context).isEqualTo(targetStatus);
                    assertThat(result.reason()).as(context).isNotEqualTo(targetReason);
                } else {
                    assertThat(result.status()).as(context).isNotEqualTo(targetStatus);
                }
            }
            assertThat(result.deferralCauses()).as(context).containsExactlyInAnyOrderElementsOf(expectedCauses());
            String rank = switch (this) {
                case G01, G05 -> "FIRST";
                case G02 -> "SECOND";
                default -> "UNKNOWN";
            };
            String priority = switch (this) {
                case G01, G02, G03, G04 -> "LOCAL";
                case G05 -> "METROPOLITAN_OTHER";
                default -> "UNKNOWN";
            };
            assertThat(result.rankGroup()).as("%s 순위", name()).isEqualTo(rank);
            assertThat(result.priorityGroup()).as("%s 지역 우선", name()).isEqualTo(priority);
            List<String> routes = switch (this) {
                case G01 -> List.of("4103");
                case G02 -> List.of("4105");
                case G05 -> List.of("4104");
                default -> List.of();
            };
            assertThat(result.receiptRouteScheduleIds()).as("%s 접수 후보", name()).isEqualTo(routes);
        }

        // 수기 전제는 집계용 복사본에만 적용한다. 실제 응답의 미확인 조건은 그대로 검증한다.
        private void verifyGoldenDecision(List<ConditionCheck> checks, String type) {
            var confirmed = checks.stream().map(check -> {
                boolean childEvidence = (this == N03 || this == N04) && "SP-NEW".equals(check.conditionCode());
                if (childEvidence) {
                    return new ConditionCheck(check.conditionCode(), check.label(), check.scope(),
                            "MET", "수기 정답의 증빙 확인 전제", check.evidenceUrl(), null);
                }
                return check;
            }).toList();
            var decision = MemberEligibilityDecision.decide(FamilySupply.from(type), confirmed,
                    "PARTIAL_RULES", false, false);
            assertThat(decision.status()).as("%s 수기 상태", name()).isEqualTo(targetStatus);
            assertThat(decision.reason()).as("%s 수기 대표 사유", name()).isEqualTo(targetReason);
            List<DeferralCause> causes = switch (this) {
                case G04, F03, F05, W03, E03, N03 -> List.of(DeferralCause.USER_INPUT_MISSING);
                case M03 -> List.of(DeferralCause.RULE_UNVERIFIED);
                default -> List.of();
            };
            assertThat(decision.causes()).as("%s 수기 보류 원인", name()).containsExactlyInAnyOrderElementsOf(causes);
        }

        // N03·N04는 제58조만 연결해도 임신·입양 증빙이 확인되지 않는다.
        private Outcome expectedAfterConnection(Cancellation input) {
            if (input == Cancellation.ACTIVE) {
                return Outcome.FAIL;
            }
            return switch (this) {
                case G01, G02, G05, F01, W01, W04, M01, E01, N01 -> input.whenOtherwiseEligible;
                case G03, F02, F04, W02, W05, M02, M04, E02, E04, E05, N02 -> Outcome.FAIL;
                case G04, F03, F05, W03, E03 -> input == Cancellation.DATE_MISSING || input == Cancellation.ANNIVERSARY
                        ? Outcome.BOTH : Outcome.INPUT;
                case M03, N04 -> input == Cancellation.UNANSWERED ? Outcome.BOTH : Outcome.RULE;
                case N03 -> Outcome.BOTH;
                case I01, I02, I03, R01, R02, R03 -> throw new AssertionError("원문 안내 공급");
            };
        }

        void verifyConnected(EligibilityResult original, EligibilityResult result, Cancellation input) {
            String context = name() + " / " + input;
            if ("UNSUPPORTED_SUPPLY".equals(knownDeferral())) {
                assertThat(result).as(context).isEqualTo(original);
                return;
            }
            var restriction = result.checks().stream().filter(c -> "DISQUALIFIED_WIN".equals(c.conditionCode())).toList();
            assertThat(restriction).as(context).singleElement().satisfies(check -> {
                assertThat(check.status()).as(context).isEqualTo(input.status);
                assertThat(check.unknownCause()).as(context).isEqualTo(input.cause);
                assertThat(check.scope()).as(context).isEqualTo("APPLICATION");
            });
            assertThat(result.checks()).as(context).filteredOn(c -> !"DISQUALIFIED_WIN".equals(c.conditionCode()))
                    .containsExactlyElementsOf(original.checks().stream()
                            .filter(c -> !"DISQUALIFIED_WIN".equals(c.conditionCode())).toList());
            var expected = expectedAfterConnection(input);
            assertThat(result.status()).as(context).isEqualTo(expected.status);
            assertThat(result.reason()).as(context).isEqualTo(expected.reason);
            assertThat(result.deferralCauses()).as(context).containsExactlyInAnyOrderElementsOf(expected.causes);
            assertThat(result.rankGroup()).as(context).isEqualTo(original.rankGroup());
            assertThat(result.priorityGroup()).as(context).isEqualTo(original.priorityGroup());
            assertThat(result.receiptRouteScheduleIds()).as(context)
                    .isEqualTo(expected == Outcome.PASS ? original.receiptRouteScheduleIds() : List.of());
        }

        private List<DeferralCause> expectedCauses() {
            return switch (this) {
                case G04, F03, F05, W03, E03 -> List.of(DeferralCause.USER_INPUT_MISSING);
                case M03, N04 -> List.of(DeferralCause.RULE_UNVERIFIED);
                case N03 -> List.of(DeferralCause.USER_INPUT_MISSING, DeferralCause.RULE_UNVERIFIED);
                case I01, I02, I03, R01, R02, R03 -> List.of(DeferralCause.UNSUPPORTED_SUPPLY);
                default -> List.of();
            };
        }
    }
@ParameterizedTest(name = "1주택 세대의 일반공급 가점제 제외 여부, 규제지역={0}")
    @ValueSource(booleans = {true, false})
    void excludesOneHomeFromPointsOnlyForRegulatedNotice(boolean regulated) {
        // Given: 06-2 §7 제28조제6항. 최근 가점제 당첨 이력이 없는 동일한 1주택 세대다.
        ownHome(null);
        var source = new EligibilitySource(1024, 1, "fixture:2026000560", DATE,
                "https://example.com/notice", "SEOUL", "ACTIVE", "PRIVATE", List.of("11"), 2050,
                "GENERAL", new EligibilitySource.Model(3101, new BigDecimal("84.9409"), 1, "CONFIRMED"),
                List.of(), new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null),
                HousingType.PRIVATE_APT);
        var rules = regulated ? new RuleSetCatalog() : GeneralNoticeFixture.nonRegulated(source);
        var selection = rules.selectMember(source);
        assertThat(selection.noticeRuleSetKey()).isNotNull();
        var announcements = mock(AnnouncementQueryService.class);
        var profiles = mock(ProfileAnswerReader.class);
        when(announcements.requireEligibilitySource(1024, 2050, null)).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile()));
        var clock = Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC);
        var service = new MemberEligibilityService(announcements, profiles, rules, new EligibilityEvaluator(rules), clock);

        // When
        var result = service.score(new AnalysisIdentity.Member(42), 1024, 2050);

        // Then: 양쪽 모두 1순위이며 비규제 공고비율에서는 1주택만으로 가점제에서 제외하지 않는다.
        assertThat(result.rank()).isEqualTo("FIRST");
        assertThat(result.ruleVersion()).isEqualTo(selection.noticeRuleSetKey());
        if (regulated) {
            assertThat(result.status()).isEqualTo(EligibilityMvpContract.ScoreResultStatus.NOT_APPLICABLE);
            assertThat(result.notApplicableReason()).contains("1주택");
            assertThat(result.items()).isEmpty();
        } else {
            assertThat(result.status()).isNotEqualTo(EligibilityMvpContract.ScoreResultStatus.NOT_APPLICABLE);
            assertThat(result.notApplicableReason()).isNull();
            assertThat(result.items()).extracting(EligibilityMvpContract.ScoreItem::name)
                    .containsExactlyInAnyOrder("POINT-HOME", "POINT-DEP", "POINT-ACCOUNT");
        }
    }

}
