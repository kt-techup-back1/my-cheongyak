package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.integration.DemoMailProfile;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ratelimit.RateLimitSettings;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 모든 HTTP 요청에 대해 "누가 어떤 주소에 접근할 수 있는가"를 정하는 Spring Security 설정입니다.
 *
 * <h2>먼저 알아 둘 개념</h2>
 * <ul>
 *   <li><b>인증(Authentication)</b>: "당신은 누구인가?" 로그인·JWT 확인. 첫 통합에는 아직 회원 로그인이 없습니다.</li>
 *   <li><b>인가(Authorization)</b>: "당신은 이 주소에 접근해도 되는가?" 이 클래스가 주로 정하는 것입니다.</li>
 *   <li><b>필터 체인(Filter Chain)</b>: 요청이 Controller에 닿기 전에 순서대로 통과하는 검문소 줄입니다.
 *       공항 보안 검색대처럼 한 검문소라도 막으면 Controller까지 가지 못합니다.</li>
 * </ul>
 *
 * <h2>핵심 원칙: 기본 거부(deny by default)</h2>
 * 맨 마지막 규칙이 {@code anyRequest().denyAll()}입니다. 즉 <b>여기에 명시적으로 허용하지 않은 주소는 모두 막힙니다.</b>
 * 새 Controller를 만들기만 하고 이 파일에 등록하지 않으면, Controller가 존재해도 요청이 Controller에 닿지
 * 못하고 {@code 404 RESOURCE_NOT_FOUND}가 반환됩니다. 실수로 열어 둔 주소로 개인정보가 새는 것보다,
 * 열어야 할 주소를 깜빡해 404가 나는 편이 훨씬 안전하기 때문에 이렇게 설계했습니다.
 * 새 API를 추가할 때의 확인 순서는 {@code docs/LEARNING_GUIDE.md}의 "새 API 추가 체크리스트"를 따르세요.
 *
 * <h2>현재 접근 정책</h2>
 * <table>
 *   <caption>경로별 허용 환경</caption>
 *   <tr><th>경로</th><th>개발(local, test 등)</th><th>demo</th><th>프로필 없음</th></tr>
 *   <tr><td>GET 공고 상세</td><td>허용</td><td>허용</td><td>허용</td></tr>
 *   <tr><td>공고 목록</td><td>허용</td><td>허용</td><td>허용</td></tr>
 *   <tr><td>GET 지역별 공고 수({@code /announcements/map/summary})</td><td>허용</td><td>허용</td><td>허용</td></tr>
 *   <tr><td>비회원 임시 답변, 자격 분석({@code GUEST_API_ENABLED})</td><td>기본 허용</td><td>기본 허용</td><td>기본 403</td></tr>
 *   <tr><td>맞춤 추천, 자격 요약, 가점, 주변 시설, 도보 경로({@code GUEST_API_ENABLED})</td><td>기본 허용</td><td>기본 허용</td><td>403(설정과 무관)</td></tr>
 *   <tr><td>관심 공고({@code ALERT_API_ENABLED})</td><td>기본 허용</td><td>기본 허용</td><td>기본 403</td></tr>
 *   <tr><td>알림 API</td><td>허용</td><td>ALERT_API_ENABLED 기본 허용</td><td>403</td></tr>
 *   <tr><td>Swagger, 검증 화면</td><td>허용</td><td>허용</td><td>403</td></tr>
 *   <tr><td>화면 주소와 빌드 자산({@code /assets/**} 등)</td><td>허용</td><td>허용</td><td>허용(API 검증 패널은 404)</td></tr>
 *   <tr><td>GET /actuator/health(정상·중단 상태만, 요청 제한 없음)</td><td>허용</td><td>허용</td><td>허용</td></tr>
 *   <tr><td>/error 직접 호출</td><td>403</td><td>403</td><td>403</td></tr>
 *   <tr><td>등록되지 않은 모든 경로</td><td>404</td><td>404</td><td>404</td></tr>
 * </table>
 *
 * <h2>거절 응답을 403과 404로 나누는 이유</h2>
 * "존재하지만 이 환경에서는 닫힌 경로"(위 표의 restricted 그룹)는 403으로 알려 줘 개발자가 원인을 알 수 있게 하고,
 * 그 밖의 경로는 404로 응답해 외부에서 어떤 내부 주소가 있는지 추측하기 어렵게 합니다.
 *
 * <h2>오류 응답이 JSON이 되는 과정(ERROR 디스패치)</h2>
 * 거절할 때 {@code response.sendError(상태)}를 호출하면 Tomcat이 같은 요청을 {@code /error}로 내부 전달합니다.
 * 이 내부 전달을 ERROR 디스패치라고 부르며, 이때 {@code common.web.ApiErrorController}가 {@code {code,message}} JSON을
 * 만듭니다. 그런데 Spring Security는 이 내부 전달도 다시 검사하므로, ERROR 디스패치인 {@code /error}만 별도로
 * 허용해야 합니다. 이 허용이 없으면 오류 응답 자체가 막혀 빈 본문 403이 됩니다(1차 감사 P1-2에서 실제로 발생했던 문제).
 * 외부에서 {@code /error}를 직접 호출하는 것은 ERROR 디스패치가 아니므로 계속 막힙니다.
 *
 * <p>변경 주의: 이 파일은 CODEOWNERS로 보호되는 보안 경계입니다. 경로를 추가·변경하는 PR은 공통 기반 담당자의
 * 리뷰를 받고, 허용·거부를 확인하는 통합 테스트({@code FirstIntegrationTest}, {@code ScaffoldingProfileIntegrationTest})를 함께 갱신하세요.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimitSettings.class)
class ApiSecurity {
    /**
     * 보안 필터 체인을 만들어 Spring에 등록합니다({@code @Bean}: 이 메서드의 반환값을 Spring이 관리하는 객체로 등록).
     *
     * @param http 보안 규칙을 조립하는 Spring Security 빌더
     * @param environment 현재 활성 프로필과 설정값 조회
     * @param errors Controller 밖(필터)에서 JSON 오류 응답을 쓰는 공용 도구
     * @param verifier Access 토큰과 세션 검증기
     * @return 완성된 필터 체인
     */
    @Bean
    SecurityFilterChain apiChain(HttpSecurity http, Environment environment, ApiErrorResponse errors,
                                 MemberAccessTokenVerifier verifier, RateLimitedOperations limitedOperations,
                                 RequestRateLimiter limiter) {
        // [1] 경로 묶음 정의 ---------------------------------------------------------------
        // personal: 비회원 쿠키로 개인 답변을 다루는 경로. Origin 검사와 no-store가 필요합니다.
        var paths = PathPatternRequestMatcher.withDefaults();
        var guest = paths.matcher("/api/v1/guest/draft");
        RequestMatcher personal = new OrRequestMatcher(guest,
                paths.matcher("/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility"));
        // 비회원 답변은 개인정보라 프로필이 아니라 설정으로 열고, 문제가 생기면 바로 닫습니다. 운영은 demo 검증 뒤 켭니다(#325).
        boolean guestOpen = environment.getProperty("my-cheongyak.guest.api-enabled", Boolean.class, false);
        // 현재 프로필이 개발 환경인지, 문서(Swagger)를 보여 줄 환경인지 계산합니다(ScaffoldingProfiles 참고).
        boolean development = environment.matchesProfiles(ScaffoldingProfiles.DEVELOPMENT);
        boolean docs = environment.matchesProfiles(ScaffoldingProfiles.DOCUMENTATION);
        var list = paths.matcher("/api/v1/announcements");
        var mapSummary = paths.matcher("/api/v1/announcements/map/summary");
        var error = paths.matcher("/error");
        var documentation = new OrRequestMatcher(paths.matcher("/swagger-ui.html"), paths.matcher("/swagger-ui/**"),
                paths.matcher("/v3/api-docs/swagger-config"), paths.matcher("/dev/openapi"),
                paths.matcher("/dev/verify"), paths.matcher("/dev/verify.js"), paths.matcher("/dev/verify.css"));
        // restricted: "존재하지만 환경에 따라 닫힐 수 있는" 경로. 거절할 때 404 대신 403을 씁니다.
        RequestMatcher memberReads = new OrRequestMatcher(
                paths.matcher(HttpMethod.GET, "/api/v1/interests"),
                paths.matcher(HttpMethod.GET, "/api/v1/notifications"),
                paths.matcher(HttpMethod.GET, "/api/v1/notifications/settings"),
                paths.matcher(HttpMethod.GET, "/api/v1/members/me/profile"),
                paths.matcher(HttpMethod.GET, "/api/v1/members/me/preferences"));
        RequestMatcher memberWrites = new OrRequestMatcher(
                paths.matcher(HttpMethod.PUT, "/api/v1/interests/{announcementId}"),
                paths.matcher(HttpMethod.DELETE, "/api/v1/interests/{announcementId}"),
                paths.matcher(HttpMethod.PUT, "/api/v1/notifications/{notificationId}/read"),
                paths.matcher(HttpMethod.PUT, "/api/v1/notifications/settings"),
                paths.matcher(HttpMethod.PUT, "/api/v1/members/me/profile"),
                paths.matcher(HttpMethod.PUT, "/api/v1/members/me/preferences"),
                paths.matcher(HttpMethod.POST, "/api/v1/members/me/profile/import-draft"),
                paths.matcher(HttpMethod.POST, "/api/v1/auth/email-verification/request"),
                paths.matcher(HttpMethod.POST, "/api/v1/auth/kakao/link"),
                paths.matcher(HttpMethod.DELETE, "/api/v1/members/me"));
        RequestMatcher memberApi = new OrRequestMatcher(memberReads, memberWrites);
        // interestApi: 구현이 끝난 관심 공고. 프로필이 아니라 설정으로 열고, 운영은 demo 검증 뒤 켭니다(#315).
        RequestMatcher interestApi = new OrRequestMatcher(
                paths.matcher(HttpMethod.GET, "/api/v1/interests"),
                paths.matcher(HttpMethod.PUT, "/api/v1/interests/{announcementId}"),
                paths.matcher(HttpMethod.DELETE, "/api/v1/interests/{announcementId}"));
        boolean alertOpen = environment.getProperty("my-cheongyak.alerts.api-enabled", Boolean.class, false);
        boolean demoAlerts = alertOpen && DemoMailProfile.isActive(environment);
        RequestMatcher notifications = new OrRequestMatcher(
                paths.matcher(HttpMethod.GET, "/api/v1/notifications"),
                paths.matcher(HttpMethod.GET, "/api/v1/notifications/settings"),
                paths.matcher(HttpMethod.PUT, "/api/v1/notifications/{notificationId}/read"),
                paths.matcher(HttpMethod.PUT, "/api/v1/notifications/settings"));
        // signIn: 구현이 끝난 가입·로그인·재발급·로그아웃. 개발·demo에서는 열고, 운영은 demo 검증 뒤 설정으로 켭니다.
        // 재발급·로그아웃은 Refresh 쿠키가 인증 수단입니다. 만료된 Access가 헤더에 남아도 막지 않도록 Bearer 검사에서 뺍니다.
        RequestMatcher refreshCookieApi = new OrRequestMatcher(
                paths.matcher(HttpMethod.POST, "/api/v1/auth/reissue"),
                paths.matcher(HttpMethod.POST, "/api/v1/auth/logout"));
        RequestMatcher signIn = new OrRequestMatcher(
                paths.matcher(HttpMethod.POST, "/api/v1/auth/signup"),
                paths.matcher(HttpMethod.POST, "/api/v1/auth/login"),
                refreshCookieApi);
        boolean signInOpen = environment.getProperty("my-cheongyak.auth.sign-in-enabled", Boolean.class, false);
        // emailAuth: 메일이 필요한 재설정·소유 확인. 발신 도메인과 화면이 준비된 환경에서만 설정으로 켭니다.
        RequestMatcher emailAnonymous = new OrRequestMatcher(
                paths.matcher(HttpMethod.POST, "/api/v1/auth/password-reset/request"),
                paths.matcher(HttpMethod.POST, "/api/v1/auth/password-reset/confirm"),
                paths.matcher(HttpMethod.POST, "/api/v1/auth/email-verification/confirm"));
        RequestMatcher verificationRequest =
                paths.matcher(HttpMethod.POST, "/api/v1/auth/email-verification/request");
        RequestMatcher emailAuth = new OrRequestMatcher(emailAnonymous, verificationRequest);
        boolean emailOpen = environment.getProperty("my-cheongyak.auth.email-enabled", Boolean.class, false);
        RequestMatcher authWrites = new OrRequestMatcher(signIn, emailAnonymous);
        RequestMatcher authApi = new OrRequestMatcher(authWrites,
                paths.matcher(HttpMethod.GET, "/api/v1/auth/kakao"),
                paths.matcher(HttpMethod.GET, "/api/v1/auth/kakao/callback"));
        RequestMatcher rateMetric = paths.matcher(HttpMethod.GET, "/actuator/metrics/mycheongyak.rate_limit.rejected");
        RequestMatcher adminSync = paths.matcher(HttpMethod.POST, "/api/v1/admin/announcements/sync");
        RequestMatcher adminCancel = paths.matcher(HttpMethod.POST,
                "/api/v1/admin/announcements/{announcementId}/cancellation");
        RequestMatcher adminApi = new OrRequestMatcher(rateMetric, adminSync, adminCancel);
        RequestMatcher finance = paths.matcher(HttpMethod.POST,
                "/api/v1/announcements/{announcementId}/housing-models/{modelId}/finance");
        RequestMatcher analysisWrites = new OrRequestMatcher(
                paths.matcher(HttpMethod.POST, "/api/v1/eligibility/summary"),
                paths.matcher(HttpMethod.POST, "/api/v1/announcements/{announcementId}/supplies/{supplyId}/score"),
                paths.matcher(HttpMethod.POST, "/api/v1/recommendations"));
        // guestAnalysis: 구현이 끝나 비회원이 쓰는 추천·분석·시설 API. 비회원 답변과 같은 설정으로 열고 닫으며,
        // 프로필 없는 운영에서는 설정을 켜도 열지 않습니다(#378). 미구현 API를 여기에 넣지 않습니다.
        RequestMatcher guestAnalysis = new OrRequestMatcher(analysisWrites,
                paths.matcher(HttpMethod.GET, "/api/v1/announcements/{announcementId}/complexes/{complexId}/facilities"),
                paths.matcher(HttpMethod.GET,
                        "/api/v1/announcements/{announcementId}/complexes/{complexId}/facilities/{facilityId}/walking-route"));
        boolean guestAnalysisOpen = guestOpen && environment.matchesProfiles(ScaffoldingProfiles.GUEST_ANALYSIS);
        RequestMatcher publicMvp = new OrRequestMatcher(finance,
                paths.matcher(HttpMethod.GET, "/api/v1/announcements/map"),
                paths.matcher(HttpMethod.GET, "/api/v1/announcements/calendar"),
                paths.matcher(HttpMethod.GET, "/api/v1/announcements/calendar/{date}"),
                paths.matcher(HttpMethod.GET, "/api/v1/dashboard"));
        RequestMatcher mvpApi = new OrRequestMatcher(memberApi, authApi, adminApi, publicMvp, guestAnalysis);
        RequestMatcher originRequired = new OrRequestMatcher(authWrites, analysisWrites,
                paths.matcher(HttpMethod.POST, "/api/v1/auth/kakao/link"),
                paths.matcher(HttpMethod.POST, "/api/v1/members/me/profile/import-draft"));
        RequestMatcher cookieFreeWrites = new OrRequestMatcher(memberWrites, adminSync, adminCancel, finance);
        var restricted = new OrRequestMatcher(personal, list, mapSummary, error, documentation, mvpApi);
        // 브라우저가 보내는 Origin과 비교할 서비스 주소(예: http://localhost:8080). application.yml 참고.
        var origin = environment.getProperty("my-cheongyak.origin", "");
        return http
                // [2] 세션을 만들지 않습니다(STATELESS). 서버 메모리에 로그인 상태를 두지 않는 REST API 방식이며,
                //     비회원 답변은 세션이 아니라 별도 쿠키 + DB로 관리할 예정입니다.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 로그인 후 원래 요청으로 돌려보내는 "요청 저장" 기능은 로그인 화면이 없으므로 끕니다.
                .requestCache(cache -> cache.disable())
                // [3] 거절 응답 정하기 ---------------------------------------------------------
                .exceptionHandling(exceptions -> exceptions
                        // 로그인하지 않은(익명) 사용자가 denyAll 규칙에 막히면 이 진입점이 호출됩니다.
                        .authenticationEntryPoint((request, response, failure) -> {
                            if (development && (memberApi.matches(request) || adminApi.matches(request))
                                    || alertOpen && interestApi.matches(request)
                                    || demoAlerts && notifications.matches(request)
                                    || emailOpen && verificationRequest.matches(request)) {
                                ApiException required = ApiException.authenticationRequired();
                                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                                errors.write(response, required.status(), required.error());
                            } else {
                                response.sendError(restricted.matches(request) ? HttpServletResponse.SC_FORBIDDEN
                                        : HttpServletResponse.SC_NOT_FOUND);
                            }
                        })
                        // CSRF 토큰 검사 실패 같은 "접근 거부"는 이 처리기가 받습니다. CSRF 실패는 경로와 무관하게 403입니다.
                        .accessDeniedHandler((request, response, failure) -> {
                            if (adminApi.matches(request)) {
                                ApiException denied = ApiException.accessDenied();
                                errors.write(response, denied.status(), denied.error());
                            } else {
                                response.sendError(restricted.matches(request) || failure instanceof CsrfException
                                        ? HttpServletResponse.SC_FORBIDDEN : HttpServletResponse.SC_NOT_FOUND);
                            }
                        }))
                // [4] 개인 경로 전용 검문소를 CSRF 필터 바로 앞에 끼워 넣습니다(PersonalRequestFilter 참고).
                //     순서가 중요합니다: Origin을 먼저 확인해야 CSRF 토큰 검사를 건너뛸지 결정할 수 있습니다.
                .addFilterBefore(new PersonalRequestFilter(personal, guest, guestOpen, origin, errors),
                        CsrfFilter.class)
                .addFilterBefore(new MvpRequestFilter(mvpApi,
                                request -> development && !interestApi.matches(request) && !guestAnalysis.matches(request)
                                        || guestAnalysisOpen && guestAnalysis.matches(request)
                                        || alertOpen && interestApi.matches(request)
                                        || demoAlerts && notifications.matches(request)
                                        || signInOpen && signIn.matches(request)
                                        || emailOpen && emailAuth.matches(request),
                                originRequired, cookieFreeWrites, origin, errors),
                        PersonalRequestFilter.class)
                .addFilterAfter(new MemberAccessTokenFilter(new AndRequestMatcher(
                        new OrRequestMatcher(paths.matcher("/api/v1/**"), rateMetric),
                        new NegatedRequestMatcher(refreshCookieApi)), verifier, errors),
                        CsrfFilter.class)
                .addFilterBefore(new ApiRateLimitFilter(limitedOperations, limiter, errors, true),
                        MemberAccessTokenFilter.class)
                .addFilterAfter(new ApiRateLimitFilter(limitedOperations, limiter, errors, false),
                        AuthorizationFilter.class)
                // [5] 경로별 허용 규칙. 위에서부터 처음 일치하는 규칙 하나만 적용됩니다.
                .authorizeHttpRequests(authorize -> {
                    // Tomcat 내부 오류 전달(ERROR 디스패치)로 들어온 /error만 허용 → JSON 오류 본문을 만들 수 있게 함.
                    authorize.requestMatchers(new AndRequestMatcher(
                            new DispatcherTypeRequestMatcher(DispatcherType.ERROR), error)).permitAll();
                    // 배포 도구의 상태 확인. 하위 경로(구성 요소별 상세)와 다른 actuator 주소는 아래 기본 거부로 막힙니다.
                    authorize.requestMatchers(paths.matcher(HttpMethod.GET, "/actuator/health")).permitAll();
                    // 화면 주소(FrontendController와 같은 목록)와 화면 빌드 결과만 허용합니다.
                    // manifest·Service Worker·아이콘은 PWA(#201)가 쓸 자리이며, 파일이 없으면 404입니다.
                    for (HttpMethod method : new HttpMethod[]{HttpMethod.GET, HttpMethod.HEAD}) {
                        if (!docs) {
                            // API 검증 패널은 /assets/** 허용보다 먼저 막아 운영에서 내려받을 수 없게 합니다.
                            authorize.requestMatchers(method, "/assets/inspection-*").denyAll();
                        }
                        authorize.requestMatchers(method, "/", "/prototype-layout", "/first-integration",
                                "/explore", "/calendar", "/notice/**", "/example/**", "/analysis/**",
                                "/profile/**", "/guide", "/privacy", "/dashboard", "/account/**",
                                "/signup/**", "/saved/**", "/not-found").permitAll();
                        authorize.requestMatchers(method, "/assets/**", "/manifest.webmanifest", "/sw.js",
                                "/icons/**").permitAll();
                    }
                    if (development) {
                        authorize.requestMatchers(adminApi).hasRole("ADMIN");
                        authorize.requestMatchers(memberApi).authenticated();
                        authorize.requestMatchers(authApi, publicMvp).permitAll();
                    }
                    if (guestAnalysisOpen) {
                        authorize.requestMatchers(guestAnalysis).permitAll();
                    }
                    if (signInOpen) {
                        authorize.requestMatchers(signIn).permitAll();
                    }
                    if (demoAlerts) {
                        authorize.requestMatchers(notifications).authenticated();
                    }
                    if (alertOpen) {
                        authorize.requestMatchers(interestApi).authenticated();
                    }
                    if (emailOpen) {
                        authorize.requestMatchers(verificationRequest).authenticated();
                        authorize.requestMatchers(emailAnonymous).permitAll();
                    }
                    // 공개 공고 상세는 모든 환경에서 허용. (GET 외 메서드는 CSRF 검사에서 403이 됩니다.)
                    authorize.requestMatchers(paths.matcher("/api/v1/announcements/{announcementId}")).permitAll();
                    authorize.requestMatchers(list).permitAll();
                    // 지도 옆 목록과 같은 범위의 건수라 목록이 열리는 모든 환경에서 함께 엽니다(#419).
                    authorize.requestMatchers(mapSummary).permitAll();
                    // 시연 프로필의 공개 범위는 OpenAPI의 demo.operationIds에 맞춥니다.
                    if (guestOpen) {
                        authorize.requestMatchers(personal).permitAll();
                    }
                    if (docs) {
                        authorize.requestMatchers(documentation).permitAll();
                    }
                    // 위에서 허용하지 않은 모든 요청은 거부합니다(기본 거부). 새 API는 반드시 위에 등록하세요.
                    authorize.anyRequest().denyAll();
                }).build();
    }
}
