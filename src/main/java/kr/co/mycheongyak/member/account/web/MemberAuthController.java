package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessSession;
import kr.co.mycheongyak.member.account.application.MemberAuthService.KakaoMode;
import kr.co.mycheongyak.member.account.application.MemberAuthService.KakaoRedirect;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** 계정과 OAuth 요청의 구조·필수값을 검사하고, 응답 상태·쿠키·리다이렉트를 적용합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class MemberAuthController {
    private final MemberAuthService accounts;
    private final AuthHttp http;
    private final RequestRateLimiter limiter;

    MemberAuthController(MemberAuthService accounts, AuthHttp http, RequestRateLimiter limiter) {
        this.accounts = accounts;
        this.http = http;
        this.limiter = limiter;
    }

    @PostMapping("/auth/reissue")
    ResponseEntity<?> reissue(@CookieValue(name = MemberAuthService.REFRESH_COOKIE, required = false) String refresh) {
        return switch (accounts.reissue(refresh)) {
            case AccessSession session -> AuthHttp.token(session);
            case MemberAuthService.ReissueResult.Rejected.KEEP_COOKIE -> throw ApiException.authenticationRequired();
            case MemberAuthService.ReissueResult.Rejected.EXPIRE_COOKIE -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.SET_COOKIE, AuthHttp.refreshCookie("", Duration.ZERO))
                    .body(ApiException.authenticationRequired().error());
        };
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(@CookieValue(name = MemberAuthService.REFRESH_COOKIE, required = false) String refresh) {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, accounts.logout(refresh)).build();
    }

    @PostMapping("/auth/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestPasswordReset(HttpServletRequest request) {
        String normalizedEmail = AuthHttp.email(http.body("EmailRequest", request));
        limiter.requireEmail("email-target", normalizedEmail);
        accounts.requestPasswordReset(normalizedEmail);
    }

    @PostMapping("/auth/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmPasswordReset(HttpServletRequest request) {
        var input = http.body("PasswordReset", request);
        accounts.confirmPasswordReset(input.path("token").asString(), input.path("newPassword").asString());
    }

    @PostMapping("/auth/email-verification/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestEmailVerification(@AuthenticationPrincipal AuthenticatedMember member) {
        limiter.requireIdentity("email-target", member.memberId());
        accounts.requestEmailVerification(member.memberId());
    }

    @PostMapping("/auth/email-verification/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmEmailVerification(HttpServletRequest request) {
        accounts.confirmEmailVerification(http.body("TokenRequest", request).path("token").asString());
    }

    @GetMapping("/auth/kakao")
    ResponseEntity<Void> startKakaoLogin(@RequestParam(defaultValue = "LOGIN") KakaoMode mode,
                                         @RequestParam(required = false) String notifyInApp,
                                         @RequestParam(required = false) String notifyEmail) {
        if ((mode == KakaoMode.SIGNUP && (notifyInApp == null || notifyEmail == null))
                || (mode == KakaoMode.LOGIN && (notifyInApp != null || notifyEmail != null))) {
            throw ApiException.invalidRequest();
        }
        return redirect(accounts.startKakaoLogin(mode,
                notifyInApp == null ? null : ApiInput.queryBoolean(notifyInApp),
                notifyEmail == null ? null : ApiInput.queryBoolean(notifyEmail)));
    }

    @GetMapping("/auth/kakao/callback")
    ResponseEntity<Void> completeKakaoLogin(@RequestParam(required = false) String code,
                                            @RequestParam(required = false) String state,
                                            @RequestParam(required = false) String error,
                                            @CookieValue(name = MemberAuthService.KAKAO_TRANSACTION_COOKIE,
                                                required = false) String cookie) {
        requireKakaoBinding(cookie);
        if (state == null || state.isBlank()) {
            throw ApiException.accessDenied();
        }
        if ((code == null || code.isBlank()) == (error == null || error.isBlank())) {
            throw ApiException.invalidRequest();
        }
        return redirect(accounts.completeKakaoLogin(code, state, error, cookie));
    }

    @PostMapping("/auth/kakao/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void completeKakaoLink(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request,
                           @CookieValue(name = MemberAuthService.KAKAO_TRANSACTION_COOKIE, required = false) String cookie) {
        requireKakaoBinding(cookie);
        http.body("KakaoLinkConfirmation", request);
        limiter.requireIdentity("account", member.memberId());
        accounts.completeKakaoLink(member.memberId(), member.sessionId(), cookie);
    }

    @DeleteMapping("/members/me")
    ResponseEntity<Void> withdrawMember(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request) {
        http.body("WithdrawalConfirmation", request);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, accounts.withdraw(member.memberId(), member.sessionId())).build();
    }

    private static void requireKakaoBinding(String cookie) {
        if (cookie == null || cookie.isBlank()) {
            throw ApiException.accessDenied();
        }
    }

    private static ResponseEntity<Void> redirect(KakaoRedirect response) {
        var result = ResponseEntity.status(HttpStatus.FOUND).location(response.location());
        if (response.setCookieHeader() != null) {
            result.header(HttpHeaders.SET_COOKIE, response.setCookieHeader());
        }
        return result.build();
    }
}
