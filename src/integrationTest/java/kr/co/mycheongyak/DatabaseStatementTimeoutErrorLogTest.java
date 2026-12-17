package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SQL 실행 시간 상한(10초)이 실제 요청에서 동작하는지 검사합니다. 상한이 없으면 잠금이 풀릴 때까지 요청이 묶입니다.
 * <p>Given 다른 DB 세션이 {@code announcement} 테이블을 잠금 → When 공고 상세 API 호출 →
 * Then 약 10초 뒤 500 INTERNAL_ERROR. 로그에는 요청 메서드·경로, {@code PSQLException}, SQLState 57014, 이 앱의 호출 위치만 남고
 * SQL 문장과 DB 오류 메시지는 남지 않습니다(#104).
 * <p>{@code DatabaseTimeoutIntegrationTest}는 상한을 1초로 바꿔 "설정이 전달되는지"만 보므로, 기본값 10초는 여기서 확인합니다.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DatabaseStatementTimeoutErrorLogTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** 잠금에 걸린 SQL을 약 10초 뒤 취소하는지, 로그에 원인 위치는 남고 SQL 문장은 남지 않는지 확인합니다. */
    @Test
    void cancelsBlockedStatementAfterConfiguredLimit(CapturedOutput output) throws Exception {
        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--my-cheongyak.jwt.issuer=test", "--my-cheongyak.jwt.audience=test",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64, "--spring.profiles.active=", "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080");
             var client = HttpClient.newHttpClient();
             var locker = DriverManager.getConnection(
                     POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            locker.setAutoCommit(false);
            try (var statement = locker.createStatement()) {
                statement.execute("lock table announcement in access exclusive mode");
            }

            long start = System.nanoTime();
            HttpResponse<String> response;
            try {
                response = client.send(HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + "/api/v1/announcements/1")).timeout(Duration.ofSeconds(25)).GET()
                        .build(), HttpResponse.BodyHandlers.ofString());
            } finally {
                locker.rollback();
            }
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(new JsonMapper().readTree(response.body()).path("code").asString())
                    .isEqualTo("INTERNAL_ERROR");
            // 10초 상한이면 10초 안팎입니다. 5초 미만이면 다른 원인으로 끊긴 것이고, 소켓 상한(30초)이나 무제한이면 길어집니다.
            assertThat(elapsedMillis).isBetween(9_000L, 15_000L);

            var logLine = output.getAll().lines().filter(line -> line.contains("Request GET")).findFirst()
                    .orElseThrow(() -> new AssertionError("요청 실패 로그가 없습니다:\n" + output.getAll()));
            // 57014는 "문장 취소" SQLState입니다. DB 메시지를 지우는 대신 이 코드로 원인을 구분합니다.
            assertThat(logLine).contains("Request GET /api/v1/announcements/1 failed with",
                            "(root cause org.postgresql.util.PSQLException, SQLState 57014)")
                    .doesNotContain(POSTGRES.getHost(), POSTGRES.getUsername(), "?");

            // #104: SQL 문장과 DB 오류 메시지는 어느 로그 줄에도 남지 않아야 합니다(Tomcat·Hibernate·예외 스택 포함).
            assertThat(output.getAll()).doesNotContain("select a1_0", "canceling statement due to user request",
                    "HHH000247", "Servlet.service() for servlet");
            // 원인 위치는 계속 찾을 수 있어야 합니다. 메시지 없이 메서드와 줄 번호만 남깁니다.
            assertThat(output.getAll()).contains(
                    "at kr.co.mycheongyak.housing.application.AnnouncementQueryService.getAnnouncement(");
        }
    }
}
