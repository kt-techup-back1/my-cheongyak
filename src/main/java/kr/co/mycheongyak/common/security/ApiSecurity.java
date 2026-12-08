package kr.co.mycheongyak.common.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class ApiSecurity {
    @Bean
    SecurityFilterChain apiChain(HttpSecurity http, Environment environment, JsonMapper jsonMapper) {
        var paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher personal = new OrRequestMatcher(paths.matcher("/api/v1/guest/draft"),
                paths.matcher("/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility"));
        boolean development = environment.matchesProfiles("(local | shared-dev | development | test) & !demo");
        boolean docs = development || environment.matchesProfiles("demo");
        var origin = environment.getProperty("my-cheongyak.origin", "");
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                // These routes use the exact-Origin guard, including when no cookie exists yet.
                .csrf(csrf -> csrf.ignoringRequestMatchers(personal))
                .addFilterBefore(new PersonalRequestFilter(personal, origin, jsonMapper), AuthorizationFilter.class)
                .authorizeHttpRequests(authorize -> {
                    authorize.requestMatchers(paths.matcher("/api/v1/announcements/{announcementId}")).permitAll();
                    if (development) {
                        authorize.requestMatchers(personal, paths.matcher("/api/v1/announcements")).permitAll();
                    }
                    if (docs) {
                        authorize.requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/swagger-config",
                                "/dev/openapi", "/dev/verify", "/dev/verify.js", "/dev/verify.css").permitAll();
                    }
                    authorize.anyRequest().denyAll();
                }).build();
    }
}
