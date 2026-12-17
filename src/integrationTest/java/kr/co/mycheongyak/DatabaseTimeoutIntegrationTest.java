package kr.co.mycheongyak;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * application.yml의 DB 대기 시간 설정이 실제 연결 풀과 PostgreSQL 드라이버에 적용되는지 실제 DB로 검사합니다.
 * <p>연결을 기다리는 상한은 5초이고, 테스트 시간을 줄이려고 SQL 상한은 1초로 바꿔 5초짜리 SQL이 약 1초에 취소되는지 봅니다.
 * 설정 파일의 값 자체(10초)는 {@code DatabaseTimeoutConfigTest}가 검사합니다.
 */
@Testcontainers
class DatabaseTimeoutIntegrationTest {
    private static final String QUERY_CANCELED = "57014";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** 설정 파일의 DB 대기 시간 값이 연결 풀과 드라이버에 실제로 적용되는지 확인합니다. */
    @Test
    void appliesConfiguredWaitLimitsToPoolAndDriver() throws Exception {
        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--my-cheongyak.jwt.issuer=test", "--my-cheongyak.jwt.audience=test",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64, "--spring.profiles.active=", "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.datasource.hikari.data-source-properties.queryTimeout=1",
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080")) {
            var pool = (HikariDataSource) app.getBean(DataSource.class);
            assertThat(pool.getConnectionTimeout()).isEqualTo(5000);

            long start = System.nanoTime();
            assertThatThrownBy(() -> {
                try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                    statement.execute("select pg_sleep(5)");
                }
            }).isInstanceOfSatisfying(SQLException.class,
                    error -> assertThat(error.getSQLState()).isEqualTo(QUERY_CANCELED));
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(4_000);
        }
    }
}
