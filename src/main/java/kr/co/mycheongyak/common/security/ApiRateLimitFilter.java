package kr.co.mycheongyak.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ratelimit.RateLimitExceeded;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.GenericFilterBean;

import java.io.IOException;
import java.util.Set;

/** 전체/IP 인증 입구 제한과 인가 뒤 회원·외부 쿼터 제한을 서로 다른 위치에서 실행합니다. */
final class ApiRateLimitFilter extends GenericFilterBean {
    private static final Set<String> BEFORE_AUTH = Set.of("auth", "signup", "email", "token");

    private final RateLimitedOperations routes;
    private final RequestRateLimiter limiter;
    private final ApiErrorResponse errors;
    private final boolean beforeAuthentication;

    ApiRateLimitFilter(RateLimitedOperations routes, RequestRateLimiter limiter, ApiErrorResponse errors,
                       boolean beforeAuthentication) {
        this.routes = routes;
        this.limiter = limiter;
        this.errors = errors;
        this.beforeAuthentication = beforeAuthentication;
    }

    @Override
    public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response,
                         FilterChain chain) throws IOException, ServletException {
        var httpRequest = (HttpServletRequest) request;
        var httpResponse = (HttpServletResponse) response;
        var operation = routes.find(httpRequest);
        try {
            operation.ifPresent(route -> apply(route, httpRequest.getRemoteAddr()));
        } catch (RateLimitExceeded rejected) {
            httpResponse.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(rejected.retryAfterSeconds()));
            errors.write(httpResponse, 429, rejected.error());
            return;
        }
        chain.doFilter(request, response);
    }

    private void apply(RateLimitedOperations.Operation operation, String ip) {
        String group = operation.group();
        if (beforeAuthentication) {
            limiter.requireIp("", "global", ip);
            if (BEFORE_AUTH.contains(group)) {
                limiter.requireIp(operation.id(), group, ip);
            }
        } else if (!BEFORE_AUTH.contains(group)) {
            applyAfterAuthorization(operation, ip);
        }
    }

    private void applyAfterAuthorization(RateLimitedOperations.Operation operation, String ip) {
        String group = operation.group();
        if ("admin".equals(group)) {
            limiter.requireService("admin-service");
        } else if ("external".equals(group)) {
            limiter.requireIp(operation.id(), group, ip);
            // 도보 일 한도는 캐시 적중·잘못된 요청을 세지 않도록 LocationMvpService가 카카오 호출 직전에 차감합니다.
            if (!"getWalkingRoute".equals(operation.id())) {
                limiter.requireService("kakao-service");
            }
        } else {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AuthenticatedMember member) {
                limiter.requireIdentity(group, member.memberId());
            } else {
                limiter.requireIp(operation.id(), group, ip);
            }
        }
    }
}
