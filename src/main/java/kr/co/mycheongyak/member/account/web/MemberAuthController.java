package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.web.SecureCookie;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.member.account.application.KakaoLoginService;
import kr.co.mycheongyak.member.account.application.KakaoLoginService.KakaoMode;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Duration;

/** 계정과 OAuth 요청의 구조·필수값을 검사하고, 응답 상태·쿠키·리다이렉트를 적용합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class MemberAuthController {
    /** 화면 주소는 이 고정 값뿐이며 요청 값으로 바꾸지 않습니다(오픈 리다이렉트 방지). 코드 값은 OpenAPI가 기준입니다. */
    private static final String SIGNED_IN = "/account?kakao=signed-in";
    private static final String SIGNUP_REQUIRED = "/signup?kakao=signup-required";
    private static final String LINK_REQUIRED = "/account?kakao=link-required";
    private static final String FAILED = "/account?kakao=failed";

    private final MemberAuthService accounts;
    private final KakaoLoginService kakao;
    private final AuthHttp http;
    private final RequestRateLimiter limiter;
    private final String origin;

    MemberAuthController(MemberAuthService accounts, KakaoLoginService kakao, AuthHttp http,
                         RequestRateLimiter limiter, @Value("${my-cheongyak.origin:}") String origin) {
        this.accounts = accounts;
        this.kakao = kakao;
        this.origin = origin;
        this.http = http;
        this.limiter = limiter;
    }

    @GetMapping("/auth/kakao")
    ResponseEntity<Void> startKakaoLogin(@RequestParam(defaultValue = "LOGIN") KakaoMode mode,
                                         @RequestParam(required = false) String notifyInApp,
                                         @RequestParam(required = false) String notifyEmail) {
        if ((mode == KakaoMode.SIGNUP && (notifyInApp == null || notifyEmail == null))
                || (mode == KakaoMode.LOGIN && (notifyInApp != null || notifyEmail != null))) {
            throw ApiException.invalidRequest();
        }
        var started = kakao.start(mode,
                notifyInApp == null ? null : ApiInput.queryBoolean(notifyInApp),
                notifyEmail == null ? null : ApiInput.queryBoolean(notifyEmail));
        return redirect(started.authorizationUrl(),
                transactionCookie(started.binding(), KakaoLoginService.TRANSACTION_LIFETIME));
    }

    @GetMapping("/auth/kakao/callback")
    ResponseEntity<Void> completeKakaoLogin(@RequestParam(required = false) String code,
                                            @RequestParam(required = false) String state,
                                            @RequestParam(required = false) String error,
                                            @CookieValue(name = KakaoLoginService.TRANSACTION_COOKIE,
                                                required = false) String cookie) {
        requireKakaoBinding(cookie);
        if (state == null || state.isBlank()) {
            throw ApiException.accessDenied();
        }
        if ((code == null || code.isBlank()) == (error == null || error.isBlank())) {
            throw ApiException.invalidRequest();
        }
        return switch (kakao.complete(code, state, error, cookie)) {
            case KakaoLoginService.SignedIn signedIn -> redirect(screen(SIGNED_IN),
                    AuthHttp.refreshCookie(signedIn.session().refresh(), signedIn.session().refreshLifetime()),
                    transactionCookie("", Duration.ZERO));
            case KakaoLoginService.Pending.SIGNUP_REQUIRED -> redirect(screen(SIGNUP_REQUIRED),
                    transactionCookie("", Duration.ZERO));
            // 연결 대기는 지금부터 다시 10분이므로 쿠키도 같은 값으로 연장합니다.
            case KakaoLoginService.Pending.LINK_REQUIRED -> redirect(screen(LINK_REQUIRED),
                    transactionCookie(cookie, KakaoLoginService.TRANSACTION_LIFETIME));
            case KakaoLoginService.Pending.FAILED -> redirect(screen(FAILED), transactionCookie("", Duration.ZERO));
        };
    }

    @PostMapping("/auth/kakao/link")
    ResponseEntity<Void> completeKakaoLink(
                           @AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request,
                           @CookieValue(name = KakaoLoginService.TRANSACTION_COOKIE, required = false) String cookie) {
        requireKakaoBinding(cookie);
        http.body("KakaoLinkConfirmation", request);
        limiter.requireIdentity("account", member.memberId());
        kakao.link(member.memberId(), member.sessionId(), cookie);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, transactionCookie("", Duration.ZERO))
                .build();
    }

    @DeleteMapping("/members/me")
    ResponseEntity<Void> withdrawMember(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request) {
        http.body("WithdrawalConfirmation", request);
        accounts.withdraw(member.memberId(), member.sessionId());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, AuthHttp.refreshCookie("", Duration.ZERO))
                .build();
    }

    private static void requireKakaoBinding(String cookie) {
        if (cookie == null || cookie.isBlank()) {
            throw ApiException.accessDenied();
        }
    }

    private URI screen(String path) {
        return URI.create(origin + path);
    }

    private static ResponseEntity<Void> redirect(URI location, String... cookies) {
        return ResponseEntity.status(HttpStatus.FOUND).location(location)
                .header(HttpHeaders.SET_COOKIE, cookies).build();
    }

    /** 카카오 콜백과 연결 완료에만 실리도록 경로를 좁힙니다. */
    private static String transactionCookie(String value, Duration lifetime) {
        return SecureCookie.header(KakaoLoginService.TRANSACTION_COOKIE, value, "/api/v1/auth/kakao", lifetime);
    }
}
