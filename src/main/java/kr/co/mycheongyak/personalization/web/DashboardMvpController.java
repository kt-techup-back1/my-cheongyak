package kr.co.mycheongyak.personalization.web;

import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentityResolver;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.personalization.application.DashboardMvpService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인이 선택인 대시보드 요청의 호출자를 확인해 대시보드 서비스로 전달합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class DashboardMvpController {
    private final DashboardMvpService service;
    private final AnalysisIdentityResolver identity;

    DashboardMvpController(DashboardMvpService service, AnalysisIdentityResolver identity) {
        this.service = service;
        this.identity = identity;
    }

    @GetMapping("/dashboard")
    Dashboard getDashboard(@AuthenticationPrincipal AuthenticatedMember member,
                           @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie) {
        return service.dashboard(identity.optional(member, cookie));
    }
}
