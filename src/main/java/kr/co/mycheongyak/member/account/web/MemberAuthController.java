package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.SecureCookie;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessSession;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessToken;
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
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Locale;

/** 계정과 OAuth 요청의 구조·필수값을 검사하고, 응답 상태·쿠키·리다이렉트를 적용합니다. */
@RestController
@RequestMapping("/api/v1")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class MemberAuthController {
    private final MemberAuthService accounts;
    private final StrictJsonRequest json;
    private final RequestSchemaValidator schemas;
    private final RequestRateLimiter limiter;

    MemberAuthController(MemberAuthService accounts, StrictJsonRequest json, RequestSchemaValidator schemas,
                         RequestRateLimiter limiter) {
        this.accounts = accounts;
        this.json = json;
        this.schemas = schemas;
        this.limiter = limiter;
    }

    @PostMapping("/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    void signUp(HttpServletRequest request) {
        var input = body("SignUpRequest", request);
        var choice = input.path("notificationChoice");
        accounts.signUp(email(input), input.path("password").asString(),
                choice.path("inApp").asBoolean(), choice.path("email").asBoolean());
    }

    @PostMapping("/auth/login")
    ResponseEntity<AccessToken> login(HttpServletRequest request) {
        var input = body("Credentials", request);
        String normalizedEmail = email(input);
        limiter.requireEmail("account", normalizedEmail);
        return token(accounts.login(normalizedEmail, input.path("password").asString()));
    }

    @PostMapping("/auth/reissue")
    ResponseEntity<?> reissue(@CookieValue(name = MemberAuthService.REFRESH_COOKIE, required = false) String refresh) {
        return switch (accounts.reissue(refresh)) {
            case AccessSession session -> token(session);
            case MemberAuthService.ReissueResult.Rejected.KEEP_COOKIE -> throw ApiException.authenticationRequired();
            case MemberAuthService.ReissueResult.Rejected.EXPIRE_COOKIE -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO))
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
        String normalizedEmail = email(body("EmailRequest", request));
        limiter.requireEmail("email-target", normalizedEmail);
        accounts.requestPasswordReset(normalizedEmail);
    }

    @PostMapping("/auth/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmPasswordReset(HttpServletRequest request) {
        var input = body("PasswordReset", request);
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
        accounts.confirmEmailVerification(body("TokenRequest", request).path("token").asString());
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
        body("KakaoLinkConfirmation", request);
        limiter.requireIdentity("account", member.memberId());
        accounts.completeKakaoLink(member.memberId(), member.sessionId(), cookie);
    }

    @DeleteMapping("/members/me")
    ResponseEntity<Void> withdrawMember(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request) {
        body("WithdrawalConfirmation", request);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, accounts.withdraw(member.memberId(), member.sessionId())).build();
    }

    private static void requireKakaoBinding(String cookie) {
        if (cookie == null || cookie.isBlank()) {
            throw ApiException.accessDenied();
        }
    }

    private JsonNode body(String schema, HttpServletRequest request) {
        var input = json.readObject(request);
        schemas.validate(schema, input);
        return input;
    }

    private static String email(JsonNode input) {
        return input.path("email").asString().strip().toLowerCase(Locale.ROOT);
    }

    private static ResponseEntity<AccessToken> token(AccessSession response) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(response.refresh(), response.refreshLifetime()))
                .body(response.token());
    }

    private static String refreshCookie(String value, Duration lifetime) {
        return SecureCookie.header(MemberAuthService.REFRESH_COOKIE, value, "/api/v1/auth", lifetime);
    }

    private static ResponseEntity<Void> redirect(KakaoRedirect response) {
        var result = ResponseEntity.status(HttpStatus.FOUND).location(response.location());
        if (response.setCookieHeader() != null) {
            result.header(HttpHeaders.SET_COOKIE, response.setCookieHeader());
        }
        return result.build();
    }
}
