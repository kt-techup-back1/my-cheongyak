package kr.co.mycheongyak.personalization.web;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentityResolver;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarDays;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvents;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Region;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import kr.co.mycheongyak.personalization.application.CalendarMvpService;
import kr.co.mycheongyak.personalization.application.CalendarMvpService.CalendarScope;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

/** 캘린더 요청의 날짜 범위와 인증을 검증합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class CalendarMvpController {
    private final CalendarMvpService service;
    private final AnalysisIdentityResolver identity;
    private final RequestRateLimiter limiter;

    CalendarMvpController(CalendarMvpService service, AnalysisIdentityResolver identity, RequestRateLimiter limiter) {
        this.service = service;
        this.identity = identity;
        this.limiter = limiter;
    }

    @GetMapping("/announcements/calendar")
    CalendarDays getCalendarSummary(@AuthenticationPrincipal AuthenticatedMember member,
                                    @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(defaultValue = "ALL") CalendarScope scope,
                                    @RequestParam(required = false) List<Region> region,
                                    @RequestParam(required = false) ScheduleType eventType) {
        var caller = calendarIdentity(member, cookie, scope);
        validateYear(from);
        validateYear(to);
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) >= 366) {
            throw ApiException.invalidRequest();
        }
        return run(scope, () -> service.calendar(caller, scope, from, to, region, eventType));
    }

    @GetMapping("/announcements/calendar/{date}")
    CalendarEvents getCalendarDay(@AuthenticationPrincipal AuthenticatedMember member,
                                  @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                  @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                  @RequestParam(defaultValue = "ALL") CalendarScope scope,
                                  @RequestParam(required = false) List<Region> region,
                                  @RequestParam(required = false) ScheduleType eventType) {
        var caller = calendarIdentity(member, cookie, scope);
        validateYear(date);
        return run(scope, () -> service.calendarDay(caller, scope, date, region, eventType));
    }

    private static void validateYear(LocalDate date) {
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw ApiException.invalidRequest();
        }
    }

    private <T> T run(CalendarScope scope, Supplier<T> work) {
        return scope == CalendarScope.CANDIDATE ? limiter.runAnalysis(work) : work.get();
    }

    private AnalysisIdentity calendarIdentity(AuthenticatedMember member, String cookie, CalendarScope scope) {
        if (scope == CalendarScope.FAVORITES && member == null) {
            throw ApiException.authenticationRequired();
        }
        return scope == CalendarScope.CANDIDATE ? identity.required(member, cookie) : identity.optional(member, cookie);
    }
}
