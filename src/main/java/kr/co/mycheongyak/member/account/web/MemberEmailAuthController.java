package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 메일이 필요한 비밀번호 재설정과 이메일 소유 확인입니다. 발신 도메인과 화면이 준비된 환경에서만 엽니다. */
@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "my-cheongyak.auth.email-enabled", havingValue = "true")
class MemberEmailAuthController {
    private final MemberAuthService accounts;
    private final AuthHttp http;
    private final RequestRateLimiter limiter;

    MemberEmailAuthController(MemberAuthService accounts, AuthHttp http, RequestRateLimiter limiter) {
        this.accounts = accounts;
        this.http = http;
        this.limiter = limiter;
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
}
