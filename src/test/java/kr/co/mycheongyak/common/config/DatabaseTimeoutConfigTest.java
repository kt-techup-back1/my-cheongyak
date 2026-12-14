package kr.co.mycheongyak.common.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 모든 프로필에서 DB 대기 시간 상한이 설정돼 있는지 application.yml을 읽어 검사합니다(Docker 불필요).
 *
 * <p>Given 프로필(없음·local·shared-dev) → When 설정 읽기 → Then 연결 획득 5초, 문장 실행 10초, 소켓 읽기 30초.
 * 소켓 상한이 문장 상한보다 커야 "취소 요청 → 취소 응답"이 소켓 타임아웃보다 먼저 일어납니다.
 * 실패하면 application.yml의 {@code spring.datasource.hikari} 아래 값을 확인합니다.
 */
class DatabaseTimeoutConfigTest {
    private static final String HIKARI = "spring.datasource.hikari.";
    private static final String DRIVER = HIKARI + "data-source-properties.";

    @ParameterizedTest
    @ValueSource(strings = {"", "local", "shared-dev"})
    void everyProfileBoundsDatabaseWaits(String profile) {
        var environment = new StandardEnvironment();

        // 빈 문자열은 잘못된 프로필 이름이라 거부됩니다. "프로필 없음"은 인자를 생략해서 표현합니다.
        var profiles = profile.isEmpty() ? new String[0] : new String[] {profile};
        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null, profiles);

        assertThat(environment.getProperty(HIKARI + "connection-timeout", Integer.class)).isEqualTo(5000);
        int queryTimeout = environment.getProperty(DRIVER + "queryTimeout", Integer.class);
        int socketTimeout = environment.getProperty(DRIVER + "socketTimeout", Integer.class);
        assertThat(queryTimeout).isEqualTo(10);
        assertThat(socketTimeout).isGreaterThan(queryTimeout);
        // 기존에 있던 상세 오류 차단 설정이 새 설정과 함께 유지되는지도 확인합니다.
        assertThat(environment.getProperty(DRIVER + "logServerErrorDetail")).isEqualTo("false");
    }
}
