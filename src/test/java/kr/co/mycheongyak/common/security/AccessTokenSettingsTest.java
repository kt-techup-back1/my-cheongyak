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

    @ParameterizedTest
    @ValueSource(strings = {"local", "shared-dev", "development", "test"})
    void generatesAFreshKeyForEachDevelopmentRun(String profile) {
        var first = new AccessTokenSettings(environment(profile)).required();
        var second = new AccessTokenSettings(environment(profile)).required();

        assertThat(first.key().getEncoded()).hasSize(32).isNotEqualTo(second.key().getEncoded());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "prod", "unknown"})
    void failsFastOutsideDevelopmentWithoutSettings(String profile) {
        assertThatThrownBy(() -> new AccessTokenSettings(environment(profile)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ACCESS_JWT_SECRET_BASE64");
    }

    @ParameterizedTest
    @ValueSource(strings = {"demo", "development,demo"})
    void leavesDemoWithoutTokens(String profiles) {
        var settings = new AccessTokenSettings(environment(profiles.split(",")));

        assertThat(settings.find()).isEmpty();
        assertThatThrownBy(settings::required).isInstanceOf(IllegalStateException.class);
    }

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
