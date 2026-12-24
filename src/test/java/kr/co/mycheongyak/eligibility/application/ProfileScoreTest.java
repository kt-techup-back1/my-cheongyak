package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.DependentRules;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RecruitmentType;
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
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.dependentRulesOn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ProfileScoreTest {
    // 통장 경계 사례에는 법령 등록 전 날짜도 있어 부양가족 조건은 종전 규칙으로 고정한다.
    private static final DependentRules ACCOUNT_TEST_RULES = dependentRulesOn(LocalDate.of(2026, 11, 13));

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
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
        verifyNoInteractions(announcements);
    }

    @Test
    void scoresGuestDraftWithoutReadingMemberOrAnnouncement() {
        // Given: 검증된 비회원 초안이 회원의 64점 사례와 같은 프로필로 변환된다.
        var today = LocalDate.of(2026, 12, 19);
        var draft = mock(GuestAnswers.class);
        var answers = mock(ProfileAnswerReader.class);
        var announcements = mock(AnnouncementQueryService.class);
        when(answers.fromGuestAnswers(draft)).thenReturn(marriedApplicantWithChild(today));
        var service = scoreService(announcements, answers);

        // When
        var result = service.profileScore(new AnalysisIdentity.Guest(draft));

        // Then
        assertThat(result.referenceDate()).isEqualTo(today);
        assertThat(result.totalPoints()).isEqualTo(64);
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
        verify(answers).fromGuestAnswers(draft);
        verifyNoMoreInteractions(answers);
        verifyNoInteractions(announcements);
    }

    @ParameterizedTest(name = "전날 확인한 {0} 그룹만 추정으로 표시한다")
    @EnumSource(ScoreResultAssumedCurrentStateGroupItem.class)
    void marksOnlyGroupConfirmedYesterday(ScoreResultAssumedCurrentStateGroupItem group) {
        // Given: 전체 확인일은 오늘이지만 한 그룹만 전날 확인했고 이후 변동은 없다.
        var today = LocalDate.of(2026, 12, 19);
        var yesterday = today.minusDays(1);
        var dates = new ConfirmationDates(today,
                group == ScoreResultAssumedCurrentStateGroupItem.HOUSEHOLD ? yesterday : today,
                group == ScoreResultAssumedCurrentStateGroupItem.HOUSING ? yesterday : today, null,
                group == ScoreResultAssumedCurrentStateGroupItem.SUBSCRIPTION ? yesterday : today, null, null);
        var profile = marriedApplicantWithChild(today);

        // When
        var result = scoreFor(withConfirmations(profile, dates, profile.subscription()));

        // Then: 추정 표시는 점수와 산정 완료도를 바꾸지 않는다.
        assertThat(result.assumedCurrentStateGroups()).containsExactly(group);
        assertThat(result.totalPoints()).isEqualTo(64);
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
    }

    @Test
    void reportsOnlyGroupsUsedForPartialPoints() {
        // Given: 모든 확인일이 전날이지만 통장 입력이 없어 무주택과 부양가족만 산정한다.
        var today = LocalDate.of(2026, 12, 19);
        var yesterday = today.minusDays(1);
        var dates = new ConfirmationDates(yesterday, yesterday, yesterday, null, yesterday, null, null);
        var profile = withConfirmations(marriedApplicantWithChild(today), dates, null);

        // When
        var result = scoreFor(profile);

        // Then: 두 항목에서 쓰인 세대 정보는 한 번만 표시한다.
        assertThat(result.assumedCurrentStateGroups()).containsExactlyInAnyOrder(
                ScoreResultAssumedCurrentStateGroupItem.HOUSEHOLD, ScoreResultAssumedCurrentStateGroupItem.HOUSING);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
        assertThat(result.partialConfirmedPoints()).isEqualTo(47);
        assertThat(result.missingItemCodes()).containsExactly("POINT-ACCOUNT");
    }

    private static ProfileAnswersSnapshot withConfirmations(ProfileAnswersSnapshot profile, ConfirmationDates dates,
                                                             Subscription account) {
        return new ProfileAnswersSnapshot(profile.applyingWith(), profile.maritalStatus(), profile.applicant(),
                dates, profile.residence(), account, profile.spouse(), profile.household(), profile.homes(), profile.winnings());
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

    @ParameterizedTest(name = "배우자 통장 개설일 {0}, 인정 가입일 {1} → 통장 {2}점")
    @CsvSource({
            "2026-12-19, 2026-12-19, 13, 60",
            "2026-12-20, 2026-12-20, 12, 59",
            "2026-12-20,           , 12, 59",
            "          , 2026-12-20, 12, 59"
    })
    void scoresSpouseAccountAtNoticeDate(LocalDate openedOn, LocalDate joinedOn, int accountPoints, int total) {
        // Given: 본인 통장은 10년(12점)이고 배우자 통장 개설일과 인정 가입일을 각각 확인한다.
        var date = LocalDate.of(2026, 12, 19);
        var spouseAccount = new Subscription(true, AccountType.HOUSING_SUBSCRIPTION_SAVINGS, joinedOn, null,
                openedOn, null, null, null, false);
        var profile = marriedApplicant(date, date.minusYears(45), 1, date.minusYears(10), spouseAccount);

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 공고일 당일 가입은 1점 가산하고 이후 가입이 확인되면 본인 점수만 확정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-ACCOUNT", accountPoints));
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertFamilyScore(result, 15, total);
    }

    @Test
    void scoresPreMarriedApplicantWithoutCountingFiance() {
        // Given: 혼인 신고 전인 만 45세 단독 신청자로, 본인 통장 가입기간은 5년이다.
        var date = LocalDate.of(2026, 12, 19);
        var profile = applicantWithoutSpouse(date, date.minusYears(45), true, date.minusYears(5),
                MaritalStatus.PRE_MARRIED);

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 만 30세부터 무주택 15년을 인정하고 예비 배우자는 합산하지 않는다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", 32), tuple("POINT-DEP", 5), tuple("POINT-ACCOUNT", 7));
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.totalPoints()).isEqualTo(44);
        assertThat(result.partialConfirmedPoints()).isNull();
        assertThat(result.missingItemCodes()).isEmpty();
    }

    @ParameterizedTest(name = "{0} 단독 신청자는 무주택 기간만 보류한다")
    @EnumSource(value = MaritalStatus.class, names = {"DIVORCED", "WIDOWED"})
    void defersOnlyHomePointsAfterDivorceOrBereavement(MaritalStatus status) {
        // Given: 과거 혼인일은 알 수 없지만 부양가족 0명과 본인 통장 가입기간 5년은 확인된다.
        var date = LocalDate.of(2026, 12, 19);
        var profile = applicantWithoutSpouse(date, date.minusYears(45), true, date.minusYears(5), status);

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", null), tuple("POINT-DEP", 5), tuple("POINT-ACCOUNT", 7));
        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isEqualTo(12);
        assertThat(result.missingItemCodes()).containsExactly("POINT-HOME");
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
        var incomplete = withConfirmations(profile, profile.confirmationDates(), null);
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

    // 06-1 §4 POINT-ACCOUNT, 06-2 §4-4, 주택공급에 관한 규칙 제10조제6항 및 FAQ Q46.
    @ParameterizedTest(name = "성년 도달일 {0}, 가입일 {1}, 기준일 {2} → 통장 {3}점")
    @CsvSource({
            // 2024년 이전 인정 상한 2년 직전·당일·초과. 이후 미성년 기간 2년을 더한다.
            "2026-01-01, 2022-01-02, 2026-01-01, 5",
            "2026-01-01, 2022-01-01, 2026-01-01, 6",
            "2026-01-01, 2021-12-31, 2026-01-01, 6",
            "2026-01-01, 2019-01-01, 2026-01-01, 6",
            // 2024년 이후 5년 직전·당일, 이전 기간을 합쳐 5년을 넘는 경우.
            "2029-01-01, 2024-01-02, 2029-01-01, 6",
            "2029-01-01, 2024-01-01, 2029-01-01, 7",
            "2029-01-01, 2023-12-31, 2029-01-01, 7",
            "2029-01-01, 2022-01-01, 2029-01-01, 7",
            // 성년 이후의 기간은 미성년 상한 밖에서 누적한다.
            "2026-01-01, 2019-01-01, 2027-01-01, 7",
            "2029-01-01, 2022-01-01, 2030-01-01, 8",
            // 2024년 전에 성년이 된 경우: 미성년 2년과 성년 6년을 인정한다.
            "2020-01-01, 2015-01-01, 2026-01-01, 10",
            // 2024년 중간에 성년이 된 경우: 2년 + 6개월 + 성년 6개월.
            "2024-07-01, 2018-01-01, 2025-01-01, 5",
            // 제1287호 부칙 제3조: 상한 확대 시행 전 공고는 종전 2년 상한을 적용한다.
            "2024-06-01, 2018-01-01, 2024-06-30, 4",
            // 성년 도달 당일 가입한 경우에는 미성년 기간이 없다.
            "2026-01-01, 2026-01-01, 2027-01-01, 3"
    })
    void capsMinorSubscriptionPeriod(LocalDate adultOn, LocalDate joinedOn, LocalDate referenceDate,
                                     int expectedPoints) {
        // Given: 성년 의제나 배우자 가산이 없는 미혼 신청자의 청약통장이다.
        var profile = singleApplicant(referenceDate, adultOn.minusYears(19), true, joinedOn);

        // When: 현재 시각과 무관하게 사례별 기준일로 가점을 계산한다.
        var result = ProfileScoreCalculator.calculate(profile, referenceDate, false, ACCOUNT_TEST_RULES);

        // Then: 가입기간이 확인된 통장은 인정 상한을 적용해 점수를 산정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-ACCOUNT", expectedPoints));
        assertThat(result.missingItemCodes()).doesNotContain("POINT-ACCOUNT");
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.totalPoints()).isEqualTo(5 + expectedPoints);
        assertThat(result.partialConfirmedPoints()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"2025-02-28", "2026-02-28"})
    void defersSpouseBonusWhenLeapDayChangesTheScore(LocalDate referenceDate) {
        // Given: 2월 29일 가입 후 평년 2월 말에 50% 환산 기간이 6개월 또는 1년에 도달하는지 미확인이다.
        var profile = leapDaySpouseProfile(referenceDate);

        // When: 기혼 단독 신청자의 기준일 가점을 계산한다.
        var result = ProfileScoreCalculator.calculate(profile, referenceDate, false, ACCOUNT_TEST_RULES);

        // Then: 06-1 §4에 따라 통장 항목을 보류하고 무주택 32점과 부양가족 15점만 합산한다.
        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .containsExactlyInAnyOrder(tuple("POINT-HOME", 32), tuple("POINT-DEP", 15), tuple("POINT-ACCOUNT", null));
        assertThat(result.missingItemCodes()).containsExactly("POINT-ACCOUNT");
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isEqualTo(47);
    }

    @ParameterizedTest
    @CsvSource({
            "2025-02-27, 13, 60",
            "2025-03-01, 14, 61",
            "2026-02-27, 14, 61",
            "2026-03-01, 15, 62",
            "2027-02-28, 15, 62"
    })
    void confirmsSpouseBonusWhenLeapDayCannotChangeTheScore(LocalDate referenceDate, int accountPoints, int total) {
        // Given: 본인 통장 10년은 12점이며 배우자 가산 후에도 합산 상한에 걸리지 않는다.
        var profile = leapDaySpouseProfile(referenceDate);

        // When: 1·2년 경계 전후와 배우자 가산 상한에 이미 도달한 3년차를 계산한다.
        var result = ProfileScoreCalculator.calculate(profile, referenceDate, false, ACCOUNT_TEST_RULES);

        // Then: 06-2 §4-4의 배우자 가산 1·2·3점 구간이 확실하면 총점을 확정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-ACCOUNT", accountPoints));
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.totalPoints()).isEqualTo(total);
        assertThat(result.partialConfirmedPoints()).isNull();
        assertThat(result.missingItemCodes()).isEmpty();
    }

    @ParameterizedTest(name = "기준일 {0}, 본인 가입 {1}년이면 배우자 윤일 경계에도 통장 17점 확정")
    @CsvSource({
            "2025-02-28, 14",
            "2025-02-28, 15",
            "2026-02-28, 13",
            "2026-02-28, 15"
    })
    void confirmsAccountCapDespiteSpouseLeapDayBoundary(LocalDate referenceDate, int ownYears) {
        // Given: 배우자 가산은 첫 경계에서 1~2점, 두 번째 경계에서 2~3점이며 최솟값으로도 합계가 17점 이상이다.
        var profile = marriedApplicant(referenceDate, LocalDate.of(1979, 1, 1), 1,
                referenceDate.minusYears(ownYears), LocalDate.of(2024, 2, 29));

        // When: 기혼 단독 신청자의 통장 점수에 06-1 §4의 합산 상한을 적용한다.
        var result = ProfileScoreCalculator.calculate(profile, referenceDate, false, ACCOUNT_TEST_RULES);

        // Then: 윤일 환산에 관계없이 무주택 32점, 부양가족 15점, 통장 17점으로 확정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-ACCOUNT", 17));
        assertThat(result.totalPoints()).isEqualTo(64);
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
        assertThat(result.partialConfirmedPoints()).isNull();
        assertThat(result.missingItemCodes()).isEmpty();
    }

    @ParameterizedTest(name = "본인 가입 {0}년, 배우자 통장 미입력 → 통장 17점 확정")
    @CsvSource({"15", "16"})
    void confirmsAccountCapWithoutSpouseAccount(int ownYears) {
        // Given: 기혼 단독 신청자의 본인 통장만으로 17점에 도달했고 배우자 통장 정보는 없다.
        var date = LocalDate.of(2026, 12, 19);
        var profile = marriedApplicant(date, date.minusYears(45), 1, date.minusYears(ownYears), (Subscription) null);

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 배우자 가산 여부가 합산 상한을 바꾸지 않으므로 32 + 15 + 17점을 확정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-ACCOUNT", 17));
        assertThat(result.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertFamilyScore(result, 15, 64);
        assertThat(ProfileScoreCalculator.missingInputs(profile, date, false, dependentRulesOn(date))).isEmpty();
    }

    @Test
    void defersAccountWithoutSpouseAccountOneDayBeforeCap() {
        // Given: 본인 가입 15년까지 하루 남아 배우자 가산에 따라 16점 또는 17점이 된다.
        var date = LocalDate.of(2026, 12, 19);
        var profile = marriedApplicant(date, date.minusYears(45), 1, date.minusYears(15).plusDays(1),
                (Subscription) null);

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 통장만 보류하고 무주택 32점과 부양가족 15점을 합산한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-ACCOUNT", null));
        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isEqualTo(47);
        assertThat(result.missingItemCodes()).containsExactly("POINT-ACCOUNT");
        assertThat(ProfileScoreCalculator.missingInputs(profile, date, false, dependentRulesOn(date)))
                .containsExactly("POINT-ACCOUNT");
    }

    private static ProfileAnswersSnapshot leapDaySpouseProfile(LocalDate referenceDate) {
        return marriedApplicant(referenceDate, LocalDate.of(1979, 1, 1), 1,
                referenceDate.minusYears(10), LocalDate.of(2024, 2, 29));
    }

    @Test
    void excludesSpouseBonusOnlyForElderlyParentSupply() {
        LocalDate date = LocalDate.of(2026, 11, 13);
        var profile = marriedApplicant(date, date.minusYears(45), 0, date.minusYears(10), date.minusYears(2));

        // 06-1 §4: 32 + 10 + 12에 일반공급만 배우자 통장 3점을 더한다.
        assertThat(ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date)).totalPoints())
                .isEqualTo(57);
        assertThat(ProfileScoreCalculator.calculate(profile, date, true, dependentRulesOn(date)).totalPoints())
                .isEqualTo(54);
    }

    @Test
    void ignoresMarriageAndChildRegistrationAfterNotice() {
        LocalDate date = LocalDate.of(2013, 12, 18);
        var profile = marriedApplicant(date, date.minusYears(45), 1, date.minusYears(10), date.minusYears(2));

        // 공고일에는 미혼이고 자녀도 세대 편입 전이다.
        assertThat(ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date)).items())
                .extracting(ScoreItem::name, ScoreItem::points)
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

        assertThat(ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date)).items())
                .extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", expectedPoints));
    }

    @ParameterizedTest
    @CsvSource({"2027-11-24, 15", "2027-11-25, 10"})
    void announcementScoreUsesNoticeDateEvenAfterRuleChange(LocalDate noticeDate, int expectedPoints) {
        var service = serviceWithAdultChild(LocalDate.of(2027, 11, 26), noticeDate);

        var result = service.score(new AnalysisIdentity.Member(1L), 1, 2);

        assertThat(result.referenceDate()).isEqualTo(noticeDate);
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", expectedPoints));
        assertThat(result.missingItemCodes()).doesNotContain("POINT-DEP");
    }

    @ParameterizedTest
    @CsvSource({"2027-11-24, 15", "2027-11-25, 10"})
    void profileScoreUsesTodayInKoreaAtRuleChange(LocalDate today, int expectedPoints) {
        var service = serviceWithAdultChild(today, today);

        var result = service.profileScore(new AnalysisIdentity.Member(1L));

        assertThat(result.referenceDate()).isEqualTo(today);
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", expectedPoints));
    }

    @Test
    void holdsDependentScoreBeforeFirstRegisteredLawDespiteCompleteChildFacts() {
        var noticeDate = LocalDate.of(2026, 6, 14);
        var service = serviceWithAdultChild(LocalDate.of(2026, 12, 19), noticeDate);

        var result = service.score(new AnalysisIdentity.Member(1L), 1, 2);

        assertThat(dependentRulesOn(noticeDate)).isNull();
        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points).contains(tuple("POINT-DEP", null));
        assertThat(result.missingItemCodes()).containsExactly("POINT-DEP");
        assertThat(result.improvementHints()).extracting(hint -> hint.conditionCode()).contains("RULE_NOT_VERIFIED");
    }

    @ParameterizedTest(name = "미등록 법령의 공고 URL {0}, 모집 유형 {1}")
    @CsvSource({", MAIN", "https://example.com/notice, UNKNOWN"})
    void reportsUnregisteredLawAlongsideMissingNoticeEvidence(String url, RecruitmentType type) {
        var service = serviceWithAdultChild(LocalDate.of(2026, 12, 19), LocalDate.of(2026, 6, 14), url, type);

        var result = service.score(new AnalysisIdentity.Member(1L), 1, 2);

        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.improvementHints()).extracting(hint -> hint.conditionCode())
                .containsOnlyOnce("MISSING_NOTICE_EVIDENCE", "RULE_NOT_VERIFIED");
    }

    private static MemberEligibilityService serviceWithAdultChild(LocalDate today, LocalDate referenceDate) {
        return serviceWithAdultChild(today, referenceDate, "https://example.com/notice", RecruitmentType.MAIN);
    }

    private static MemberEligibilityService serviceWithAdultChild(LocalDate today, LocalDate referenceDate,
                                                                 String url, RecruitmentType type) {
        // 2년 등재된 미혼 자녀는 종전 기준만 충족한다.
        var profile = familyWithMember(referenceDate, new HouseholdFacts(Relationship.LINEAL_DESCENDANT,
                referenceDate.minusYears(31), false, referenceDate.minusYears(2), false, null,
                true, RegisteredWith.APPLICANT, true, true, OverseasStay.NO, null, false, null));
        var answers = mock(ProfileAnswerReader.class);
        when(answers.findMemberAnswers(1L)).thenReturn(Optional.of(profile));
        var announcements = mock(AnnouncementQueryService.class);
        var source = new EligibilitySource(1, 1, "test:score", referenceDate, url,
                "SEOUL", "ACTIVE", "PRIVATE", List.of("11"), 2, "GENERAL", null, List.of(),
                new EligibilitySource.Recruitment(type, null), HousingType.PRIVATE_APT);
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(source);
        var clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.ofHours(9)), ZoneOffset.UTC);
        var rules = new RuleSetCatalog();
        return new MemberEligibilityService(announcements, answers, rules, new EligibilityEvaluator(rules), clock);
    }

    @ParameterizedTest(name = "D0{index} 공고일 {0}, 등재일 {1} → 부양가족 {2}점")
    @CsvSource({
            "2027-11-24, 2026-11-25, 10, 52",
            "2027-11-24, 2026-11-24, 15, 57",
            "2027-11-25, 2026-11-25, 10, 52",
            "2027-11-25, 2024-11-26, 10, 52",
            "2027-11-25, 2024-11-25, 15, 57",
            "2027-11-25, 2024-11-24, 15, 57",
            "2027-11-25,           ,   ,   "
    })
    void scoresAdultChildAtRegistrationBoundaries(LocalDate date, LocalDate joinedOn,
                                                  Integer expectedDependents, Integer expectedTotal) {
        // 실제 동거 중인 만 31세 미혼 자녀로 계속 등재 기간 외의 인정 조건은 충족한다.
        var profile = familyWithMember(date, new HouseholdFacts(Relationship.LINEAL_DESCENDANT,
                LocalDate.of(1996, 1, 1), false, joinedOn, false, null, true, RegisteredWith.APPLICANT,
                true, true, OverseasStay.NO, null, false, null));
        var rules = dependentRulesOn(date);

        var result = ProfileScoreCalculator.calculate(profile, date, false, rules);

        assertFamilyScore(result, expectedDependents, expectedTotal);
        assertThat(ProfileScoreCalculator.missingInputs(profile, date, false, rules))
                .isEqualTo(result.missingItemCodes());
    }

    @ParameterizedTest(name = "공고일 {0}, 해외체류 초과 {1} → 부양가족 {2}점")
    @CsvSource({
            "2027-11-24, NO,  15, 57",
            "2027-11-24, YES, 15, 57",
            "2027-11-24,    , 15, 57",
            "2027-11-25, NO,  15, 57",
            "2027-11-25, YES, 10, 52",
            "2027-11-25,    ,   ,   "
    })
    void appliesOverseasStayLimitFromEffectiveDate(LocalDate date, OverseasStay stay,
                                                  Integer expectedDependents, Integer expectedTotal) {
        // Given: 두 공고일 모두 3년 이상 등재된 만 31세 미혼 자녀로 등재기간 변경의 영향을 배제한다.
        var profile = familyWithAdultChild(date, true, stay);

        // When: 06-2 별표 1 나목4 및 제1635호 부칙 제2조에 따라 모집공고일 기준 가점을 계산한다.
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 배우자만 인정하면 10점, 자녀까지 인정하면 15점이다. 미확정 시 무주택 32점과 통장 10점만 합산한다.
        assertFamilyScore(result, expectedDependents, expectedTotal);
        assertThat(ProfileScoreCalculator.missingInputs(profile, date, false, dependentRulesOn(date)))
                .isEqualTo(result.missingItemCodes());
    }

    @ParameterizedTest(name = "성인 자녀 실제 동거 {0} → 부양가족 {1}점, 총점 {2}점")
    @CsvSource({
            "true,  15, 57",
            "false, 10, 52",
            "    ,   ,   "
    })
    void distinguishesNonResidenceFromUnknownResidence(Boolean together, Integer expectedDependents,
                                                      Integer expectedTotal) {
        // Given: 동일 등본에 3년 이상 등재된 미혼 성인 자녀로, 별도 인정 예외 없이 실제 동거 여부만 다르다.
        var date = LocalDate.of(2027, 11, 25);
        var profile = familyWithAdultChild(date, together, OverseasStay.NO);

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 비동거가 확인되면 자녀만 제외하고, 동거 여부가 미확인이면 부양가족 항목만 보류한다.
        assertFamilyScore(result, expectedDependents, expectedTotal);
    }

    @ParameterizedTest(name = "분리세대 배우자 등본의 미혼 자녀, 실제 동거 {0} → 부양가족 {1}점")
    @CsvSource({
            "true,  15, 57",
            "false, 10, 52",
            "    ,   ,   "
    })
    void scoresUnmarriedChildOnSeparateSpouseRegister(Boolean together, Integer expectedDependents,
                                                     Integer expectedTotal) {
        // Given: 혼인 후 출생한 미혼 자녀가 신청자와 분리된 배우자의 등본에만 등재돼 있다.
        var date = LocalDate.of(2027, 11, 25);
        var family = marriedApplicant(date, LocalDate.of(1981, 1, 1), 1,
                LocalDate.of(2022, 11, 23), LocalDate.of(2024, 11, 23));
        var spouseFacts = new SpouseFacts(LocalDate.of(2013, 12, 19), false, false, false, null,
                false, null, LocalDate.of(1983, 5, 1), false, null, null, null);
        var spouse = new Spouse(spouseFacts, null, family.spouse().subscription());
        var birth = LocalDate.of(2015, 12, 19);
        var child = new HouseholdMember("child", new HouseholdFacts(Relationship.LINEAL_DESCENDANT,
                birth, false, birth, false, null, false, RegisteredWith.SPOUSE, together, true,
                OverseasStay.NO, null, false, null));
        var profile = new ProfileAnswersSnapshot(family.applyingWith(), family.maritalStatus(), family.applicant(),
                family.confirmationDates(), null, family.subscription(), spouse, List.of(child), List.of(), List.of());

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 배우자는 세대 분리와 관계없이 인정하고, 자녀는 실제 동거 여부에 따라 인정·제외·보류한다.
        assertFamilyScore(result, expectedDependents, expectedTotal);
    }

    @Test
    void defersHomeAndDependentPointsWhenChildDisposalDateIsUnknown() {
        // Given: 현재 무주택인 자녀가 과거에 주택을 소유했지만 처분일은 확인되지 않았다.
        var date = LocalDate.of(2027, 11, 25);
        var profile = familyWithMember(date, new HouseholdFacts(Relationship.LINEAL_DESCENDANT,
                LocalDate.of(1996, 1, 1), false, LocalDate.of(2023, 1, 1), true, null,
                true, RegisteredWith.APPLICANT, true, true, OverseasStay.NO, null, false, null));

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 통장 점수만 확정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-HOME", null), tuple("POINT-DEP", null), tuple("POINT-ACCOUNT", 10));
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isEqualTo(10);
        assertThat(result.missingItemCodes()).containsExactlyInAnyOrder("POINT-HOME", "POINT-DEP");
    }

    @Test
    void ignoresHomeOwnedByUnrelatedResident() {
        // Given: 같은 등본에서 실제로 함께 사는 동거인만 주택을 소유한다.
        var date = LocalDate.of(2027, 11, 25);
        var profile = familyWithMember(date, new HouseholdFacts(Relationship.OTHER,
                LocalDate.of(1996, 1, 1), true, LocalDate.of(2023, 1, 1), false, null,
                true, RegisteredWith.APPLICANT, true, true, OverseasStay.NO, null, false, null));

        // When
        var result = ProfileScoreCalculator.calculate(profile, date, false, dependentRulesOn(date));

        // Then: 무주택 32점을 유지하고 부양가족은 배우자만 인정한다.
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points).contains(tuple("POINT-HOME", 32));
        assertFamilyScore(result, 10, 52);
    }

    private static ProfileAnswersSnapshot familyWithAdultChild(LocalDate date, Boolean together, OverseasStay stay) {
        return familyWithMember(date, new HouseholdFacts(Relationship.LINEAL_DESCENDANT,
                LocalDate.of(1996, 1, 1), false, LocalDate.of(2023, 1, 1), false, null,
                true, RegisteredWith.APPLICANT, together, true, stay, null, false, null));
    }

    private static ProfileAnswersSnapshot familyWithMember(LocalDate date, HouseholdFacts facts) {
        var family = marriedApplicant(date, LocalDate.of(1967, 1, 1), 1,
                LocalDate.of(2022, 11, 23), LocalDate.of(2024, 11, 23));
        var member = new HouseholdMember("adult", facts);
        return new ProfileAnswersSnapshot(family.applyingWith(), family.maritalStatus(), family.applicant(),
                family.confirmationDates(), null, family.subscription(), family.spouse(), List.of(member), List.of(), List.of());
    }

    private static void assertFamilyScore(ProfileScore result, Integer expectedDependents, Integer expectedTotal) {
        assertThat(result.items()).extracting(ScoreItem::name, ScoreItem::points)
                .contains(tuple("POINT-DEP", expectedDependents));
        assertThat(result.totalPoints()).isEqualTo(expectedTotal);
        if (expectedTotal == null) {
            assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.PARTIAL);
            assertThat(result.partialConfirmedPoints()).isEqualTo(42);
            assertThat(result.missingItemCodes()).containsExactly("POINT-DEP");
        } else {
            assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.CONFIRMED);
            assertThat(result.partialConfirmedPoints()).isNull();
            assertThat(result.missingItemCodes()).isEmpty();
        }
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
        return applicantWithoutSpouse(today, birthDate, householdComplete, joinedOn, MaritalStatus.SINGLE);
    }

    private static ProfileAnswersSnapshot applicantWithoutSpouse(LocalDate today, LocalDate birthDate,
            Boolean householdComplete, LocalDate joinedOn, MaritalStatus status) {
        Applicant applicant = new Applicant(birthDate, true, false, false, null, false,
                1, 0, householdComplete, (short) 0, true, null, (short) 0, false, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        var dates = new ConfirmationDates(today, today, today, null, today, null, null);
        return new ProfileAnswersSnapshot(ApplyingWith.ALONE, status, applicant, dates,
                null, subscription(joinedOn), null, List.of(), List.of(), List.of());
    }

    private static ProfileAnswersSnapshot marriedApplicantWithChild(LocalDate today) {
        return marriedApplicant(today, LocalDate.of(1981, 12, 19), 1, LocalDate.of(2012, 12, 19), today.minusYears(2));
    }

    private static ProfileAnswersSnapshot marriedApplicant(LocalDate today, LocalDate birthDate,
                                                           int childCount, LocalDate accountJoinedOn,
                                                           LocalDate spouseJoinedOn) {
        return marriedApplicant(today, birthDate, childCount, accountJoinedOn, subscription(spouseJoinedOn));
    }

    private static ProfileAnswersSnapshot marriedApplicant(LocalDate today, LocalDate birthDate,
                                                           int childCount, LocalDate accountJoinedOn,
                                                           Subscription spouseAccount) {
        Applicant applicant = new Applicant(birthDate, true, false, false, null, false,
                2 + childCount, childCount, true, (short) 0, true, null, (short) 0, false, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        SpouseFacts spouseFacts = new SpouseFacts(LocalDate.of(2013, 12, 19), true, false, false, null,
                false, null, LocalDate.of(1983, 5, 1), false, null, null, null);
        Spouse spouse = new Spouse(spouseFacts, null, spouseAccount);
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
