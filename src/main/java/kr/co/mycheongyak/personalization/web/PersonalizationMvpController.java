package kr.co.mycheongyak.personalization.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.web.ContractJsonRequest;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentityResolver;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarDays;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvents;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpService.CalendarScope;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** 요청의 조회 범위와 인증 요구를 확인한 뒤 조합 서비스로 전달합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class PersonalizationMvpController {
    private final PersonalizationMvpService service;
    private final AnalysisIdentityResolver identity;
    private final ContractJsonRequest input;

    PersonalizationMvpController(PersonalizationMvpService service, AnalysisIdentityResolver identity,
                                 ContractJsonRequest input) {
        this.service = service;
        this.identity = identity;
        this.input = input;
    }

    @GetMapping("/announcements/calendar")
    CalendarDays getCalendarSummary(@AuthenticationPrincipal AuthenticatedMember member,
                                    @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(defaultValue = "ALL") CalendarScope scope,
                                    @RequestParam(required = false) ScheduleType eventType) {
        var caller = calendarIdentity(member, cookie, scope);
        if (to.isBefore(from)) {
            throw ApiException.invalidRequest();
        }
        return service.calendar(caller, scope, from, to, eventType);
    }

    @GetMapping("/announcements/calendar/{date}")
    CalendarEvents getCalendarDay(@AuthenticationPrincipal AuthenticatedMember member,
                                  @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                  @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                  @RequestParam(defaultValue = "ALL") CalendarScope scope,
                                  @RequestParam(required = false) ScheduleType eventType) {
        return service.calendarDay(calendarIdentity(member, cookie, scope), scope, date, eventType);
    }

    @PostMapping("/recommendations")
    DiscoveryPage searchRecommendations(@AuthenticationPrincipal AuthenticatedMember member,
                                        @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                                        HttpServletRequest request) {
        var caller = identity.required(member, cookie);
        var query = input.read(request, DiscoveryQuery.class);
        if (query.bounds() != null) {
            var bounds = query.bounds();
            ApiInput.bounds(bounds.west(), bounds.south(), bounds.east(), bounds.north());
        }
        if (query.minExclusiveAreaM2() != null && query.maxExclusiveAreaM2() != null
                && query.minExclusiveAreaM2().compareTo(query.maxExclusiveAreaM2()) > 0) {
            throw ApiException.invalidRequest();
        }
        return service.search(caller, query);
    }

    @GetMapping("/dashboard")
    Dashboard getDashboard(@AuthenticationPrincipal AuthenticatedMember member,
                           @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie) {
        return service.dashboard(identity.optional(member, cookie));
    }

    private AnalysisIdentity calendarIdentity(AuthenticatedMember member, String cookie, CalendarScope scope) {
        if (scope == CalendarScope.FAVORITES && member == null) {
            throw ApiException.authenticationRequired();
        }
        return scope == CalendarScope.CANDIDATE ? identity.required(member, cookie) : identity.optional(member, cookie);
    }
}
