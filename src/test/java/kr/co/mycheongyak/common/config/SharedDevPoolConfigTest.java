package kr.co.mycheongyak.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공용 DB(shared-dev)에서만 연결 풀을 작게 두는지 application.yml을 읽어 검사합니다(Docker 불필요).
 *
 * <p>Given 프로필 → When 설정 읽기 → Then shared-dev는 최대 3개·최소 유휴 1개, 다른 프로필은 풀 크기를 정하지 않습니다.
 * 개인 계정은 DB에서 동시 접속 5개로 제한되므로 풀 최대값은 그 한도보다 작아야 합니다.
 * 실패하면 application.yml의 shared-dev 문서에 있는 {@code spring.datasource.hikari}를 확인합니다.
 */
class SharedDevPoolConfigTest {
    private static final String HIKARI = "spring.datasource.hikari.";
    private static final int ROLE_CONNECTION_LIMIT = 5;

    @Test
    void sharedDevKeepsSmallPoolBelowRoleConnectionLimit() {
        var environment = read("shared-dev");

        Integer max = environment.getProperty(HIKARI + "maximum-pool-size", Integer.class);
        assertThat(max).as("shared-dev 최대 풀 크기 설정").isNotNull();
        assertThat(max).isEqualTo(3).isLessThan(ROLE_CONNECTION_LIMIT);
        assertThat(environment.getProperty(HIKARI + "minimum-idle", Integer.class)).isEqualTo(1);
        // 풀 설정을 추가해도 DB 대기 상한이 유지되는지 함께 확인합니다.
        assertThat(environment.getProperty(HIKARI + "connection-timeout", Integer.class)).isEqualTo(5000);
    }

    @Test
    void otherProfilesDoNotOverridePoolSize() {
        for (String profile : new String[] {"local", "test"}) {
            var environment = read(profile);

            assertThat(environment.getProperty(HIKARI + "maximum-pool-size")).as(profile).isNull();
            assertThat(environment.getProperty(HIKARI + "minimum-idle")).as(profile).isNull();
        }
    }

    private static StandardEnvironment read(String profile) {
        var environment = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null, profile);
        return environment;
    }
}
