package kr.co.mycheongyak.common.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration(proxyBeanMethods = false)
class ApiSecurity {
    @Bean
    SecurityFilterChain apiChain(HttpSecurity http, Environment environment, ApiErrorResponse errors) {
        var paths = PathPatternRequestMatcher.withDefaults();
        var guest = paths.matcher("/api/v1/guest/draft");
        RequestMatcher personal = new OrRequestMatcher(guest,
                paths.matcher("/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility"));
        boolean development = environment.matchesProfiles(ScaffoldingProfiles.DEVELOPMENT);
        boolean docs = environment.matchesProfiles(ScaffoldingProfiles.DOCUMENTATION);
        var list = paths.matcher("/api/v1/announcements");
        var error = paths.matcher("/error");
        var documentation = new OrRequestMatcher(paths.matcher("/swagger-ui.html"), paths.matcher("/swagger-ui/**"),
                paths.matcher("/v3/api-docs/swagger-config"), paths.matcher("/dev/openapi"),
                paths.matcher("/dev/verify"), paths.matcher("/dev/verify.js"), paths.matcher("/dev/verify.css"));
        var restricted = new OrRequestMatcher(personal, list, error, documentation);
        var origin = environment.getProperty("my-cheongyak.origin", "");
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, failure) -> response.sendError(
                                restricted.matches(request) ? HttpServletResponse.SC_FORBIDDEN
                                        : HttpServletResponse.SC_NOT_FOUND))
                        .accessDeniedHandler((request, response, failure) -> response.sendError(
                                restricted.matches(request) || failure instanceof CsrfException
                                        ? HttpServletResponse.SC_FORBIDDEN : HttpServletResponse.SC_NOT_FOUND)))
                .addFilterBefore(new PersonalRequestFilter(personal, guest, development, origin, errors),
                        CsrfFilter.class)
                .authorizeHttpRequests(authorize -> {
                    authorize.requestMatchers(new AndRequestMatcher(
                            new DispatcherTypeRequestMatcher(DispatcherType.ERROR), error)).permitAll();
                    authorize.requestMatchers(paths.matcher("/api/v1/announcements/{announcementId}")).permitAll();
                    if (development) {
                        authorize.requestMatchers(personal, list).permitAll();
                    }
                    if (docs) {
                        authorize.requestMatchers(documentation).permitAll();
                    }
                    authorize.anyRequest().denyAll();
                }).build();
    }
}
