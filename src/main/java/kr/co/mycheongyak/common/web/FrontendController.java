package kr.co.mycheongyak.common.web;

import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 브라우저 진입점을 제공합니다. 화면 내부 경로는 해시를 사용합니다. */
@RestController
class FrontendController {
    private static final String CSP = "default-src 'self'; object-src 'none'; frame-ancestors 'none'; "
            + "base-uri 'none'; form-action 'self'";
    private static final String MAP_CSP = CSP
            + "; script-src 'self' https://oapi.map.naver.com https://ssl.pstatic.net https://nrbe.pstatic.net"
            + " https://map.pstatic.net; img-src 'self' data: blob: https://*.map.naver.com https://*.pstatic.net"
            + "; connect-src 'self' https://*.map.naver.com https://*.pstatic.net https://maps.apigw.ntruss.com"
            + "; style-src 'self' 'unsafe-inline'";
    private final boolean inspection;
    private final boolean draftEnabled;
    private final boolean maps;
    private final String layout;
    private final String comparison;

    FrontendController(Environment environment) throws IOException {
        inspection = environment.matchesProfiles(ScaffoldingProfiles.DOCUMENTATION);
        draftEnabled = environment.matchesProfiles(ScaffoldingProfiles.DEVELOPMENT);
        String clientId = environment.getProperty("NAVER_MAPS_WEB_CLIENT_ID", "").strip();
        if (!clientId.isEmpty() && !clientId.matches("[A-Za-z0-9_-]{1,100}")) {
            throw new IllegalArgumentException("NAVER_MAPS_WEB_CLIENT_ID 형식을 확인하세요.");
        }
        maps = !clientId.isEmpty();
        layout = readPage("layout.html").replace("data-naver-map-client-id=\"\"",
                "data-naver-map-client-id=\"" + clientId + "\"");
        comparison = readPage("index.html");
    }

    @GetMapping(value = {"/", "/prototype-layout"}, produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> layout() {
        return page(layout, maps);
    }

    @GetMapping(value = "/first-integration", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> comparison() {
        return page(comparison, false);
    }

    @GetMapping(value = "/inspection.js", produces = "text/javascript")
    ResponseEntity<Resource> inspection() {
        if (!inspection) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new ClassPathResource("frontend/inspection.js"));
    }

    private String readPage(String filename) throws IOException {
        var html = new ClassPathResource("frontend/" + filename).getContentAsString(StandardCharsets.UTF_8);
        if (!draftEnabled) {
            html = html.replace("data-draft=\"on\"", "data-draft=\"off\"");
        }
        return inspection ? html.replace("data-inspection=\"off\"", "data-inspection=\"on\"") : html;
    }

    private ResponseEntity<String> page(String html, boolean mapsEnabled) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", mapsEnabled ? MAP_CSP : CSP)
                .header("Referrer-Policy", mapsEnabled ? "strict-origin-when-cross-origin" : "no-referrer")
                .header(HttpHeaders.CONTENT_TYPE, "text/html; charset=utf-8")
                .body(html);
    }
}
