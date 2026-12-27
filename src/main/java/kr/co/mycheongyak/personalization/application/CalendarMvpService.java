package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarDays;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvent;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvents;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DayCount;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Region;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Schedule;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleArea;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 공식 공고 일정 한 집합을 월 요약과 일별 상세로 변환하는 캘린더 서비스입니다. */
@Service
public class CalendarMvpService {
    private final AnnouncementQueryService announcements;
    private final MemberProfileService profiles;
    private final MemberInterestService interests;
    private final PersonalizationMvpService recommendations;

    CalendarMvpService(AnnouncementQueryService announcements, MemberProfileService profiles,
                       MemberInterestService interests, PersonalizationMvpService recommendations) {
        this.announcements = announcements;
        this.profiles = profiles;
        this.interests = interests;
        this.recommendations = recommendations;
    }

    public CalendarDays calendar(AnalysisIdentity identity, CalendarScope scope, LocalDate from, LocalDate to,
                                 List<Region> regions, ScheduleType eventType) {
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) >= 366) {
            throw ApiException.invalidRequest();
        }
        var schedules = schedules(identity, scope, from, to, regions, eventType);
        return new CalendarDays(from.datesUntil(to.plusDays(1))
                .map(day -> new DayCount(day, (int) schedules.stream()
                        .filter(row -> overlaps(row, day)).count()))
                .toList());
    }

    public CalendarEvents calendarDay(AnalysisIdentity identity, CalendarScope scope, LocalDate day,
                                      List<Region> regions, ScheduleType eventType) {
        return new CalendarEvents(schedules(identity, scope, day, day, regions, eventType).stream()
                .filter(row -> overlaps(row, day))
                .map(CalendarMvpService::event)
                .toList());
    }

    private List<OfficialSchedule> schedules(AnalysisIdentity identity, CalendarScope scope,
                                             LocalDate from, LocalDate to, List<Region> regions,
                                             ScheduleType eventType) {
        Set<String> selected = effectiveRegions(identity, regions);
        // 정정 대체본과 비활성 공고는 공고 도메인의 공개 조회에서 제외합니다.
        var official = announcements.findOfficialSchedules(from, to);
        Set<Long> allowed = scopeIds(identity, scope);
        if (allowed != null && allowed.isEmpty()) {
            return List.of();
        }
        return official.stream()
                .filter(row -> selected.isEmpty() || selected.contains(row.region()))
                .filter(row -> eventType == null || eventType.name().equals(row.eventType()))
                .filter(row -> allowed == null || allowed.contains(row.announcementId()))
                .toList();
    }

    private Set<String> effectiveRegions(AnalysisIdentity identity, List<Region> regions) {
        if (regions != null) {
            return regions.stream().map(Enum::name).collect(java.util.stream.Collectors.toSet());
        }
        if (identity instanceof AnalysisIdentity.Member member) {
            return new HashSet<>(profiles.readPreferences(member.memberId()).preferredRegions());
        }
        return Set.of();
    }

    private Set<Long> scopeIds(AnalysisIdentity identity, CalendarScope scope) {
        if (scope == CalendarScope.ALL) {
            return null;
        }
        if (scope == CalendarScope.FAVORITES) {
            if (!(identity instanceof AnalysisIdentity.Member member)) {
                throw ApiException.authenticationRequired();
            }
            return new HashSet<>(interests.findBookmarkedAnnouncementIds(member.memberId()));
        }
        // 추천은 기존 검색 계약을 재사용하며 일정 자체는 공식 공고 조회에서 가져옵니다.
        var first = recommendations.search(identity, candidateQuery(0));
        var ids = new HashSet<Long>();
        int pages = (int) (((long) first.totalElements() + 49) / 50);
        for (int page = 0; page < pages; page++) {
            var found = page == 0 ? first : recommendations.search(identity, candidateQuery(page));
            for (var item : found.items()) {
                ids.add(Long.parseLong(item.id()));
            }
        }
        return ids;
    }

    private static DiscoveryQuery candidateQuery(int page) {
        return new DiscoveryQuery(DiscoveryScope.CANDIDATE, null, null, null, null, null,
                null, null, null, null, null, null, page, 50);
    }

    private static boolean overlaps(OfficialSchedule row, LocalDate day) {
        return !row.startsOn().isAfter(day)
                && !(row.endsOn() == null ? row.startsOn() : row.endsOn()).isBefore(day);
    }

    private static CalendarEvent event(OfficialSchedule row) {
        return new CalendarEvent(Long.toString(row.announcementId()), row.title(),
                new Schedule(Long.toString(row.scheduleId()),
                        row.supplyId() == null ? null : Long.toString(row.supplyId()),
                        ScheduleType.valueOf(row.eventType()), row.startsOn(), row.endsOn(),
                        row.area() == null ? null : ScheduleArea.valueOf(row.area())));
    }

    public enum CalendarScope {
        ALL, CANDIDATE, FAVORITES
    }
}
