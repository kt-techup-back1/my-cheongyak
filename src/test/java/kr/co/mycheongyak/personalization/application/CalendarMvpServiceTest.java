package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.personalization.application.CalendarMvpService.CalendarScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Region;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 공식 일정의 지역·날짜·개인 범위 필터가 월간/일간 응답에 동일하게 적용되는지 확인합니다. */
class CalendarMvpServiceTest {
    private final AnnouncementQueryService announcements = mock(AnnouncementQueryService.class);
    private final MemberProfileService profiles = mock(MemberProfileService.class);
    private final MemberInterestService interests = mock(MemberInterestService.class);
    private final PersonalizationMvpService recommendations = mock(PersonalizationMvpService.class);
    private CalendarMvpService service;

    @BeforeEach
    void setup() {
        service = new CalendarMvpService(announcements, profiles, interests, recommendations);
    }

    @Test
    void calendarMonthAndDayUseSameOfficialEvents() {
        // Given: 윤일을 포함하는 접수 기간과, 별도로 시작하는 당첨자 발표 일정.
        var start = LocalDate.of(2028, 2, 28);
        when(announcements.findOfficialSchedules(any(), any())).thenReturn(List.of(
                new OfficialSchedule(10, "서울 접수", 100, 11L, "RECEIPT", start,
                        LocalDate.of(2028, 3, 1), null, "SEOUL"),
                new OfficialSchedule(10, "서울 발표", 101, null, "WINNER",
                        LocalDate.of(2028, 2, 29), null, null, "SEOUL"),
                new OfficialSchedule(20, "경기 접수", 200, null, "RECEIPT",
                        LocalDate.of(2028, 2, 29), null, null, "GYEONGGI")));
        // When: 같은 지역과 날짜 범위로 월간 건수와 상세 일정 조회.
        var identity = new AnalysisIdentity.Anonymous();
        var summary = service.calendar(identity, CalendarScope.ALL, start,
                LocalDate.of(2028, 3, 1), List.of(Region.SEOUL), null);
        var day = service.calendarDay(identity, CalendarScope.ALL,
                LocalDate.of(2028, 2, 29), List.of(Region.SEOUL), null);
        // Then: 윤일에는 접수와 발표가 별개 일정으로 집계됩니다.
        assertThat(summary.days()).extracting(row -> row.count()).containsExactly(1, 2, 1);
        assertThat(day.items()).hasSize(2);
        assertThat(day.items()).extracting(row -> row.schedule().id()).containsExactly("100", "101");
    }

    @Test
    void savedPreferenceIsDefaultButExplicitRegionOverridesIt() {
        // Given: 회원은 서울을 선호하지만 경기 일정도 존재합니다.
        var member = new AnalysisIdentity.Member(33);
        when(profiles.readPreferences(33)).thenReturn(
                new MemberProfileService.Preferences(List.of("SEOUL"), List.of(), List.of()));
        when(announcements.findOfficialSchedules(any(), any())).thenReturn(List.of(
                new OfficialSchedule(10, "서울", 100, null, "WINNER",
                        LocalDate.of(2028, 2, 29), null, null, "SEOUL"),
                new OfficialSchedule(20, "경기", 200, null, "WINNER",
                        LocalDate.of(2028, 2, 29), null, null, "GYEONGGI")));
        // When/Then: 생략하면 서울, 직접 지정하면 경기만 보여 줍니다.
        var day = LocalDate.of(2028, 2, 29);
        assertThat(service.calendarDay(member, CalendarScope.ALL, day, null, null).items())
                .extracting(row -> row.announcementId()).containsExactly("10");
        assertThat(service.calendarDay(member, CalendarScope.ALL, day, List.of(Region.GYEONGGI), null).items())
                .extracting(row -> row.announcementId()).containsExactly("20");
        verify(profiles).readPreferences(33);
    }

    @Test
    void favoritesAreMemberScopedAndGuestCannotRequestThem() {
        // Given: 회원 33은 서울 공고 10만 즐겨찾기했습니다.
        when(interests.findBookmarkedAnnouncementIds(33)).thenReturn(List.of(10L));
        when(announcements.findOfficialSchedules(any(), any())).thenReturn(List.of(
                new OfficialSchedule(10, "관심", 100, null, "RECEIPT",
                        LocalDate.of(2028, 2, 29), null, null, "SEOUL"),
                new OfficialSchedule(20, "비관심", 200, null, "RECEIPT",
                        LocalDate.of(2028, 2, 29), null, null, "SEOUL")));
        var date = LocalDate.of(2028, 2, 29);
        // When/Then: 로그인한 본인 공고만 보이고 비회원은 401입니다.
        assertThat(service.calendarDay(new AnalysisIdentity.Member(33), CalendarScope.FAVORITES,
                date, List.of(Region.SEOUL), null).items()).hasSize(1);
        assertThatThrownBy(() -> service.calendarDay(new AnalysisIdentity.Anonymous(),
                CalendarScope.FAVORITES, date, null, null))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(401));
    }

    @Test
    void candidateUsesOnlyDistinctMatchingNoticeIdsOnce() {
        var day = LocalDate.of(2028, 2, 29);
        var caller = new AnalysisIdentity.Member(33);
        when(announcements.findOfficialSchedules(day, day)).thenReturn(List.of(
                new OfficialSchedule(1, "서울", 10, null, "RECEIPT", day, null, null, "SEOUL"),
                new OfficialSchedule(1, "서울", 11, 2L, "RECEIPT", day, null, null, "SEOUL"),
                new OfficialSchedule(2, "경기", 12, null, "RECEIPT", day, null, null, "GYEONGGI"),
                new OfficialSchedule(3, "발표", 13, null, "WINNER", day, null, null, "SEOUL"),
                new OfficialSchedule(4, "미충족", 14, null, "RECEIPT", day, null, null, "SEOUL")));
        var ids = Set.of(1L, 4L);
        when(recommendations.findCandidateAnnouncementIds(caller, ids)).thenReturn(Set.of(1L));

        var events = service.calendarDay(caller, CalendarScope.CANDIDATE, day,
                List.of(Region.SEOUL), ScheduleType.RECEIPT);

        assertThat(events.items()).extracting(item -> item.schedule().id()).containsExactly("10", "11");
        verify(announcements).findOfficialSchedules(day, day);
        verify(recommendations).findCandidateAnnouncementIds(caller, ids);
        org.mockito.Mockito.verifyNoMoreInteractions(recommendations);
    }

    @Test
    void omittedScopeUsesAllWithoutRecommendation() {
        var day = LocalDate.of(2028, 2, 29);
        when(announcements.findOfficialSchedules(day, day)).thenReturn(List.of(
                new OfficialSchedule(1, "서울", 10, null, "WINNER", day, null, null, "SEOUL")));
        assertThat(service.calendarDay(new AnalysisIdentity.Anonymous(), null, day, null, null).items()).hasSize(1);
        org.mockito.Mockito.verifyNoInteractions(recommendations);
    }
}
