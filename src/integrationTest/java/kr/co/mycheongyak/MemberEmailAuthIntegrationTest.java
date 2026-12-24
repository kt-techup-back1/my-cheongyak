package kr.co.mycheongyak;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.text.Normalizer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 이메일 소유 확인과 비밀번호 재설정을 실제 서버와 PostgreSQL로 확인합니다(#181). 메일은 발송하지 않고 기록만 합니다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@Import(MemberEmailAuthIntegrationTest.MailRecorderConfig.class)
class MemberEmailAuthIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String PASSWORD = "fixture-password";
    private static final String NEW_PASSWORD = "fixture-changed-password";
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
        for (String policy : List.of("signup", "account", "auth", "reissue", "write", "read", "global",
                "email", "email-target", "token")) {
            properties.add("my-cheongyak.rate-limit.policies." + policy + ".requests", () -> 1000);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    MailRecorder mail;

    @Autowired
    @Qualifier("accountMailExecutor")
    ThreadPoolTaskExecutor mailExecutor;

    @LocalServerPort
    int port;

    @BeforeEach
    void clearMail() throws Exception {
        awaitMail();
        mail.sent.clear();
        mail.committedAtSend.clear();
        mail.result = new TransactionalMailSender.Accepted("fixture");
        mail.gate = new CountDownLatch(0);
    }

    /** 가입 여부와 관계없이 응답이 같고, 메일은 가입한 주소에만 가며 DB에는 토큰 해시만 남는지 확인합니다. */
    @Test
    void passwordResetRequestDoesNotRevealWhetherTheEmailIsRegistered() throws Exception {
        String email = member();
        String unknown = address();

        var registered = requestReset(email);
        var absent = requestReset(unknown);
        awaitMail();

        assertThat(registered.statusCode()).isEqualTo(202);
        assertThat(absent.statusCode()).isEqualTo(202);
        assertThat(absent.body()).isEqualTo(registered.body()).isEmpty();
        assertThat(registered.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(mail.sent).extracting(Mail::recipient).containsExactly(email);
        String token = token("reset-password");
        assertThat(jdbc.queryForObject("""
                select t.token_hash from member_one_time_token t join member m on m.id = t.member_id
                where m.email = ? and t.purpose = 'PASSWORD_RESET'
                """, byte[].class, email)).isEqualTo(sha256(token));
        assertThat(lifetime(email, "PASSWORD_RESET")).isEqualTo(Duration.ofMinutes(30));
    }

    /** 비밀번호가 없는 계정(외부 로그인 전용)에는 재설정 메일을 보내지 않고 같은 202를 돌려줍니다. */
    @Test
    void passwordResetSkipsAccountsWithoutAPassword() throws Exception {
        String email = address();
        jdbc.update("insert into member (email, created_at, updated_at) values (?, now(), now())", email);

        assertThat(requestReset(email).statusCode()).isEqualTo(202);
        awaitMail();

        assertThat(mail.sent).isEmpty();
    }

    /** 응답이 발송을 기다리지 않아 처리 시간으로 가입 여부를 알 수 없고, 커밋이 끝난 뒤에 발송하는지 확인합니다. */
    @Test
    void respondsBeforeTheMailIsSentAndSendsOnlyAfterCommit() throws Exception {
        String email = member();
        mail.gate = new CountDownLatch(1);
        try {
            assertThat(requestReset(email).statusCode()).isEqualTo(202);
        } finally {
            mail.gate.countDown();
        }
        awaitMail();

        assertThat(mail.committedAtSend).containsExactly(true);
    }

    /** 계정 조회도 응답 뒤에 해야 합니다. 요청 스레드에서 조회하면 가입한 주소만 늦어져 가입 여부가 드러납니다. */
    @Test
    void respondsWithoutWaitingForTheAccountRow() throws Exception {
        String email = member();
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            lockRow(holder, "select id from member where email = ? for update", email);
            var pending = HTTP.sendAsync(post("/auth/password-reset/request", Map.of("email", email)),
                    HttpResponse.BodyHandlers.ofString());
            try {
                assertThat(pending.get(3, TimeUnit.SECONDS).statusCode()).isEqualTo(202);
            } finally {
                holder.rollback();
            }
        }
        awaitMail();
    }

    /** 재설정 링크는 한 번만 성공하고, 성공하면 그 회원의 모든 로그인만 끊기는지 확인합니다. */
    @Test
    void passwordResetTokenIsConsumedOnceAndEndsEverySession() throws Exception {
        String email = member();
        var first = login(email, PASSWORD);
        var second = login(email, PASSWORD);
        var bystander = login(member(), PASSWORD);
        String token = resetToken(email);

        assertThat(confirmReset(token, NEW_PASSWORD).statusCode()).isEqualTo(204);
        var again = confirmReset(token, "fixture-third-password");

        assertInvalid(again);
        assertThat(loginStatus(email, PASSWORD)).isEqualTo(401);
        assertThat(loginStatus(email, NEW_PASSWORD)).isEqualTo(200);
        for (var session : List.of(first, second)) {
            assertThat(accessStatus(session)).isEqualTo(401);
            assertThat(reissueStatus(session)).isEqualTo(401);
        }
        assertThat(accessStatus(bystander)).isEqualTo(200);
        assertThat(jdbc.queryForObject("""
                select count(*) from member_session s join member m on m.id = s.member_id
                where m.email = ? and s.revoke_reason = 'PASSWORD_RESET'
                """, Long.class, email)).isEqualTo(2);
    }

    /** 새 요청으로 교체된 토큰, 만료된 토큰, 다른 용도의 토큰, 모르는 값은 모두 같은 400입니다. */
    @Test
    void rejectsReplacedExpiredForeignAndUnknownResetTokens() throws Exception {
        String email = member();
        String replaced = resetToken(email);
        String expired = resetToken(email);
        assertInvalid(confirmReset(replaced, NEW_PASSWORD));
        jdbc.update("""
                update member_one_time_token set created_at = now() - interval '2 hours',
                    expires_at = now() - interval '1 second'
                where member_id = (select id from member where email = ?)
                """, email);
        assertInvalid(confirmReset(expired, NEW_PASSWORD));

        String verification = verificationToken(login(email, PASSWORD));
        assertInvalid(confirmReset(verification, NEW_PASSWORD));
        assertInvalid(confirmReset("unknown", NEW_PASSWORD));
        assertInvalid(confirmReset("A".repeat(43), NEW_PASSWORD));

        assertThat(loginStatus(email, PASSWORD)).isEqualTo(200);
        assertThat(confirmVerification(verification).statusCode()).isEqualTo(204);
    }

    /** 새 비밀번호도 가입·로그인과 같은 NFC 정규화를 거치는지 확인합니다. */
    @Test
    void resetPasswordIsNormalizedLikeSignUp() throws Exception {
        String email = member();
        String composed = "비밀번호-fixture";

        assertThat(confirmReset(resetToken(email), Normalizer.normalize(composed, Normalizer.Form.NFD))
                .statusCode()).isEqualTo(204);

        assertThat(loginStatus(email, composed)).isEqualTo(200);
    }

    /** 같은 토큰을 동시에 내면 정확히 한 요청만 성공합니다. */
    @Test
    void onlyOneConcurrentResetSucceeds() throws Exception {
        String email = member();
        String token = resetToken(email);
        var request = post("/auth/password-reset/confirm",
                Map.of("token", token, "newPassword", NEW_PASSWORD));

        var responses = List.of(
                HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()),
                HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()),
                HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()));

        assertThat(responses.stream().map(CompletableFuture::join).map(HttpResponse::statusCode))
                .containsExactlyInAnyOrder(204, 400, 400);
    }

    /** 로그인과 같은 순서로 회원 행을 먼저 잠급니다. 회원 잠금을 기다리는 동안 토큰 행은 아직 잠겨 있지 않아야 합니다. */
    @Test
    void passwordResetLocksTheMemberRowBeforeTheToken() throws Exception {
        String email = member();
        String token = resetToken(email);
        CompletableFuture<HttpResponse<String>> pending;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            lockRow(holder, "select id from member where email = ? for update", email);
            pending = HTTP.sendAsync(post("/auth/password-reset/confirm",
                    Map.of("token", token, "newPassword", NEW_PASSWORD)), HttpResponse.BodyHandlers.ofString());
            awaitLockWait();

            try (Connection probe = dataSource.getConnection()) {
                probe.setAutoCommit(false);
                lockRow(probe, """
                        select t.id from member_one_time_token t where t.member_id =
                            (select id from member where email = ?) for update nowait
                        """, email);
                probe.rollback();
            }
            holder.rollback();
        }
        assertThat(pending.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
    }

    /** 세션 폐기가 실패하면 비밀번호 변경과 토큰 사용도 함께 되돌립니다. */
    @Test
    void passwordChangeRollsBackWhenSessionsCannotBeRevoked() throws Exception {
        String email = member();
        login(email, PASSWORD);
        String token = resetToken(email);
        jdbc.execute("""
                create function refuse_revoke() returns trigger language plpgsql as
                $$ begin raise exception 'refused'; end $$""");
        jdbc.execute("""
                create trigger refuse_revoke before update on member_session
                for each row execute function refuse_revoke()""");
        try {
            assertThat(confirmReset(token, NEW_PASSWORD).statusCode()).isEqualTo(500);
        } finally {
            jdbc.execute("drop trigger refuse_revoke on member_session");
            jdbc.execute("drop function refuse_revoke()");
        }

        assertThat(loginStatus(email, PASSWORD)).isEqualTo(200);
        assertThat(confirmReset(token, NEW_PASSWORD).statusCode()).isEqualTo(204);
    }

    /** 로그인한 회원의 가입 주소로만 링크를 보내고, 로그인 없이 링크의 토큰으로 한 번 확인되는지 확인합니다. */
    @Test
    void emailVerificationRecordsOwnershipOnce() throws Exception {
        String email = member();
        var session = login(email, PASSWORD);

        var requested = requestVerification(session);
        awaitMail();
        String token = token("verify-email");

        assertThat(requested.statusCode()).isEqualTo(202);
        assertThat(mail.sent).extracting(Mail::recipient).containsExactly(email);
        assertThat(lifetime(email, "EMAIL_VERIFICATION")).isEqualTo(Duration.ofHours(24));
        assertThat(verified(email)).isFalse();
        assertThat(confirmVerification(token).statusCode()).isEqualTo(204);
        assertThat(verified(email)).isTrue();
        assertInvalid(confirmVerification(token));
    }

    /** 다시 요청하면 이전 링크는 무효이고, 확인을 마친 계정에는 더 보내지 않습니다. */
    @Test
    void newVerificationRequestReplacesTheOldLinkAndStopsAfterVerification() throws Exception {
        String email = member();
        var session = login(email, PASSWORD);
        String old = verificationToken(session);
        String current = verificationToken(session);

        assertInvalid(confirmVerification(old));
        assertThat(confirmVerification(current).statusCode()).isEqualTo(204);
        mail.sent.clear();

        assertThat(requestVerification(session).statusCode()).isEqualTo(202);
        awaitMail();
        assertThat(mail.sent).isEmpty();
    }

    /** 만료된 확인 링크는 400이고 이메일은 미확인으로 남습니다. */
    @Test
    void rejectsExpiredVerificationToken() throws Exception {
        String email = member();
        String token = verificationToken(login(email, PASSWORD));
        jdbc.update("""
                update member_one_time_token set created_at = now() - interval '25 hours',
                    expires_at = now() - interval '1 second'
                where member_id = (select id from member where email = ?)
                """, email);

        assertInvalid(confirmVerification(token));
        assertThat(verified(email)).isFalse();
    }

    /** 로그인하지 않으면 확인 메일을 요청할 수 없습니다. */
    @Test
    void verificationRequestRequiresALogin() throws Exception {
        var response = send(request("/auth/email-verification/request")
                .POST(HttpRequest.BodyPublishers.noBody()).build());

        assertThat(response.statusCode()).isEqualTo(401);
    }

    /** 발송 실패는 응답에 드러내지 않고 실패로만 기록하며, 로그에 주소와 토큰을 남기지 않습니다. */
    @Test
    void mailFailureIsLoggedAsFailureWithoutPersonalData(CapturedOutput output) throws Exception {
        String email = member();
        mail.result = TransactionalMailSender.Failure.RETRYABLE_FAILURE;

        assertThat(requestReset(email).statusCode()).isEqualTo(202);
        awaitMail();

        assertThat(output.getAll())
                .contains("계정 메일 발송 실패", "RETRYABLE_FAILURE")
                .doesNotContain(email, token("reset-password"));
    }

    private String member() throws Exception {
        String email = address();
        var response = send(post("/auth/signup", Map.of("email", email, "password", PASSWORD,
                "notificationChoice", Map.of("inApp", false, "email", false))));
        assertThat(response.statusCode()).isEqualTo(201);
        return email;
    }

    private static String address() {
        return "mail-" + UUID.randomUUID() + "@example.test";
    }

    private record Session(String access, String refresh) {
    }

    private Session login(String email, String password) throws Exception {
        var response = send(post("/auth/login", Map.of("email", email, "password", password)));
        assertThat(response.statusCode()).isEqualTo(200);
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        return new Session(JSON.readTree(response.body()).path("accessToken").asString(),
                cookie.substring(0, cookie.indexOf(';')));
    }

    private int loginStatus(String email, String password) throws Exception {
        return send(post("/auth/login", Map.of("email", email, "password", password))).statusCode();
    }

    private int accessStatus(Session session) throws Exception {
        return send(request("/interests").header("Authorization", "Bearer " + session.access()).GET().build())
                .statusCode();
    }

    private int reissueStatus(Session session) throws Exception {
        return send(request("/auth/reissue").header("Origin", ORIGIN).header("Cookie", session.refresh())
                .POST(HttpRequest.BodyPublishers.noBody()).build()).statusCode();
    }

    private HttpResponse<String> requestReset(String email) throws Exception {
        return send(post("/auth/password-reset/request", Map.of("email", email)));
    }

    private HttpResponse<String> confirmReset(String token, String password) throws Exception {
        return send(post("/auth/password-reset/confirm", Map.of("token", token, "newPassword", password)));
    }

    private HttpResponse<String> requestVerification(Session session) throws Exception {
        return send(request("/auth/email-verification/request")
                .header("Authorization", "Bearer " + session.access())
                .POST(HttpRequest.BodyPublishers.noBody()).build());
    }

    private HttpResponse<String> confirmVerification(String token) throws Exception {
        return send(post("/auth/email-verification/confirm", Map.of("token", token)));
    }

    private String resetToken(String email) throws Exception {
        mail.sent.clear();
        assertThat(requestReset(email).statusCode()).isEqualTo(202);
        awaitMail();
        return token("reset-password");
    }

    private String verificationToken(Session session) throws Exception {
        mail.sent.clear();
        assertThat(requestVerification(session).statusCode()).isEqualTo(202);
        awaitMail();
        return token("verify-email");
    }

    /** 마지막 메일의 해시 링크에서 토큰을 꺼냅니다. */
    private String token(String screen) {
        assertThat(mail.sent).isNotEmpty();
        var link = Pattern.compile(Pattern.quote(ORIGIN + "/#" + screen + "/") + "([A-Za-z0-9_-]{43})(?![A-Za-z0-9_-])")
                .matcher(mail.sent.getLast().message());
        assertThat(link.find()).as("링크 형식").isTrue();
        return link.group(1);
    }

    private Duration lifetime(String email, String purpose) {
        return Duration.ofSeconds(jdbc.queryForObject("""
                select extract(epoch from t.expires_at - t.created_at)::bigint
                from member_one_time_token t join member m on m.id = t.member_id
                where m.email = ? and t.purpose = ?
                """, Long.class, email, purpose));
    }

    private boolean verified(String email) {
        return jdbc.queryForObject("select email_verified_at is not null from member where email = ?",
                Boolean.class, email);
    }

    private static void assertInvalid(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_REQUEST");
    }

    private static byte[] sha256(String value) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static void lockRow(Connection connection, String sql, String email) throws Exception {
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, email);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }
        }
    }

    private void awaitLockWait() throws InterruptedException {
        for (int attempt = 0; attempt < 500; attempt++) {
            if (jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type = 'Lock'",
                    Long.class) > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("재설정 요청이 회원 행 잠금을 기다리지 않았습니다.");
    }

    /**
     * 요청 뒤에 이어지는 백그라운드 작업(토큰 발급·발송)이 모두 끝날 때까지 기다립니다.
     * 모든 스레드가 표지 작업에 동시에 도착하면 앞선 작업은 끝난 상태입니다.
     * 풀의 작업 수는 근삿값이라 끝나기 전에도 같아지므로 쓰지 않습니다.
     */
    private void awaitMail() throws Exception {
        int workers = mailExecutor.getThreadPoolExecutor().getCorePoolSize();
        var idle = new CyclicBarrier(workers + 1);
        for (int worker = 0; worker < workers; worker++) {
            mailExecutor.execute(() -> {
                try {
                    idle.await(10, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            });
        }
        idle.await(5, TimeUnit.SECONDS);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path));
    }

    private HttpRequest post(String path, Map<String, ?> body) {
        return request(path).header("Origin", ORIGIN).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    record Mail(String recipient, String subject, String message) {
    }

    static class MailRecorder implements TransactionalMailSender {
        final List<Mail> sent = new CopyOnWriteArrayList<>();
        final List<Boolean> committedAtSend = new CopyOnWriteArrayList<>();
        volatile Result result;
        volatile CountDownLatch gate = new CountDownLatch(0);
        private final JdbcTemplate jdbc;

        MailRecorder(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public Result send(String idempotencyKey, String recipient, String subject, String message) {
            try {
                if (!gate.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("발송 대기 시간 초과");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
            // 발송 스레드의 새 연결에서 토큰이 보이면 발급 트랜잭션이 이미 커밋된 것입니다.
            committedAtSend.add(jdbc.queryForObject("""
                    select count(*) from member_one_time_token t join member m on m.id = t.member_id
                    where m.email = ?""", Long.class, recipient) > 0);
            sent.add(new Mail(recipient, subject, message));
            return result;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MailRecorderConfig {
        @Bean
        @Primary
        MailRecorder mailRecorder(JdbcTemplate jdbc) {
            return new MailRecorder(jdbc);
        }
    }
}
