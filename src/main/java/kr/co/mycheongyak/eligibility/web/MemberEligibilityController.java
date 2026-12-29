package kr.co.mycheongyak.eligibility.web;

import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentityResolver;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 회원 또는 유효한 초안으로 자격 집계와 가점 분석을 요청합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.GUEST_ANALYSIS)
class MemberEligibilityController {
    private final AnalysisIdentityResolver identity;
    private final MemberEligibilityService service;
    private final RequestRateLimiter limiter;

    MemberEligibilityController(AnalysisIdentityResolver identity, MemberEligibilityService service,
                                RequestRateLimiter limiter) {
        this.identity = identity;
        this.service = service;
        this.limiter = limiter;
    }

    @PostMapping("/eligibility/summary")
    AnalysisCounts summarizeEligibility(@AuthenticationPrincipal AuthenticatedMember member,
                                        @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie) {
        var caller = identity.required(member, cookie);
        return limiter.runAnalysis(() -> service.summarize(caller));
    }

    @PostMapping("/announcements/{announcementId}/supplies/{supplyId}/score")
    ScoreResult analyzeScore(@AuthenticationPrincipal AuthenticatedMember member,
                             @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                             @PathVariable String announcementId, @PathVariable String supplyId) {
        var caller = identity.required(member, cookie);
        return service.score(caller, ApiInput.id(announcementId), ApiInput.id(supplyId));
    }
}
