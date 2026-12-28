package kr.co.mycheongyak.common.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
                "data-kakao-maps-js-key=\"\"", "data-email=\"off\"", "data-unborn=\"off\"",
                "data-family=\"off\"", "data-sign-in=\"off\"");
        assertThat(response.getHeaders().getFirst("Content-Security-Policy")).doesNotContain("kakao");
        assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void opensDraftAndInspectionInDevelopment() throws IOException {
        var environment = new MockEnvironment().withProperty("my-cheongyak.guest.api-enabled", "true");
        environment.setActiveProfiles("local");

        assertThat(new FrontendController(environment, PAGE).page().getBody())
                .contains("data-inspection=\"on\"", "data-draft=\"on\"");
    }

    /** 메일 API Controller는 설정값이 true일 때만 등록되므로, 화면도 같은 값에서만 메일 버튼을 보여 줍니다. */
    @ParameterizedTest
    @CsvSource({"true, on", "TRUE, on", "false, off", "on, off", "1, off", "maybe, off", "'', off"})
    void showsMailButtonsOnlyWhenEmailAuthIsExactlyEnabled(String value, String expected) throws IOException {
        var environment = new MockEnvironment().withProperty("my-cheongyak.auth.email-enabled", value);

        assertThat(new FrontendController(environment, PAGE).page().getBody())
                .contains("data-email=\"" + expected + "\"");
    }

    /** 태아 수 수집 설정이 켜진 환경에서만 화면이 별도 동의와 입력란을 보여 줍니다(#376). */
    @ParameterizedTest
    @CsvSource({"true, on", "false, off"})
    void asksUnbornChildCountOnlyWhenCollectionIsEnabled(String value, String expected) throws IOException {
        var environment = new MockEnvironment()
                .withProperty("my-cheongyak.privacy.sensitive-profile-collection-enabled", value);

        assertThat(new FrontendController(environment, PAGE).page().getBody())
                .contains("data-unborn=\"" + expected + "\"");
    }

    /** 비회원 화면은 서버가 가족 정보를 받는 환경에서만 가구·배우자·주택을 묻습니다(#384). */
    @ParameterizedTest
    @CsvSource({"true, on", "false, off"})
    void asksGuestFamilyAnswersOnlyWhenCollectionIsEnabled(String value, String expected) throws IOException {
        var environment = new MockEnvironment()
                .withProperty("my-cheongyak.privacy.family-profile-collection-enabled", value);

        assertThat(new FrontendController(environment, PAGE).page().getBody())
                .contains("data-family=\"" + expected + "\"");
    }

    /** 가입·로그인 Controller의 등록 조건과 같은 값에서만 화면이 로그인·가입으로 가는 길을 보여 줍니다(#388). */
    @ParameterizedTest
    @CsvSource({"true, on", "TRUE, on", "false, off", "on, off", "1, off", "maybe, off", "'', off"})
    void showsSignInLinksOnlyWhenSignInIsExactlyEnabled(String value, String expected) throws IOException {
        var environment = new MockEnvironment().withProperty("my-cheongyak.auth.sign-in-enabled", value);

        assertThat(new FrontendController(environment, PAGE).page().getBody())
                .contains("data-sign-in=\"" + expected + "\"");
    }

    @Test
    void injectsMapClientIdAndAllowsMapHosts() throws IOException {
        var environment = new MockEnvironment()
                .withProperty("my-cheongyak.frontend.kakao-maps-js-key", " map-key_1 ")
                .withProperty("KAKAO_REST_API_KEY", "server-only-test-value");

        var response = new FrontendController(environment, PAGE).page();

        assertThat(response.getBody()).contains("data-kakao-maps-js-key=\"map-key_1\"")
                .doesNotContain("server-only-test-value");
        assertThat(response.getHeaders().getFirst("Content-Security-Policy"))
                .contains("https://dapi.kakao.com", "https://*.kakaocdn.net", "upgrade-insecure-requests")
                .doesNotContain("naver", "'unsafe-eval'");
    }

    @Test
    void rejectsMapClientIdThatCouldBreakOutOfTheAttribute() {
        var environment = new MockEnvironment()
                .withProperty("my-cheongyak.frontend.kakao-maps-js-key", "\"><script>");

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
