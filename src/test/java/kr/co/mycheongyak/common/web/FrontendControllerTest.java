package kr.co.mycheongyak.common.web;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 화면 원본(frontend/index.html)의 속성을 서버가 실행 환경에 맞게 바꾸는지 확인합니다. */
class FrontendControllerTest {
    private static final Resource PAGE = new FileSystemResource("frontend/index.html");

    @Test
    void closesDraftAndInspectionWithoutProfile() throws IOException {
        var response = new FrontendController(new MockEnvironment(), PAGE).page();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("data-inspection=\"off\"", "data-draft=\"off\"",
                "data-naver-map-client-id=\"\"");
        assertThat(response.getHeaders().getFirst("Content-Security-Policy")).doesNotContain("naver");
        assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void opensInspectionByProfileAndDraftByGuestSetting() throws IOException {
        var environment = new MockEnvironment().withProperty("my-cheongyak.guest.api-enabled", "true");
        environment.setActiveProfiles("local");

        assertThat(new FrontendController(environment, PAGE).page().getBody())
                .contains("data-inspection=\"on\"", "data-draft=\"on\"");
    }

    @Test
    void injectsMapClientIdAndAllowsMapHosts() throws IOException {
        var environment = new MockEnvironment().withProperty("NAVER_MAPS_WEB_CLIENT_ID", " map-id_1 ");

        var response = new FrontendController(environment, PAGE).page();

        assertThat(response.getBody()).contains("data-naver-map-client-id=\"map-id_1\"");
        assertThat(response.getHeaders().getFirst("Content-Security-Policy")).contains("https://oapi.map.naver.com");
    }

    @Test
    void rejectsMapClientIdThatCouldBreakOutOfTheAttribute() {
        var environment = new MockEnvironment().withProperty("NAVER_MAPS_WEB_CLIENT_ID", "\"><script>");

        assertThatThrownBy(() -> new FrontendController(environment, PAGE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 화면 빌드에 실패했거나 건너뛴 실행에서도 서버는 뜨고, 화면 대신 원인을 알 수 있는 안내를 줍니다. */
    @Test
    void explainsWhenTheScreenIsNotBuilt() throws IOException {
        var response = new FrontendController(new MockEnvironment(), new ClassPathResource("frontend/none.html")).page();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).contains("화면 준비 실패", "API", "Swagger");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
    }
}
