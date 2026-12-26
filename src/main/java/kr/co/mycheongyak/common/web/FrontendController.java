package kr.co.mycheongyak.common.web;

import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 화면 주소마다 같은 index.html을 돌려줍니다. 어떤 화면을 그릴지는 브라우저의 라우터가 주소를 보고 정합니다.
 *
 * <p>index.html은 Gradle의 {@code buildFrontend}가 만들어 {@code bootRun}·{@code bootJar}에만 넣습니다.
 * 스크립트·이미지는 {@code static/}에서 Spring의 정적 리소스 처리기가 제공합니다.
 */
@RestController
class FrontendController {
    private static final String CSP = "default-src 'self'; object-src 'none'; frame-ancestors 'none'; "
            + "base-uri 'none'; form-action 'self'";
    private static final String MAP_CSP = CSP
            + "; script-src 'self' https://oapi.map.naver.com https://ssl.pstatic.net https://nrbe.pstatic.net"
            + " https://map.pstatic.net; img-src 'self' data: blob: https://*.map.naver.com https://*.pstatic.net"
            + "; connect-src 'self' https://*.map.naver.com https://*.pstatic.net https://maps.apigw.ntruss.com"
            + "; style-src 'self' 'unsafe-inline'";
    /** bootRun에서 화면 빌드에 실패했거나 건너뛰었고, 전에 성공한 결과도 없을 때 보여 줍니다. */
    private static final String NOT_BUILT = """
            <!doctype html>
            <html lang="ko">
              <head><meta charset="utf-8"><title>화면 준비 실패 · 마이청약</title></head>
              <body>
                <h1>화면 준비 실패</h1>
                <p>화면 빌드 결과가 없습니다. 서버 로그의 buildFrontend 메시지에서 원인을 확인하세요.</p>
                <p>API와 <a href="/swagger-ui.html">Swagger</a>는 그대로 사용할 수 있습니다.</p>
              </body>
            </html>
            """;
    private final ResponseEntity<String> page;

    FrontendController(Environment environment, @Value("classpath:frontend/index.html") Resource index)
            throws IOException {
        String clientId = environment.getProperty("NAVER_MAPS_WEB_CLIENT_ID", "").strip();
        if (!clientId.isEmpty() && !clientId.matches("[A-Za-z0-9_-]{1,100}")) {
            throw new IllegalArgumentException("NAVER_MAPS_WEB_CLIENT_ID 형식을 확인하세요.");
        }
        if (index.exists()) {
            page = response(HttpStatus.OK, render(index.getContentAsString(StandardCharsets.UTF_8), environment,
                    clientId), !clientId.isEmpty());
        } else {
            LoggerFactory.getLogger(FrontendController.class).warn("화면 빌드 결과가 없어 안내 화면을 제공합니다.");
            page = response(HttpStatus.SERVICE_UNAVAILABLE, NOT_BUILT, false);
        }
    }

    /** 주소를 추가하면 {@code ApiSecurity}의 허용 목록과 {@code ScaffoldingProfileIntegrationTest}도 함께 고칩니다. */
    @GetMapping(value = {"/", "/prototype-layout", "/first-integration", "/explore", "/calendar", "/notice/**",
            "/example/**", "/analysis/**", "/profile/**", "/guide", "/privacy", "/dashboard", "/account/**",
            "/signup/**", "/saved/**", "/not-found"}, produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> page() {
        return page;
    }

    private static String render(String html, Environment environment, String clientId) {
        String inspection = environment.matchesProfiles(ScaffoldingProfiles.DOCUMENTATION) ? "on" : "off";
        String draft = environment.getProperty("my-cheongyak.guest.api-enabled", Boolean.class, false) ? "on" : "off";
        // 메일 API Controller의 등록 조건(havingValue = "true")과 같게 봅니다. 그 밖의 값은 버튼을 숨깁니다.
        boolean emailOpen = "true".equalsIgnoreCase(environment.getProperty("my-cheongyak.auth.email-enabled"));
        String email = emailOpen ? "on" : "off";
        // 가입·로그인 Controller(MemberSignInController)도 같은 조건입니다. 닫혀 있으면 화면이 로그인·가입 링크를 숨깁니다.
        boolean signInOpen = "true".equalsIgnoreCase(environment.getProperty("my-cheongyak.auth.sign-in-enabled"));
        String signIn = signInOpen ? "on" : "off";
        // ProfileCollectionPolicy가 태아 수를 받는 설정과 같은 값입니다. 꺼져 있으면 화면이 동의와 입력란을 숨깁니다.
        String unborn = environment.getProperty("my-cheongyak.privacy.sensitive-profile-collection-enabled",
                Boolean.class, false) ? "on" : "off";
        // 같은 정책의 가족 정보 설정입니다. 꺼져 있으면 비회원 화면이 가족 질문을 숨기고 저장할 때 뺍니다.
        String family = environment.getProperty("my-cheongyak.privacy.family-profile-collection-enabled",
                Boolean.class, false) ? "on" : "off";
        return html.replace("data-inspection=\"off\"", "data-inspection=\"" + inspection + "\"")
                .replace("data-draft=\"on\"", "data-draft=\"" + draft + "\"")
                .replace("data-email=\"off\"", "data-email=\"" + email + "\"")
                .replace("data-sign-in=\"off\"", "data-sign-in=\"" + signIn + "\"")
                .replace("data-unborn=\"off\"", "data-unborn=\"" + unborn + "\"")
                .replace("data-family=\"off\"", "data-family=\"" + family + "\"")
                .replace("data-naver-map-client-id=\"\"", "data-naver-map-client-id=\"" + clientId + "\"");
    }

    private static ResponseEntity<String> response(HttpStatus status, String html, boolean mapsEnabled) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", mapsEnabled ? MAP_CSP : CSP)
                .header("Referrer-Policy", mapsEnabled ? "strict-origin-when-cross-origin" : "no-referrer")
                .header(HttpHeaders.CONTENT_TYPE, "text/html; charset=utf-8")
                .body(html);
    }
}
