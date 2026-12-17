package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessToken;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 구현이 끝난 이메일 가입·로그인입니다. 미구현 인증 API({@code MemberAuthController})와 노출 프로필이 다릅니다. */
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
}
