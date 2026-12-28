package kr.co.mycheongyak.personalization.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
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
import java.util.Set;

/** 캘린더 요청의 날짜 범위와 인증을 검증합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class CalendarMvpController {
    private final CalendarMvpService service;
    private final AnalysisIdentityResolver identity;

    CalendarMvpController(CalendarMvpService service, AnalysisIdentityResolver identity) {
        this.service = service;
        this.identity = identity;
    }

    @GetMapping("/announcements/calendar")
    CalendarDays getCalendarSummary(@AuthenticationPrincipal AuthenticatedMember member,
                                    @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(defaultValue = "ALL") CalendarScope scope,
                                    HttpServletRequest request,
                                    @RequestParam(required = false) ScheduleType eventType) {
        var caller = calendarIdentity(member, cookie, scope);
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) >= 366) {
            throw ApiException.invalidRequest();
        }
        return service.calendar(caller, scope, from, to, regions(request, true), eventType);
    }

    @GetMapping("/announcements/calendar/{date}")
    CalendarEvents getCalendarDay(@AuthenticationPrincipal AuthenticatedMember member,
                                  @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                  @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                  @RequestParam(defaultValue = "ALL") CalendarScope scope,
                                  HttpServletRequest request,
                                  @RequestParam(required = false) ScheduleType eventType) {
        return service.calendarDay(calendarIdentity(member, cookie, scope), scope, date,
                regions(request, false), eventType);
    }

    private static List<Region> regions(HttpServletRequest request, boolean summary) {
        ApiInput.queryKeys(request, summary ? Set.of("from", "to", "scope", "region", "eventType")
                : Set.of("scope", "region", "eventType"), Set.of("region"));
        String[] values = ApiInput.queryValues(request, "region");
        if (values == null) {
            return null;
        }
        try {
            return Set.of(values).stream().map(Region::valueOf).toList();
        } catch (IllegalArgumentException ex) {
            throw ApiException.invalidRequest();
        }
    }

    private AnalysisIdentity calendarIdentity(AuthenticatedMember member, String cookie, CalendarScope scope) {
        if (scope == CalendarScope.FAVORITES && member == null) {
            throw ApiException.authenticationRequired();
        }
        return scope == CalendarScope.CANDIDATE ? identity.required(member, cookie) : identity.optional(member, cookie);
    }
}
