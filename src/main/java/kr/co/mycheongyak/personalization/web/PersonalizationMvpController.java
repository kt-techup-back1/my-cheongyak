package kr.co.mycheongyak.personalization.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.web.ContractJsonRequest;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentityResolver;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 맞춤 추천 요청의 조회 범위와 인증 요구를 확인한 뒤 조합 서비스로 전달합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.GUEST_ANALYSIS)
class PersonalizationMvpController {
    private final PersonalizationMvpService service;
    private final AnalysisIdentityResolver identity;
    private final ContractJsonRequest input;
    private final RequestRateLimiter limiter;

    PersonalizationMvpController(PersonalizationMvpService service, AnalysisIdentityResolver identity,
                                 ContractJsonRequest input, RequestRateLimiter limiter) {
        this.service = service;
        this.identity = identity;
        this.input = input;
        this.limiter = limiter;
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
        return limiter.runAnalysis(() -> service.search(caller, query));
    }

}
