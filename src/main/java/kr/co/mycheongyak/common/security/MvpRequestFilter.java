package kr.co.mycheongyak.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** 개발 API의 노출 프로필, 개인 응답 캐시 금지와 쓰기 Origin을 인증 전에 확인합니다. */
final class MvpRequestFilter extends OncePerRequestFilter {
    private final RequestMatcher endpoints;
    private final RequestMatcher originRequired;
    private final RequestMatcher cookieFreeWrites;
    private final boolean development;
    private final String origin;
    private final ApiErrorResponse errors;

    MvpRequestFilter(RequestMatcher endpoints, RequestMatcher originRequired, RequestMatcher cookieFreeWrites,
                     boolean development, String origin, ApiErrorResponse errors) {
        this.endpoints = endpoints;
        this.originRequired = originRequired;
        this.cookieFreeWrites = cookieFreeWrites;
        this.development = development;
        this.origin = origin;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !endpoints.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (!development) {
            writeError(response, ApiException.accessDenied());
            return;
        }
        if (originRequired.matches(request)) {
            if (origin.isBlank() || "null".equals(origin)
                    || !Collections.list(request.getHeaders(HttpHeaders.ORIGIN)).equals(List.of(origin))) {
                writeError(response, ApiException.invalidOrigin());
                return;
            }
            CsrfFilter.skipRequest(request);
        } else if (cookieFreeWrites.matches(request)) {
            // Only public calculation or Authorization-header routes may bypass the token check without Origin.
            CsrfFilter.skipRequest(request);
        }
        chain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response, ApiException error) throws IOException {
        errors.write(response, error.status(), error.error());
    }
}
