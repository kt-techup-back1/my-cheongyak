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
 * 서버 오류 로그에 SQL 문장·DB 오류 메시지를 남기는 두 로거의 설정을 프로필별로 검사합니다(Docker 불필요, #104).
 *
 * <p>Given 프로필 → When application.yml을 읽으면 → Then
 * <ul>
 *   <li>기본·shared-dev: Tomcat의 "Servlet.service() ... threw exception"(예외 메시지에 SQL 전체가 실림)과
 *       Hibernate의 JDBC 오류 로그(DB 오류 메시지가 실림)가 꺼져 있습니다. 원인 추적은 {@code ApiErrorController}가
 *       메시지 없이 남기는 SQLState와 호출 위치로 합니다.</li>
 *   <li>local: 내 PC의 개발 DB라 전체 스택이 필요하므로 두 로그를 기본 수준으로 되돌립니다.</li>
 * </ul>
 * 실제로 로그가 사라지는지는 {@code DatabaseStatementTimeoutErrorLogTest}가 확인합니다. 이 테스트가 실패하면
 * application.yml의 {@code logging.level} 아래 두 키를 확인하세요.
 */
class ErrorLogConfigTest {
    /**
     * Tomcat이 서블릿 예외를 남기는 로거({@code ContainerBase.[Tomcat].[localhost].[/]...})의 상위입니다. 엔진 이름이 앱 개수에 따라
     * [Tomcat-2]처럼 바뀌므로 이름 일부가 아니라 이 상위 로거에 지정합니다.
     */
    private static final String TOMCAT_SERVLET_ERRORS = "org.apache.catalina.core.ContainerBase";
    private static final String HIBERNATE_JDBC_ERRORS = "org.hibernate.orm.jdbc.error";

    @ParameterizedTest
    @ValueSource(strings = {"", "shared-dev"})
    void turnsOffLogsThatCarrySqlAndDatabaseMessages(String profile) {
        var levels = levels(profile.isEmpty() ? new String[0] : new String[] {profile});

        assertThat(levels).containsEntry(TOMCAT_SERVLET_ERRORS, "OFF").containsEntry(HIBERNATE_JDBC_ERRORS, "OFF");
    }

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
