package kr.co.mycheongyak.common.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 서버 오류 로그에 SQL·DB 오류 메시지를 남기는 두 로그 설정을 프로필별로 검사합니다(Docker 불필요, #104).
 * <p>끈 대신 원인은 {@code ApiErrorController}가 남기는 SQLState와 호출 위치로 추적합니다.
 * 실패하면 application.yml의 {@code logging.level} 아래 두 키를 확인합니다.
 * 실제로 로그가 안 남는지는 {@code DatabaseStatementTimeoutErrorLogTest}가 확인합니다.
 */
class ErrorLogConfigTest {
    /** Tomcat이 서블릿 예외를 남기는 로거의 상위 이름에 지정합니다. 하위 이름의 엔진 번호([Tomcat-2] 등)는 실행마다 바뀔 수 있습니다. */
    private static final String TOMCAT_SERVLET_ERRORS = "org.apache.catalina.core.ContainerBase";
    private static final String HIBERNATE_JDBC_ERRORS = "org.hibernate.orm.jdbc.error";

    /** 기본·shared-dev에서 SQL과 DB 오류 메시지를 통째로 찍는 로그가 꺼져 있는지 확인합니다. 개인정보가 로그에 남는 것을 막습니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "shared-dev"})
    void turnsOffLogsThatCarrySqlAndDatabaseMessages(String profile) {
        var levels = levels(profile.isEmpty() ? new String[0] : new String[] {profile});

        assertThat(levels).containsEntry(TOMCAT_SERVLET_ERRORS, "OFF").containsEntry(HIBERNATE_JDBC_ERRORS, "OFF");
    }

    /** 내 PC(local)에서는 디버깅에 필요한 전체 오류 로그가 켜져 있는지 확인합니다. */
    @Test
    void localKeepsFullErrorLogsForDevelopment() {
        var levels = levels("local");

        assertThat(levels).containsEntry(TOMCAT_SERVLET_ERRORS, "ERROR").containsEntry(HIBERNATE_JDBC_ERRORS, "WARN");
    }

    private static Map<String, String> levels(String... profiles) {
        var environment = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null, profiles);
        return Binder.get(environment).bind("logging.level", Bindable.mapOf(String.class, String.class))
                .orElseThrow(() -> new AssertionError("logging.level 설정이 없습니다."));
    }
}
