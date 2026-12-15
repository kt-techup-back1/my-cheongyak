package kr.co.mycheongyak.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/** API 요청의 Bearer 헤더를 검증해 Spring Security principal로 전달합니다. */
final class MemberAccessTokenFilter extends OncePerRequestFilter {
    private static final Pattern BEARER = Pattern.compile(
            "Bearer ([A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)", Pattern.CASE_INSENSITIVE);

    private final RequestMatcher api;
    private final MemberAccessTokenVerifier verifier;
    private final ApiErrorResponse errors;

    MemberAccessTokenFilter(RequestMatcher api, MemberAccessTokenVerifier verifier, ApiErrorResponse errors) {
        this.api = api;
        this.verifier = verifier;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !api.matches(request) || request.getHeader(HttpHeaders.AUTHORIZATION) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        AuthenticatedMember member;
        try {
            var values = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
            if (values.size() != 1) {
                throw ApiException.authenticationRequired();
            }
            var bearer = BEARER.matcher(values.getFirst());
            if (!bearer.matches()) {
                throw ApiException.authenticationRequired();
            }
            member = verifier.verify(bearer.group(1));
        } catch (ApiException error) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            errors.write(response, error.status(), error.error());
            return;
        }
        var authentication = UsernamePasswordAuthenticationToken.authenticated(member, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + member.role().name())));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }
}
