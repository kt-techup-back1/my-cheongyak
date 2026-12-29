package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessSession;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessToken;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** 구현이 끝난 이메일 가입·로그인과 재발급·로그아웃입니다. 카카오·탈퇴 API({@code MemberAuthController})와 노출 프로필이 다릅니다. */
@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "my-cheongyak.auth.sign-in-enabled", havingValue = "true")
class MemberSignInController {
    private final MemberAuthService accounts;
    private final AuthHttp http;
    private final RequestRateLimiter limiter;

    MemberSignInController(MemberAuthService accounts, AuthHttp http, RequestRateLimiter limiter) {
        this.accounts = accounts;
        this.http = http;
        this.limiter = limiter;
    }

    @PostMapping("/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    void signUp(HttpServletRequest request) {
        var input = http.body("SignUpRequest", request);
        var choice = input.path("notificationChoice");
        accounts.signUp(AuthHttp.email(input), input.path("password").asString(),
                choice.path("inApp").asBoolean(), choice.path("email").asBoolean());
    }

    @PostMapping("/auth/login")
    ResponseEntity<AccessToken> login(HttpServletRequest request) {
        var input = http.body("Credentials", request);
        String normalizedEmail = AuthHttp.email(input);
        limiter.requireEmail("account", normalizedEmail);
        return AuthHttp.token(accounts.login(normalizedEmail, input.path("password").asString()));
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
        accounts.logout(refresh);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, AuthHttp.refreshCookie("", Duration.ZERO))
                .build();
    }
}
