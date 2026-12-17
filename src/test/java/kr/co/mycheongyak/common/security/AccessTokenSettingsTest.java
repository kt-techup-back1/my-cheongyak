package kr.co.mycheongyak.common.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenSettingsTest {
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    /** 개발 환경은 설정 없이도 켜지고, 토큰 서명 키를 실행마다 새로 만드는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"local", "shared-dev", "development", "test"})
    void generatesAFreshKeyForEachDevelopmentRun(String profile) {
        var first = new AccessTokenSettings(environment(profile)).required();
        var second = new AccessTokenSettings(environment(profile)).required();

        assertThat(first.key().getEncoded()).hasSize(32).isNotEqualTo(second.key().getEncoded());
    }

    /** 운영에서 키 설정이 없으면 임시 키로 넘어가지 않고 시작에 실패하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "prod", "unknown"})
    void failsFastOutsideDevelopmentWithoutSettings(String profile) {
        assertThatThrownBy(() -> new AccessTokenSettings(environment(profile)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ACCESS_JWT_SECRET_BASE64");
    }

    /** 시연 환경에서는 토큰 기능이 아예 꺼지는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void leavesDemoWithoutTokens(String profiles) {
        var settings = new AccessTokenSettings(environment(profiles.split(",")));

        assertThat(settings.find()).isEmpty();
        assertThatThrownBy(settings::required).isInstanceOf(IllegalStateException.class);
    }

    /** 로그인을 연 시연 환경은 JWT 설정이 없어도 임시 키로 토큰을 발급하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void generatesTemporaryKeyForDemoWithSignInEnabled(String profiles) {
        var settings = new AccessTokenSettings(environment(profiles.split(","))
                .withProperty("my-cheongyak.auth.sign-in-enabled", "true"));

        assertThat(settings.find()).isPresent();
    }

    /** 설정한 키·발급자·대상을 그대로 쓰고, 문자열로 출력해도 키가 드러나지 않는지 확인합니다. */
    @Test
    void usesExplicitSettings() {
        var settings = new AccessTokenSettings(environment("local")
                .withProperty("my-cheongyak.jwt.issuer", "issuer")
                .withProperty("my-cheongyak.jwt.audience", "audience")
                .withProperty("my-cheongyak.jwt.secret-base64", KEY)).required();

        assertThat(settings.issuer()).isEqualTo("issuer");
        assertThat(settings.audience()).isEqualTo("audience");
        assertThat(settings.key().getEncoded()).isEqualTo(new byte[32]);
        assertThat(settings.toString()).doesNotContain(KEY);
    }

    /** 키 설정을 잘못 적으면(빈 값·형식 오류·짧은 키) 개발 환경에서도 시작에 실패하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "not-base64!", "c2hvcnQ="})
    void rejectsIncompleteOrInvalidSettingsEvenInDevelopment(String secret) {
        var environment = environment("local").withProperty("my-cheongyak.jwt.issuer", "issuer")
                .withProperty("my-cheongyak.jwt.audience", "audience")
                .withProperty("my-cheongyak.jwt.secret-base64", secret);

        assertThatThrownBy(() -> new AccessTokenSettings(environment)).isInstanceOf(IllegalStateException.class);
    }

    private static MockEnvironment environment(String... profiles) {
        var environment = new MockEnvironment();
        if (!profiles[0].isEmpty()) {
            environment.setActiveProfiles(profiles);
        }
        return environment;
    }
}
