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
 * application.yml의 DB 대기 시간 설정이 실제 연결 풀과 PostgreSQL 드라이버에 반영되는지 실제 DB로 검사합니다.
 *
 * <p>Given 기본 설정으로 띄운 앱 → When 연결 풀 설정을 읽고, 상한(1초)을 넘기는 {@code pg_sleep(5)}를 실행 →
 * Then 풀의 연결 획득 상한은 5초이고, 문장은 약 1초 만에 취소(SQLState 57014)됩니다.
 *
 * <p>문장 상한은 테스트 시간을 줄이려고 1초로 덮어써서 "설정이 드라이버까지 전달되는 경로"를 확인합니다.
 * 설정 파일의 값 자체(10초)는 {@code DatabaseTimeoutConfigTest}가 검사합니다.
 */
@Testcontainers
class DatabaseTimeoutIntegrationTest {
    private static final String QUERY_CANCELED = "57014";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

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
