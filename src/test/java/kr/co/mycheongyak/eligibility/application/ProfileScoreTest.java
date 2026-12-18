package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ApplyingWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProfileScoreTest {
    private static final Clock KST_MIDNIGHT = Clock.fixed(Instant.parse("2026-12-18T15:00:00Z"), ZoneOffset.UTC);

    @Test
    void calculates64PointsWhenAllItemsAreConfirmed() {
        // Given: 한국 시각 2026-12-19 자정, 기혼 단독 신청자의 무주택 15년과 부양가족 2명이 확인됐다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        AnalysisIdentity.Member member = new AnalysisIdentity.Member(1L);
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        AnnouncementQueryService announcements = mock(AnnouncementQueryService.class);
        when(answers.findMemberAnswers(member.memberId())).thenReturn(Optional.of(marriedApplicantWithChild(today)));
        MemberEligibilityService service = scoreService(announcements, answers);

        // When: 공고 없이 프로필만으로 기본 가점을 계산한다.
        ProfileScore result = service.profileScore(member);

        // Then: 06-1 §4 및 주택공급에 관한 규칙 별표 1에 따라 32 + 15 + min(17, 16 + 3) = 64점이다.
        assertThat(result.referenceDate()).isEqualTo(today);
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.items()).extracting(ScoreItem::points).containsExactlyInAnyOrder(32, 15, 17);
        assertThat(result.totalPoints()).isEqualTo(64);
        assertThat(result.partialConfirmedPoints()).isNull();
        assertThat(result.missingItemCodes()).isEmpty();
        verifyNoInteractions(announcements);
    }

    @ParameterizedTest
    @CsvSource({"15, 6, 15", "16, 7, 16"})
    void capsConfirmedScoreAt84Points(int homeFreeYears, int dependentCount, int accountYears) {
        // Given: 배우자를 포함한 부양가족 수와 두 기간이 만점 기준에 도달하거나 초과한다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        var profile = marriedApplicant(today, today.minusYears(30 + homeFreeYears),
                dependentCount - 1, today.minusYears(accountYears), today.minusYears(2));
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var service = scoreService(mock(AnnouncementQueryService.class), answers);

        // When: 한국 시간 기준으로 기본 가점을 계산한다.
        ProfileScore result = service.profileScore(new AnalysisIdentity.Member(1L));

        // Then: 06-1 §4의 만점 사례에 따라 각 항목의 상한과 확정 총점을 검증한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", 32), tuple("POINT-DEP", 35), tuple("POINT-ACCOUNT", 17));
        assertThat(result.totalPoints()).isEqualTo(84);
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.partialConfirmedPoints()).isNull();
        assertThat(result.missingItemCodes()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "8,  13, 60",
            "18, 14, 61",
            "24, 15, 62",
            "60, 15, 62"
    })
    void appliesHalfSpouseSubscriptionPeriodWhenMarriedAndApplyingAlone(
            int spouseMonths, int expectedAccountPoints, int expectedTotal) {
        // Given: 기혼 ALONE 신청자의 본인 통장은 10년(12점)으로 합산 상한에 걸리지 않는다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        var profile = marriedApplicant(today, LocalDate.of(1981, 12, 19), 1,
                today.minusYears(10), today.minusMonths(spouseMonths));
        assertThat(profile.applyingWith()).isEqualTo(ApplyingWith.ALONE);
        assertThat(profile.maritalStatus()).isEqualTo(MaritalStatus.MARRIED);
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var service = scoreService(mock(AnnouncementQueryService.class), answers);

        // When: 단독 신청자의 기본 가점을 계산한다.
        ProfileScore result = service.profileScore(new AnalysisIdentity.Member(1L));

        // Then: 06-1 §4 POINT-ACCOUNT에 따라 환산 4·9·12·30개월은 각각 1·2·3·3점 가산한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", 32), tuple("POINT-DEP", 15),
                        tuple("POINT-ACCOUNT", expectedAccountPoints));
        assertThat(result.totalPoints()).isEqualTo(expectedTotal);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.partialConfirmedPoints()).isNull();
    }

    // 06-1 §4 POINT-HOME 및 주택공급에 관한 규칙 별표 1. 기준일은 2026-12-19로 고정한다.
    @ParameterizedTest(name = "무주택 기산일 {0} → {1}점")
    @CsvSource({
            "2026-12-20, 0",  "2026-12-19, 2",
            "2025-12-20, 2",  "2025-12-19, 4",
            "2024-12-20, 4",  "2024-12-19, 6",
            "2023-12-20, 6",  "2023-12-19, 8",
            "2022-12-20, 8",  "2022-12-19, 10",
            "2021-12-20, 10", "2021-12-19, 12",
            "2020-12-20, 12", "2020-12-19, 14",
            "2019-12-20, 14", "2019-12-19, 16",
            "2018-12-20, 16", "2018-12-19, 18",
            "2017-12-20, 18", "2017-12-19, 20",
            "2016-12-20, 20", "2016-12-19, 22",
            "2015-12-20, 22", "2015-12-19, 24",
            "2014-12-20, 24", "2014-12-19, 26",
            "2013-12-20, 26", "2013-12-19, 28",
            "2012-12-20, 28", "2012-12-19, 30",
            "2011-12-20, 30", "2011-12-19, 32",
            "2010-12-19, 32"
    })
    void scoresHomeFreePeriodAtEachAnniversary(LocalDate start, int expectedPoints) {
        // Given: 주택 소유 이력이 없는 미혼 1인 세대의 만 30세 생일이 기산일이다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        var profile = singleApplicant(today, start.minusYears(30), true);
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var service = scoreService(mock(AnnouncementQueryService.class), answers);

        // When: 한국 시간 기준으로 기본 가점을 계산한다.
        ProfileScore result = service.profileScore(new AnalysisIdentity.Member(1L));

        // Then: 기산 전의 확정 0점도 부양가족 0명(5점), 통장 5년(7점)과 함께 총점에 반영한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", expectedPoints),
                        tuple("POINT-DEP", 5), tuple("POINT-ACCOUNT", 7));
        assertThat(result.totalPoints()).isEqualTo(expectedPoints + 12);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.partialConfirmedPoints()).isNull();
    }

    @ParameterizedTest(name = "부양가족 {0}명 → {1}점")
    @CsvSource({"0, 5", "1, 10", "2, 15", "3, 20", "4, 25", "5, 30", "6, 35", "7, 35"})
    void scoresEachDependentCount(int dependentCount, int expectedPoints) {
        // Given: 0명은 미혼 1인 세대, 1명부터는 배우자와 나머지 인원만큼의 자녀로 구성한다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        LocalDate birthDate = today.minusYears(45);
        var profile = dependentCount == 0
                ? singleApplicant(today, birthDate, true)
                : marriedApplicant(today, birthDate, dependentCount - 1, today.minusYears(5), today.minusYears(2));

        // When: 단독 신청자의 기본 가점을 계산한다.
        ProfileScore result = scoreFor(profile);

        // Then: 06-1 §4 POINT-DEP에 따라 본인은 제외하고 배우자는 포함하며 6명부터 35점이다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", expectedPoints));
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.missingItemCodes()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(value = {"false", "NULL"}, nullValues = "NULL")
    void defersDependentPointsForIncompleteHousehold(Boolean householdComplete) {
        // Given: 세대원 목록이 비어 있고 입력 완료 여부가 false 또는 미확인이다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        var profile = singleApplicant(today, today.minusYears(45), householdComplete);

        // When: 기본 가점을 계산한다.
        ProfileScore result = scoreFor(profile);

        // Then: 부양가족 0명으로 확정해 5점을 부여하지 않는다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", null));
        assertThat(result.missingItemCodes()).contains("POINT-DEP");
        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.totalPoints()).isNull();
    }

    // 06-1 §4 POINT-ACCOUNT 및 주택공급에 관한 규칙 별표 1. 각 쌍은 구간 진입 전날과 당일이다.
    @ParameterizedTest(name = "본인 통장 가입일 {0} → {1}점")
    @CsvSource({
            "2026-12-19, 1",
            "2026-06-20, 1",  "2026-06-19, 2",
            "2025-12-20, 2",  "2025-12-19, 3",
            "2024-12-20, 3",  "2024-12-19, 4",
            "2023-12-20, 4",  "2023-12-19, 5",
            "2022-12-20, 5",  "2022-12-19, 6",
            "2021-12-20, 6",  "2021-12-19, 7",
            "2020-12-20, 7",  "2020-12-19, 8",
            "2019-12-20, 8",  "2019-12-19, 9",
            "2018-12-20, 9",  "2018-12-19, 10",
            "2017-12-20, 10", "2017-12-19, 11",
            "2016-12-20, 11", "2016-12-19, 12",
            "2015-12-20, 12", "2015-12-19, 13",
            "2014-12-20, 13", "2014-12-19, 14",
            "2013-12-20, 14", "2013-12-19, 15",
            "2012-12-20, 15", "2012-12-19, 16",
            "2011-12-20, 16", "2011-12-19, 17",
            "2010-12-19, 17"
    })
    void scoresSubscriptionPeriodAtEachBoundary(LocalDate joinedOn, int expectedPoints) {
        // Given: 성년 이후 통장에 가입한 미혼 신청자의 가입일만 바꾼다.
        LocalDate today = LocalDate.of(2026, 12, 19);
        var profile = singleApplicant(today, today.minusYears(45), true, joinedOn);

        // When: 한국 시간 기준으로 본인 통장 가점을 계산한다.
        ProfileScore result = scoreFor(profile);

        // Then: 무주택 15년(32점)과 부양가족 0명(5점)에 본인 통장 점수만 더한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", 32), tuple("POINT-DEP", 5),
                        tuple("POINT-ACCOUNT", expectedPoints));
        assertThat(result.totalPoints()).isEqualTo(37 + expectedPoints);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.partialConfirmedPoints()).isNull();
    }

    @Test
    void keepsOnlyConfirmedPointsWhenAccountIsMissing() {
        LocalDate today = LocalDate.of(2026, 12, 19);
        var profile = marriedApplicantWithChild(today);
        var incomplete = new ProfileAnswersSnapshot(profile.applyingWith(), profile.maritalStatus(),
                profile.applicant(), profile.confirmationDates(), profile.residence(), null,
                profile.spouse(), profile.household(), profile.homes(), profile.winnings());
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.of(incomplete));
        var service = scoreService(mock(AnnouncementQueryService.class), answers);

        ProfileScore result = service.profileScore(new AnalysisIdentity.Member(1L));

        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isEqualTo(47);
        assertThat(result.missingItemCodes()).containsExactly("POINT-ACCOUNT");
    }

    @Test
    void doesNotInventPointsWithoutProfile() {
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.empty());
        var service = scoreService(mock(AnnouncementQueryService.class), answers);

        ProfileScore result = service.profileScore(new AnalysisIdentity.Member(1L));

        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.UNKNOWN);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isNull();
        assertThat(result.missingItemCodes()).hasSize(3);
    }

    @Test
    void excludesSpouseBonusOnlyForElderlyParentSupply() {
        LocalDate date = LocalDate.of(2026, 11, 13);
        var profile = marriedApplicant(date, date.minusYears(45), 0, date.minusYears(10), date.minusYears(2));

        // 06-1 §4: 32 + 10 + 12에 일반공급만 배우자 통장 3점을 더한다.
        assertThat(ProfileScoreCalculator.calculate(profile, date, false).totalPoints()).isEqualTo(57);
        assertThat(ProfileScoreCalculator.calculate(profile, date, true).totalPoints()).isEqualTo(54);
    }

    @Test
    void ignoresMarriageAndChildRegistrationAfterNotice() {
        LocalDate date = LocalDate.of(2013, 12, 18);
        var profile = marriedApplicant(date, date.minusYears(45), 1, date.minusYears(10), date.minusYears(2));

        // 공고일에는 미혼이고 자녀도 세대 편입 전이다.
        assertThat(ProfileScoreCalculator.calculate(profile, date).items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", 32), tuple("POINT-DEP", 5), tuple("POINT-ACCOUNT", 12));
    }

    @ParameterizedTest
    @CsvSource({"2027-11-24, 15", "2027-11-25, 10"})
    void usesRegistrationPeriodInForceForAdultDescendants(LocalDate date, int expectedPoints) {
        var family = marriedApplicant(date, date.minusYears(60), 1, date.minusYears(5), date.minusYears(2));
        var child = new HouseholdMember("adult", new HouseholdFacts(Relationship.LINEAL_DESCENDANT, date.minusYears(31),
                false, date.minusYears(2), false, null, true, RegisteredWith.APPLICANT, true, true, OverseasStay.NO,
                null, false, null));
        var profile = new ProfileAnswersSnapshot(family.applyingWith(), family.maritalStatus(), family.applicant(),
                family.confirmationDates(), null, family.subscription(), family.spouse(), List.of(child), List.of(), List.of());

        assertThat(ProfileScoreCalculator.calculate(profile, date).items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", expectedPoints));
    }

    private static MemberEligibilityService scoreService(AnnouncementQueryService announcements, ProfileAnswerReader answers) {
        var rules = new RuleSetCatalog();
        return new MemberEligibilityService(announcements, answers, rules, new EligibilityEvaluator(rules), KST_MIDNIGHT);
    }

    private static ProfileScore scoreFor(ProfileAnswersSnapshot profile) {
        ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var service = scoreService(mock(AnnouncementQueryService.class), answers);
        return service.profileScore(new AnalysisIdentity.Member(1L));
    }

    private static ProfileAnswersSnapshot singleApplicant(LocalDate today, LocalDate birthDate,
                                                          Boolean householdComplete) {
        return singleApplicant(today, birthDate, householdComplete, today.minusYears(5));
    }

    private static ProfileAnswersSnapshot singleApplicant(LocalDate today, LocalDate birthDate,
                                                          Boolean householdComplete, LocalDate joinedOn) {
        Applicant applicant = new Applicant(birthDate, true, false, false, null, false,
                1, 0, householdComplete, (short) 0, true, null, (short) 0, false, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        var dates = new ConfirmationDates(today, today, today, null, today, null, null);
        return new ProfileAnswersSnapshot(ApplyingWith.ALONE, MaritalStatus.SINGLE, applicant, dates,
                null, subscription(joinedOn), null, List.of(), List.of(), List.of());
    }

    private static ProfileAnswersSnapshot marriedApplicantWithChild(LocalDate today) {
        return marriedApplicant(today, LocalDate.of(1981, 12, 19), 1, LocalDate.of(2012, 12, 19), today.minusYears(2));
    }

    private static ProfileAnswersSnapshot marriedApplicant(LocalDate today, LocalDate birthDate,
                                                           int childCount, LocalDate accountJoinedOn,
                                                           LocalDate spouseJoinedOn) {
        Applicant applicant = new Applicant(birthDate, true, false, false, null, false,
                2 + childCount, childCount, true, (short) 0, true, null, (short) 0, false, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        SpouseFacts spouseFacts = new SpouseFacts(LocalDate.of(2013, 12, 19), true, false, false, null,
                false, null, LocalDate.of(1983, 5, 1), false, null);
        Spouse spouse = new Spouse(spouseFacts, null, subscription(spouseJoinedOn));
        List<HouseholdMember> children = IntStream.range(0, childCount)
                .mapToObj(index -> child(index + 1, LocalDate.of(2015 + index * 2, 12, 19)))
                .toList();
        ConfirmationDates dates = new ConfirmationDates(today, today, today, null, today, null, null);
        return new ProfileAnswersSnapshot(ApplyingWith.ALONE, MaritalStatus.MARRIED, applicant, dates,
                null, subscription(accountJoinedOn), spouse, children, List.of(), List.of());
    }

    private static HouseholdMember child(int number, LocalDate childBirthDate) {
        return new HouseholdMember("child-" + number, new HouseholdFacts(
                Relationship.LINEAL_DESCENDANT, childBirthDate, false, childBirthDate, false, null,
                true, RegisteredWith.BOTH, true, true, OverseasStay.NO, null, false, null));
    }

    private static Subscription subscription(LocalDate joinedOn) {
        return new Subscription(true, AccountType.HOUSING_SUBSCRIPTION_SAVINGS, joinedOn, null,
                joinedOn, null, null, null, false);
    }
}
