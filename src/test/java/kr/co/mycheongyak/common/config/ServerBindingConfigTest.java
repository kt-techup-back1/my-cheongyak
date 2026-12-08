package kr.co.mycheongyak.common.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 개인 API와 Swagger를 여는 개발 프로필이 내 PC 밖에서 접속되지 않는지 application.yml을 읽어 검사합니다(Docker 불필요).
 * 실패하면 application.yml에서 해당 프로필의 server.address를 확인합니다.
 */
class ServerBindingConfigTest {
    @ParameterizedTest
    @ValueSource(strings = {"local", "shared-dev"})
    void developerProfilesListenOnlyOnLoopback(String profile) {
        var environment = new StandardEnvironment();

        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null, profile);

        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
    }
}
