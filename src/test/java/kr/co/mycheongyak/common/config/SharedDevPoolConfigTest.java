package kr.co.mycheongyak.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/** 공용 DB(shared-dev)에서만 DB 연결 수를 작게 두는지 application.yml로 검사합니다. 실패하면 shared-dev 구역의 {@code spring.datasource.hikari}를 확인합니다. */
class SharedDevPoolConfigTest {
    private static final String HIKARI = "spring.datasource.hikari.";
    private static final int ROLE_CONNECTION_LIMIT = 5;

    /** 공용 DB 접속 수가 개인 계정 한도(5개)를 넘지 않게 연결을 최대 3개로 두는지 확인합니다. */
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

    /** 공용 DB용 작은 연결 수 설정이 다른 환경에까지 적용되지 않는지 확인합니다. */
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
