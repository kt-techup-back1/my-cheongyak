package kr.co.mycheongyak;

import com.zaxxer.hikari.HikariDataSource;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

/** 상한 1에서 추천·자격 요약·대시보드 후보 분석이 자리를 함께 쓰는지 확인합니다(#387, #194). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "my-cheongyak.rate-limit.max-concurrent-analyses=1")
@ActiveProfiles("test")
@Testcontainers
class ConcurrentAnalysisLimitApiTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        FirstIntegrationTest.configure(registry, POSTGRES, true);
    }

    @MockitoSpyBean MemberEligibilityService summaries;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
    }

    @Test
    void occupiedSlotRejectsBothAnalysesButNotAnnouncementReads() throws Exception {
        String token = token();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(summaries).summarize(any());
        var first = HTTP.sendAsync(summary(token), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();

            for (var request : new HttpRequest[]{summary(token), recommendation(token)}) {
                var rejected = send(request);
                assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
                assertThat(rejected.body()).contains("\"code\":\"RATE_LIMITED\"");
                assertThat(rejected.headers().firstValue("Retry-After")).contains("1");
                assertThat(rejected.headers().allValues("Cache-Control")).contains("no-store");
            }
            assertThat(send(get("/announcements")).statusCode()).isEqualTo(200);
            assertThat(send(get("/announcements/1024")).statusCode()).isEqualTo(200);
            // 인증에 실패한 요청과 HEAD는 자리를 찾지 않으므로 429가 아닙니다.
            assertThat(send(summary(null)).statusCode()).isEqualTo(401);
            var head = HttpRequest.newBuilder(uri("/recommendations")).method("HEAD", HttpRequest.BodyPublishers.noBody());
            assertThat(send(head.build()).statusCode()).isEqualTo(404);
        } finally {
            release.countDown();
        }

        assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        var after = send(recommendation(token));
        assertThat(after.statusCode()).as(after.body()).isEqualTo(200);
    }

    @Test
    void waitingRequestHoldsNoDatabaseConnectionAndRunsWhenTheSlotFrees(@Autowired DataSource dataSource)
            throws Exception {
        String token = token();
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).doAnswer(invocation -> invocation.callRealMethod()).when(summaries).summarize(any());
        var first = HTTP.sendAsync(summary(token), HttpResponse.BodyHandlers.ofString());
        CompletableFuture<HttpResponse<String>> second;
        try {
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
            second = HTTP.sendAsync(recommendation(token), HttpResponse.BodyHandlers.ofString());
            awaitSlotWaiter();

            assertThat(pool.getActiveConnections()).isZero();
        } finally {
            release.countDown();
        }

        assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    }

    @Test
    void occupiedSlotRejectsDashboardAnalysisButAllowsDashboardWithoutInput() throws Exception {
        long memberWithInput = member();
        jdbc.update("insert into member_profile (member_id, revision, updated_at, marital_status) "
                + "values (?, 0, now(), 'SINGLE')", memberWithInput);
        String withInput = FirstIntegrationTest.sessionToken(jdbc, memberWithInput, "USER");
        String withoutInput = token();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(summaries).summarize(any());
        var held = HTTP.sendAsync(summary(withoutInput), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();

            var rejected = send(dashboard(withInput));
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
            assertThat(rejected.body()).contains("\"code\":\"RATE_LIMITED\"");
            assertThat(rejected.headers().firstValue("Retry-After")).hasValue("1");
            assertThat(rejected.headers().allValues("Cache-Control")).contains("no-store");
            for (var request : new HttpRequest[]{dashboard(withoutInput), get("/dashboard")}) {
                var available = send(request);
                assertThat(available.statusCode()).as(available.body()).isEqualTo(200);
                assertThat(available.body()).contains("\"candidateCount\":0", "\"profileComplete\":false");
                assertThat(available.headers().firstValue("Retry-After")).isEmpty();
            }
        } finally {
            release.countDown();
        }
        assertThat(held.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(send(dashboard(withInput)).statusCode()).isEqualTo(200);
    }

    /** 서버 요청 스레드가 자리를 기다리는 상태가 될 때까지 확인합니다. */
    private static void awaitSlotWaiter() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Thread.getAllStackTraces().entrySet().stream().noneMatch(thread ->
                thread.getKey().getState() == Thread.State.TIMED_WAITING
                        && Arrays.stream(thread.getValue()).anyMatch(frame ->
                        frame.getClassName().equals(Semaphore.class.getName())))) {
            assertThat(System.nanoTime()).as("자리를 기다리는 요청이 없습니다.").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    @Test
    void slotReturnsAfterTheAnalysisFails() throws Exception {
        String token = token();
        doThrow(new IllegalStateException("판정 실패")).when(summaries).summarize(any());
        assertThat(send(summary(token)).statusCode()).isEqualTo(500);

        var next = send(recommendation(token));

        assertThat(next.statusCode()).as(next.body()).isEqualTo(200);
    }

    private String token() throws Exception {
        return FirstIntegrationTest.sessionToken(jdbc, member(), "USER");
    }

    private long member() {
        return jdbc.queryForObject(
                "insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
    }

    private HttpRequest dashboard(String token) {
        return HttpRequest.newBuilder(uri("/dashboard")).header("Authorization", "Bearer " + token).build();
    }

    private HttpRequest summary(String token) {
        return post("/eligibility/summary", token, HttpRequest.BodyPublishers.noBody());
    }

    private HttpRequest recommendation(String token) {
        return post("/recommendations", token, HttpRequest.BodyPublishers.ofString("{\"scope\":\"ALL\"}"));
    }

    private HttpRequest post(String path, String token, HttpRequest.BodyPublisher body) {
        var request = HttpRequest.newBuilder(uri(path)).header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json").POST(body);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.build();
    }

    private HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).build();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + "/api/v1" + path);
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
