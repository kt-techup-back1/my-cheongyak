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
 * 설정 파일 그대로의 문장 실행 상한(10초)이 실제 요청에서 동작하는지 Tomcat 경로까지 검사합니다.
 *
 * <p>Given 기본 설정으로 띄운 앱에서, 다른 DB 세션이 {@code announcement} 테이블에 배타 잠금을 건 상태 →
 * When 공고 상세 API를 호출(조회 SQL이 잠금 해제를 기다리며 멈춤) →
 * Then 약 10초 뒤 드라이버가 문장을 취소해 500 INTERNAL_ERROR로 끝나고, 로그에 요청 메서드·경로, 근본 원인
 * {@code PSQLException}, SQLState(57014), 이 앱의 호출 위치가 남습니다. SQL 문장과 DB 오류 메시지는 어느 로그에도 없습니다(#104).
 * 상한이 없으면 잠금이 풀릴 때까지 요청이 계속 묶입니다.
 *
 * <p>{@code DatabaseTimeoutIntegrationTest}는 상한을 1초로 덮어써 "설정이 드라이버에 전달되는 경로"만 보므로,
 * 이 테스트가 기본값 10초 자체와 요청·로그 흐름을 함께 보증합니다.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DatabaseStatementTimeoutErrorLogTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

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
