package kr.co.mycheongyak.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import org.springframework.http.MediaType;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;

final class PersonalRequestFilter extends OncePerRequestFilter {
    private static final Set<String> CHECK_ORIGIN = Set.of("POST", "PUT", "DELETE");
    private final RequestMatcher personal;
    private final String origin;
    private final JsonMapper json;

    PersonalRequestFilter(RequestMatcher personal, String origin, JsonMapper json) {
        this.personal = personal;
        this.origin = origin;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !personal.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        if (CHECK_ORIGIN.contains(request.getMethod())
                && (origin.isBlank() || "null".equals(origin)
                || !Collections.list(request.getHeaders("Origin")).equals(java.util.List.of(origin)))) {
            ApiException rejected = ApiException.invalidOrigin();
            response.setStatus(rejected.status().value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            json.writeValue(response.getOutputStream(), rejected.error());
            return;
        }
        chain.doFilter(request, response);
    }
}
