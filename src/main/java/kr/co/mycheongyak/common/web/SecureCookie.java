package kr.co.mycheongyak.common.web;

import org.springframework.http.ResponseCookie;

import java.time.Duration;

/** 서비스 출처에 고정된 인증 쿠키의 생성·만료 형식을 공유합니다. */
public final class SecureCookie {
    private SecureCookie() {
    }

    public static String header(String name, String value, String path, Duration lifetime) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path(path)
                .maxAge(lifetime)
                .build().toString();
    }
}
