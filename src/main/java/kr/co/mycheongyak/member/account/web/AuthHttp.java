package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.SecureCookie;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessSession;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessToken;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Locale;

/** 인증 Controller가 함께 쓰는 본문 검사, 이메일 정규화, Refresh 쿠키 응답입니다. */
@Component
class AuthHttp {
    private final StrictJsonRequest json;
    private final RequestSchemaValidator schemas;

    AuthHttp(StrictJsonRequest json, RequestSchemaValidator schemas) {
        this.json = json;
        this.schemas = schemas;
    }

    JsonNode body(String schema, HttpServletRequest request) {
        var input = json.readObject(request);
        schemas.validate(schema, input);
        return input;
    }

    static String email(JsonNode input) {
        return input.path("email").asString().strip().toLowerCase(Locale.ROOT);
    }

    static ResponseEntity<AccessToken> token(AccessSession response) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(response.refresh(), response.refreshLifetime()))
                .body(response.token());
    }

    static String refreshCookie(String value, Duration lifetime) {
        return SecureCookie.header(MemberAuthService.REFRESH_COOKIE, value, "/api/v1/auth", lifetime);
    }
}
