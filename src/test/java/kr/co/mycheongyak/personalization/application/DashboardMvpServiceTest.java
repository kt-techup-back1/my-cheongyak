package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.personalization.application.CalendarMvpService.CalendarScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarDays;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvent;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvents;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScore;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScoreAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScoreStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DayCount;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Schedule;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.notice;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 대시보드 항목 조합입니다(FR-12, #194). 하위 조회는 대역입니다.
 * 실패하면 비회원에게 회원 정보가 보이거나, 한 조회의 장애가 0건·빈 목록으로 보일 수 있습니다.
 */
class DashboardMvpServiceTest {
    /** UTC 12-28 15:00은 KST 12-29 00:00입니다. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final AnalysisIdentity MEMBER = new AnalysisIdentity.Member(42);
    private static final AnalysisIdentity ANONYMOUS = new AnalysisIdentity.Anonymous();

    private final PersonalizationMvpService recommendations = mock(PersonalizationMvpService.class);
    private final CalendarMvpService calendar = mock(CalendarMvpService.class);
    private final MemberInterestService interests = mock(MemberInterestService.class);
    private final MemberNotificationService notifications = mock(MemberNotificationService.class);
    private final MemberEligibilityService eligibility = mock(MemberEligibilityService.class);
    private final ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
    private final AnnouncementQueryService announcements = mock(AnnouncementQueryService.class);
    private final DashboardMvpService service = new DashboardMvpService(recommendations, calendar, interests,
            notifications, eligibility, answers, announcements,
            Clock.fixed(Instant.parse("2026-12-28T15:00:00Z"), ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(answers.findMemberAnswers(42)).thenReturn(Optional.of(mock(ProfileAnswersSnapshot.class)));
        when(recommendations.countCandidates(any()))
                .thenReturn(new RecommendationSearch.CandidateCounts(3, 2));
        when(eligibility.profileScore(any())).thenReturn(score(ScoreResultStatus.AVAILABLE, 40));
        when(notifications.countUnreadNewMatches(42)).thenReturn(4L);
        when(interests.findBookmarkedAnnouncementIds(42)).thenReturn(List.of(1L, 2L));
        when(calendar.calendar(any(), any(), any(), any(), isNull(), isNull()))
                .thenReturn(new CalendarDays(List.of()));
    }

    @Test
    void memberDashboardCombinesEachSection() {
        var values = service.dashboard(MEMBER);

        assertThat(values.unavailableSections()).isEmpty();
        assertThat(values.candidateCount()).isEqualTo(3);
        assertThat(values.projectedCandidateCount()).isEqualTo(2);
        assertThat(values.newMatchCount()).isEqualTo(4);
        assertThat(values.interestCount()).isEqualTo(2);
        assertThat(values.profileComplete()).isTrue();
        assertThat(values.upcomingEvents()).isEmpty();
        assertThat(values.closingSoon()).isEmpty();
    }

    @Test
    void scorePassesThroughProfileScoreIncludingAssumedGroups() {
        var result = service.dashboard(MEMBER).score();

        assertThat(result).isEqualTo(new DashboardScore(DashboardScoreStatus.AVAILABLE, 40,
                List.of(DashboardScoreAssumedCurrentStateGroupItem.HOUSEHOLD,
                        DashboardScoreAssumedCurrentStateGroupItem.SUBSCRIPTION),
                PersonalizationMvpContract.DashboardScoreScoreCompleteness.PARTIAL, 30, List.of("HOUSING"),
                List.of(new PersonalizationMvpContract.DashboardScoreItem("부양가족", 10, "이유")), "v1", TODAY));
    }

    @Test
    void missingRequiredInputIsNeedsReviewWithoutZeroPoints() {
        when(eligibility.profileScore(MEMBER)).thenReturn(score(ScoreResultStatus.NEEDS_REVIEW, null));

        var values = service.dashboard(MEMBER);

        assertThat(values.score().status()).isEqualTo(DashboardScoreStatus.NEEDS_REVIEW);
        assertThat(values.score().totalPoints()).isNull();
        assertThat(values.score().missingItemCodes()).containsExactly("HOUSING");
        assertThat(values.profileComplete()).isFalse();
    }

    @Test
    void anonymousNeverCallsMemberServices() {
        var values = service.dashboard(ANONYMOUS);

        // 입력 없음과 비회원의 null·0은 조회 실패가 아닙니다.
        assertThat(values.unavailableSections()).isEmpty();
        assertThat(values.candidateCount()).isZero();
        assertThat(values.projectedCandidateCount()).isNull();
        assertThat(values.score()).isNull();
        assertThat(values.profileComplete()).isFalse();
        assertThat(values.newMatchCount()).isZero();
        assertThat(values.interestCount()).isNull();
        verifyNoInteractions(interests, notifications, answers, eligibility, recommendations);
        verify(calendar).calendar(ANONYMOUS, CalendarScope.ALL, TODAY, TODAY.plusDays(30), null, null);
    }

    @Test
    void guestIsAnalyzedWithoutMemberData() {
        var guest = new AnalysisIdentity.Guest(mock(GuestAnswers.class));

        var values = service.dashboard(guest);

        assertThat(values.unavailableSections()).isEmpty();

        assertThat(values.candidateCount()).isEqualTo(3);
        assertThat(values.score()).isNotNull();
        assertThat(values.newMatchCount()).isZero();
        assertThat(values.interestCount()).isNull();
        verifyNoInteractions(interests, notifications, answers);
    }

    @Test
    void memberWithoutProfileHasNoAnalysisButKeepsMemberData() {
        when(answers.findMemberAnswers(42)).thenReturn(Optional.empty());

        var values = service.dashboard(MEMBER);

        assertThat(values.unavailableSections()).isEmpty();
        assertThat(values.candidateCount()).isZero();
        assertThat(values.projectedCandidateCount()).isNull();
        assertThat(values.score()).isNull();
        assertThat(values.profileComplete()).isFalse();
        assertThat(values.newMatchCount()).isEqualTo(4);
        assertThat(values.interestCount()).isEqualTo(2);
        verifyNoInteractions(recommendations, eligibility);
    }

    @Test
    void failedSectionsAreNullAndOthersRemain() {
        when(recommendations.countCandidates(MEMBER)).thenThrow(new QueryTimeoutException("timeout"));
        when(notifications.countUnreadNewMatches(42))
                .thenThrow(new CannotCreateTransactionException("pool"));
        when(calendar.calendar(any(), any(), any(), any(), isNull(), isNull()))
                .thenThrow(ApiException.notImplemented());

        var values = service.dashboard(MEMBER);

        assertThat(values.unavailableSections()).containsExactly(DashboardUnavailableSection.CANDIDATE_COUNT,
                DashboardUnavailableSection.PROJECTED_CANDIDATE_COUNT, DashboardUnavailableSection.NEW_MATCH_COUNT,
                DashboardUnavailableSection.UPCOMING_EVENTS);
        assertThat(values.candidateCount()).isNull();
        assertThat(values.projectedCandidateCount()).isNull();
        assertThat(values.newMatchCount()).isNull();
        assertThat(values.upcomingEvents()).isNull();
        assertThat(values.score()).isNotNull();
        assertThat(values.interestCount()).isEqualTo(2);
        assertThat(values.closingSoon()).isEmpty();
    }

    @Test
    void everyOtherSectionCanFailOnItsOwn() {
        when(eligibility.profileScore(MEMBER)).thenThrow(ApiException.dependencyUnavailable());
        when(interests.findBookmarkedAnnouncementIds(42)).thenThrow(new QueryTimeoutException("timeout"));
        when(announcements.findOfficialSchedules(any(), any())).thenThrow(new QueryTimeoutException("timeout"));

        var values = service.dashboard(MEMBER);

        assertThat(values.unavailableSections()).containsExactly(DashboardUnavailableSection.SCORE,
                DashboardUnavailableSection.CLOSING_SOON, DashboardUnavailableSection.INTEREST_COUNT,
                DashboardUnavailableSection.PROFILE_COMPLETE);
        assertThat(values.score()).isNull();
        assertThat(values.profileComplete()).isNull();
        assertThat(values.interestCount()).isNull();
        assertThat(values.closingSoon()).isNull();
        assertThat(values.candidateCount()).isEqualTo(3);
    }

    static Stream<RuntimeException> errorsThatMustNotBeHidden() {
        return Stream.of(ApiException.authenticationRequired(), ApiException.accessDenied(),
                new IllegalStateException("bug"), new NullPointerException(),
                new InvalidDataAccessResourceUsageException("bad sql"));
    }

    @ParameterizedTest
    @MethodSource("errorsThatMustNotBeHidden")
    void authorizationAndProgrammingErrorsPropagate(RuntimeException error) {
        when(interests.findBookmarkedAnnouncementIds(42)).thenThrow(error);

        assertThatThrownBy(() -> service.dashboard(MEMBER)).isSameAs(error);
    }

    @Test
    void upcomingEventsFollowDateOrderUpToFiveFromMemberFavorites() {
        var first = TODAY.plusDays(1);
        var second = TODAY.plusDays(9);
        when(calendar.calendar(MEMBER, CalendarScope.FAVORITES, TODAY, TODAY.plusDays(30), null, null))
                .thenReturn(new CalendarDays(List.of(new DayCount(second, 4), new DayCount(first, 3),
                        new DayCount(TODAY.plusDays(2), 0))));
        when(calendar.calendarDay(MEMBER, CalendarScope.FAVORITES, first, null, null))
                .thenReturn(new CalendarEvents(List.of(event(1, first, second), event(2, first, second),
                        event(3, first, second))));
        when(calendar.calendarDay(MEMBER, CalendarScope.FAVORITES, second, null, null))
                .thenReturn(new CalendarEvents(List.of(event(1, first, second), event(2, first, second),
                        event(3, first, second), event(4, second, second), event(5, second, second),
                        event(6, second, second))));

        var result = service.dashboard(MEMBER).upcomingEvents();

        assertThat(result).extracting(event -> event.schedule().id()).containsExactly("1", "2", "3", "4", "5");
    }

    @Test
    void closingSoonListsNearestReceiptDeadlinesWithinSevenDays() {
        var rows = new ArrayList<OfficialSchedule>();
        // 공고 1~6은 오늘부터 6~1일 뒤 마감, 7은 8일 뒤, 8은 발표 일정
        IntStream.rangeClosed(1, 6).forEach(id -> rows.add(row(id, id % 2 == 0 ? "PRIORITY_1_RECEIPT" : "RECEIPT",
                TODAY.plusDays(7 - id))));
        rows.add(row(7, "RECEIPT", TODAY.plusDays(8)));
        rows.add(row(8, "WINNER", TODAY.plusDays(1)));
        when(announcements.findOfficialSchedules(TODAY, TODAY.plusDays(7))).thenReturn(rows);
        when(announcements.findActiveCandidatesByIds(anyCollection())).thenReturn(IntStream.rangeClosed(1, 6)
                .mapToObj(id -> notice(id).title("공고" + id).build()).toList());

        var result = service.dashboard(ANONYMOUS).closingSoon();

        assertThat(result).extracting(PersonalizationMvpContract.AnnouncementSummary::id)
                .containsExactly("6", "5", "4", "3", "2");
    }

    private static OfficialSchedule row(long id, String type, LocalDate endsOn) {
        return new OfficialSchedule(id, "공고" + id, id * 10, null, type, endsOn.minusDays(2), endsOn, null, "SEOUL");
    }

    private static CalendarEvent event(int id, LocalDate startsOn, LocalDate endsOn) {
        return new CalendarEvent("1", "공고", new Schedule(Integer.toString(id), null, ScheduleType.RECEIPT,
                startsOn, endsOn, null));
    }

    private static ProfileScore score(ScoreResultStatus status, Integer total) {
        return new ProfileScore(status, total,
                List.of(ScoreResultAssumedCurrentStateGroupItem.HOUSEHOLD,
                        ScoreResultAssumedCurrentStateGroupItem.SUBSCRIPTION),
                ScoreResultScoreCompleteness.PARTIAL, 30, List.of("HOUSING"),
                List.of(new ScoreItem("부양가족", 10, "이유")), "v1", TODAY);
    }
}
