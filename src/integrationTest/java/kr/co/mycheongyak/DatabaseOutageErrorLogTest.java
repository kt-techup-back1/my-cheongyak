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
 * DB가 꺼졌을 때의 응답·로그·대기 시간을 실제 서버로 검사합니다.
 * <p>Given 기본 설정으로 띄운 앱에서 PostgreSQL 컨테이너를 중지 → When 공고 상세 API 호출 →
 * Then 고정 메시지의 500 INTERNAL_ERROR, 로그에는 요청 메서드·경로·근본 원인 타입 한 줄, 대기는 상한 5초(기본값 30초가 아님).
 * <p>{@code ApiErrorControllerTest}는 Tomcat이 넣는 요청 속성을 흉내 낸 것이라,
 * 실제 서버에서도 그 속성({@code ERROR_REQUEST_URI}·{@code ERROR_EXCEPTION})이 채워지는지는 이 테스트가 확인합니다.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DatabaseOutageErrorLogTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** DB가 꺼지면 30초씩 기다리지 않고 약 5초 만에 500을 주고, 원인을 추적할 로그를 남기되 접속 주소는 남기지 않는지 확인합니다. */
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
            assertThat(body.required("message").asString()).isEqualTo("요청을 처리하는 중 문제가 발생했습니다.");
            // 연결 대기 상한 5초가 적용되면 5.2초 안팎(실측)에 끝납니다. 기본값 30초였다면 이 범위를 크게 넘습니다.
            assertThat(elapsedMillis).isLessThan(12_000);

            var logLine = output.getAll().lines().filter(line -> line.contains("Request GET")).findFirst()
                    .orElseThrow(() -> new AssertionError("요청 실패 로그가 없습니다:\n" + output.getAll()));
            // 새 연결이 거부되면 ConnectException, 기존 연결이 끊기면 EOFException이 발생할 수 있습니다.
            // PostgreSQL이 종료를 알리는 오류를 보내면 PSQLException에 SQLState 57P01이 기록됩니다.
            String request = "Request GET /api/v1/announcements/1 failed with ";
            assertThat(logLine).contains(request).doesNotContain(POSTGRES.getHost(), POSTGRES.getUsername(), "?");
            // 컨테이너 중지로 소켓이 끊긴 경우에는 트랜잭션 생성 실패까지 함께 확인한다.
            if (logLine.contains("(root cause java.net.SocketException)")) {
                assertThat(logLine).contains(request + "org.springframework.transaction.CannotCreateTransactionException"
                        + " (root cause java.net.SocketException)");
            } else {
                assertThat(logLine).containsPattern("\\(root cause (java\\.net\\.ConnectException|java\\.io\\.EOFException"
                        + "|org\\.postgresql\\.util\\.PSQLException, SQLState 57P01)\\)");
            }
            // #104: Tomcat이 예외 메시지(접속 주소 등)를 담아 따로 남기는 로그는 없어야 합니다.
            assertThat(output.getAll()).doesNotContain("Servlet.service() for servlet");
        }
    }
}
