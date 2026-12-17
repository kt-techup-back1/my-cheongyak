package kr.co.mycheongyak.common.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/** 개발 프로필(개인 API·Swagger가 열림)이 내 PC 밖에서 접속되지 않는지 application.yml로 검사합니다. 실패하면 server.address를 확인합니다. */
class ServerBindingConfigTest {
    /** local·shared-dev 서버는 내 PC에서만 접속되는지 확인합니다. 같은 네트워크의 다른 사람이 개발 API를 열 수 없어야 합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"local", "shared-dev"})
    void developerProfilesListenOnlyOnLoopback(String profile) {
        var environment = new StandardEnvironment();

        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null, profile);

        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
    }
}
