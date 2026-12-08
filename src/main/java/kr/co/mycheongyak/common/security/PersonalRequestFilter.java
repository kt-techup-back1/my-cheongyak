package kr.co.mycheongyak.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;

final class PersonalRequestFilter extends OncePerRequestFilter {
    private static final Set<String> CHECK_ORIGIN = Set.of("POST", "PUT", "DELETE");
    private static final String GUEST_ALLOW = "GET, HEAD, POST, PUT, DELETE, OPTIONS";
    private static final String ELIGIBILITY_ALLOW = "POST, OPTIONS";
    private static final Set<String> GUEST_METHODS = Set.of(GUEST_ALLOW.split(", "));
    private static final Set<String> ELIGIBILITY_METHODS = Set.of(ELIGIBILITY_ALLOW.split(", "));
    private final RequestMatcher personal;
    private final RequestMatcher guest;
    private final boolean development;
    private final String origin;
    private final ApiErrorResponse errors;

    PersonalRequestFilter(RequestMatcher personal, RequestMatcher guest, boolean development,
                          String origin, ApiErrorResponse errors) {
        this.personal = personal;
        this.guest = guest;
        this.development = development;
        this.origin = origin;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !personal.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        boolean guestPath = guest.matches(request);
        Set<String> methods = guestPath ? GUEST_METHODS : ELIGIBILITY_METHODS;
        if (development && !methods.contains(request.getMethod())) {
            response.setHeader("Allow", guestPath ? GUEST_ALLOW : ELIGIBILITY_ALLOW);
            response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        if (CHECK_ORIGIN.contains(request.getMethod())) {
            if (origin.isBlank() || "null".equals(origin)
                    || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin))) {
                ApiException rejected = ApiException.invalidOrigin();
                errors.write(response, rejected.status(), rejected.error());
                return;
            }
            // The contract uses exact Origin checks for personal writes. Only this validated
            // request can proceed without the default token check.
            CsrfFilter.skipRequest(request);
        }
        chain.doFilter(request, response);
    }
}
