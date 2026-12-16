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
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Tomcat 오류 디스패치를 거친 500 로그와 DB 연결 대기 상한을 끝에서 끝까지 검사합니다.
 *
 * <p>Given 기본 설정으로 띄운 앱에서 PostgreSQL 컨테이너를 중지 → When 공고 상세 API를 호출 →
 * Then 응답은 고정 메시지의 500 INTERNAL_ERROR이고, 콘솔 로그에 요청 메서드·경로·근본 원인 타입이 한 줄로 남고,
 * 연결 획득 상한(5초)이 적용돼 기본값(30초)보다 훨씬 빨리 끝납니다. 로그에 예외 메시지(접속 주소 등)는 남지 않습니다.
 *
 * <p>단위 테스트({@code ApiErrorControllerTest})는 Tomcat이 채우는 요청 속성을 흉내 낸 것이라, 이 테스트가
 * 실제 속성({@code ERROR_REQUEST_URI}·{@code ERROR_EXCEPTION})이 기대대로 채워지는지 보증합니다.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DatabaseOutageErrorLogTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @Test
    void logsFailedRequestAndFailsFastWhenDatabaseIsDown(CapturedOutput output) throws Exception {
        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--my-cheongyak.jwt.issuer=test", "--my-cheongyak.jwt.audience=test",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64, "--spring.profiles.active=", "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080");
             var client = HttpClient.newHttpClient()) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            POSTGRES.stop();

            long start = System.nanoTime();
            var response = client.send(HttpRequest.newBuilder(URI.create(
                    "http://localhost:" + port + "/api/v1/announcements/1")).timeout(Duration.ofSeconds(20)).GET()
                    .build(), HttpResponse.BodyHandlers.ofString());
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

            assertThat(response.statusCode()).as("body=%s", response.body()).isEqualTo(500);
            var body = new JsonMapper().readTree(response.body());
            assertThat(body.path("code").asString()).isEqualTo("INTERNAL_ERROR");
            // 연결 대기 상한 5초가 적용되면 5.2초 안팎(실측)에 끝납니다. 기본값 30초였다면 이 범위를 크게 넘습니다.
            assertThat(elapsedMillis).isLessThan(12_000);

            var logLine = output.getAll().lines().filter(line -> line.contains("Request GET")).findFirst()
                    .orElseThrow(() -> new AssertionError("요청 실패 로그가 없습니다:\n" + output.getAll()));
            // 새 연결이 거부되면 ConnectException, 기존 연결이 끊기면 EOFException이 발생할 수 있습니다.
            // PostgreSQL이 종료를 알리는 오류를 보내면 PSQLException에 SQLState 57P01이 기록됩니다.
            assertThat(logLine).contains("Request GET /api/v1/announcements/1 failed with")
                    .containsPattern("\\(root cause (java\\.net\\.ConnectException|java\\.io\\.EOFException"
                            + "|org\\.postgresql\\.util\\.PSQLException, SQLState 57P01)\\)")
                    .doesNotContain(POSTGRES.getHost(), POSTGRES.getUsername(), "?");
            // #104: Tomcat이 예외 메시지(접속 주소 등)를 담아 따로 남기는 로그는 없어야 합니다.
            assertThat(output.getAll()).doesNotContain("Servlet.service() for servlet");
        }
    }
}
