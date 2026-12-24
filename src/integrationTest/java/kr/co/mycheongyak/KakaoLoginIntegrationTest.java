package kr.co.mycheongyak;

import com.nimbusds.jwt.SignedJWT;
import io.micrometer.core.instrument.MeterRegistry;
import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import kr.co.mycheongyak.member.account.application.KakaoIdentityProvider.Identity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** 카카오 로그인·가입·계정 연결과 탈퇴 뒤 연결 해제를 실제 서버와 PostgreSQL로 확인합니다(#180). 카카오는 대역입니다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith({AwaitStartupRecovery.class, OutputCaptureExtension.class})
@Import({FakeKakaoIdentityProvider.Config.class, KakaoLoginIntegrationTest.MailConfig.class})
class KakaoLoginIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String PASSWORD = "fixture-password";
    private static final String TX = "mycheongyak_kakao_tx";
    private static final String REFRESH = "mycheongyak_refresh";
    private static final String SIGNED_IN = ORIGIN + "/account?kakao=signed-in";
    private static final String SIGNUP_REQUIRED = ORIGIN + "/signup?kakao=signup-required";
    private static final String LINK_REQUIRED = ORIGIN + "/account?kakao=link-required";
    private static final String FAILED = ORIGIN + "/account?kakao=failed";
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
        for (String policy : List.of("signup", "account", "auth", "reissue", "write", "read", "global", "external",
                "kakao-service")) {
            properties.add("my-cheongyak.rate-limit.policies." + policy + ".requests", () -> 1000);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    FakeKakaoIdentityProvider kakao;

    @Autowired
    LinkMailRecorder mail;

    @Autowired
    MeterRegistry meters;

    @LocalServerPort
    int port;

    @BeforeEach
    void reset() {
        kakao.reset();
        mail.sent.clear();
    }

    /** 시작하면 DB에는 해시만 남고, state는 카카오 주소에, 결속 값은 이 브라우저의 쿠키에만 있는지 확인합니다. */
    @Test
    void startStoresOnlyHashesAndBindsTheBrowser() throws Exception {
        var response = send(request("/auth/kakao?mode=SIGNUP&notifyInApp=true&notifyEmail=false").GET().build());

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        String location = location(response);
        String cookie = setCookie(response, TX);
        assertThat(cookie).contains("Path=/api/v1/auth/kakao", "Max-Age=600", "Secure", "HttpOnly", "SameSite=Lax")
                .doesNotContain("Domain=");
        String state = location.substring(location.indexOf("state=") + 6);
        String binding = value(cookie);
        assertThat(state).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(binding);
        assertThat(jdbc.queryForMap("""
                select browser_binding_hash = ? as bound, mode, notify_in_app, notify_email, status, consumed_at,
                    extract(epoch from expires_at - created_at)::int as lifetime
                from kakao_login_transaction where state_hash = ?
                """, sha256(binding), sha256(state)))
                .containsEntry("bound", true).containsEntry("mode", "SIGNUP").containsEntry("notify_in_app", true)
                .containsEntry("notify_email", false).containsEntry("status", "PENDING")
                .containsEntry("consumed_at", null).containsEntry("lifetime", 600);
    }

    /** 가입 화면에서 시작하면 새 회원과 고른 알림 설정을 만들고 KAKAO 세션으로 로그인합니다. */
    @Test
    void signupCreatesAMemberWithChosenSettingsAndSignsIn() throws Exception {
        String subject = subject();
        String email = address();
        var tx = startSignup(true, true);

        var response = callback(tx, code(subject, email.toUpperCase(Locale.ROOT), true));

        assertThat(location(response)).isEqualTo(SIGNED_IN);
        assertThat(setCookie(response, REFRESH)).contains("Path=/api/v1/auth;", "Max-Age=1209600", "HttpOnly", "Secure");
        assertThat(setCookie(response, TX)).startsWith(TX + "=;").contains("Max-Age=0", "Path=/api/v1/auth/kakao");
        long member = linkedMember(subject);
        assertThat(jdbc.queryForMap("select email, password_hash, role, email_verified_at from member where id = ?",
                member)).containsEntry("email", email).containsEntry("password_hash", null)
                .containsEntry("role", "USER").containsEntry("email_verified_at", null);
        assertThat(settings(member)).isEqualTo(Map.of("IN_APP", 6L, "EMAIL", 6L));
        assertThat(jdbc.queryForObject("select auth_method from member_session where member_id = ?", String.class,
                member)).isEqualTo("KAKAO");
        assertThat(status(tx)).isEqualTo("COMPLETED");
        assertThat(kakao.calledInsideTransaction).isEmpty();
        // 화면은 재발급으로 Access를 받습니다.
        assertThat(memberId(access(value(setCookie(response, REFRESH))))).isEqualTo(member);
    }

    /** 이메일이 없거나 카카오가 확인하지 않은 주소는 저장하지 않고, 이메일 수신을 골랐어도 꺼진 채로 만듭니다. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"-, false", "unverified, false", "'  ', true", "not-an-address, true"})
    void signupWithoutAVerifiedEmailKeepsTheAddressEmpty(String email, boolean verified) throws Exception {
        String subject = subject();
        String address = "unverified".equals(email) ? address() : email;

        var response = callback(startSignup(false, true), code(subject, address, verified));

        assertThat(location(response)).isEqualTo(SIGNED_IN);
        long member = linkedMember(subject);
        assertThat(jdbc.queryForObject("select email from member where id = ?", String.class, member)).isNull();
        assertThat(settings(member)).isEqualTo(Map.of("IN_APP", 0L, "EMAIL", 0L));
    }

    /** 로그인 화면에서 시작한 미가입자는 회원을 만들지 않고 가입 화면으로 보냅니다. */
    @Test
    void loginByAnUnknownKakaoAccountGoesToSignupWithoutCreatingAMember() throws Exception {
        long before = members();
        var tx = startLogin();

        var response = callback(tx, code(subject(), address(), true));

        assertThat(location(response)).isEqualTo(SIGNUP_REQUIRED);
        assertNoSession(response);
        assertThat(members()).isEqualTo(before);
        assertThat(status(tx)).isEqualTo("FAILED");
    }

    /** 연결된 회원은 어느 화면에서 시작해도, 카카오 이메일이 바뀌어도 회원번호로 로그인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"LOGIN", "SIGNUP"})
    void linkedMemberSignsInBySubjectOnly(String mode) throws Exception {
        String subject = subject();
        callback(startSignup(true, false), code(subject, null, false));
        long member = linkedMember(subject);
        String someoneElse = member();
        long before = members();

        var response = callback("LOGIN".equals(mode) ? startLogin() : startSignup(false, false),
                code(subject, someoneElse, true));

        assertThat(location(response)).isEqualTo(SIGNED_IN);
        assertThat(memberId(access(value(setCookie(response, REFRESH))))).isEqualTo(member);
        assertThat(members()).isEqualTo(before);
        assertThat(settings(member)).isEqualTo(Map.of("IN_APP", 6L, "EMAIL", 0L));
    }

    /** 이메일이 같아도 자동으로 연결·로그인하지 않고, 비밀번호로 재인증한 회원이 동의해야 연결됩니다. */
    @ParameterizedTest
    @CsvSource({"LOGIN, true", "SIGNUP, true", "LOGIN, false"})
    void sameEmailIsLinkedOnlyAfterReauthentication(String mode, boolean kakaoVerified) throws Exception {
        String email = member();
        String subject = subject();
        var tx = "LOGIN".equals(mode) ? startLogin() : startSignup(true, true);

        var response = callback(tx, code(subject, email, kakaoVerified));

        assertThat(location(response)).isEqualTo(LINK_REQUIRED);
        assertNoSession(response);
        assertThat(value(setCookie(response, TX))).isEqualTo(tx.binding());
        assertThat(setCookie(response, TX)).contains("Max-Age=600");
        assertThat(status(tx)).isEqualTo("LINK_PENDING");
        assertThat(links(subject)).isZero();
        assertThat(jdbc.queryForObject("""
                select expires_at between now() + interval '9 minutes' and now() + interval '10 minutes'
                from kakao_login_transaction where state_hash = ?""", Boolean.class, sha256(tx.state()))).isTrue();

        var linked = link(login(email), tx.binding());

        assertThat(linked.statusCode()).as(linked.body()).isEqualTo(204);
        assertThat(linked.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(setCookie(linked, TX)).startsWith(TX + "=;").contains("Max-Age=0", "Path=/api/v1/auth/kakao");
        assertThat(status(tx)).isEqualTo("COMPLETED");
        assertThat(links(subject)).isOne();
        assertThat(location(callback(startLogin(), code(subject, email, true)))).isEqualTo(SIGNED_IN);
        verifyError(link(login(email), tx.binding()), 409, "STATE_CONFLICT");
    }

    /** 가입 주소가 확인된 회원에게만, 커밋한 뒤 연결 안내 메일을 보냅니다. */
    @Test
    void linkNotifiesOnlyMembersWithAVerifiedAddress() throws Exception {
        String unverified = member();
        String verified = member();
        jdbc.update("update member set email_verified_at = now() where email = ?", verified);
        for (String email : List.of(unverified, verified)) {
            assertThat(link(login(email), pendingLink(email, subject()).binding()).statusCode()).isEqualTo(204);
        }

        var sent = mail.sent.poll(10, TimeUnit.SECONDS);
        assertThat(sent).isNotNull();
        assertThat(sent.recipient()).isEqualTo(verified);
        assertThat(sent.subject()).contains("카카오");
        assertThat(sent.linked()).isTrue();
        // 순서대로 발송 대기열에 넣으므로 미확인 회원의 메일이 있었다면 이미 도착했습니다.
        assertThat(mail.sent.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    /** 재인증하지 않은 세션과 결속을 입증하지 못한 요청은 403이고 거래를 바꾸지 않습니다. */
    @Test
    void linkRejectsUnprovenRequestsWithoutTouchingTheTransaction() throws Exception {
        String email = member();
        String subject = subject();
        var tx = pendingLink(email, subject);
        String recent = login(email);
        String old = login(email);
        jdbc.update("update member_session set created_at = now() - interval '301 seconds' where id = ?", sessionId(old));
        String byKakao = login(email);
        jdbc.update("update member_session set auth_method = 'KAKAO' where id = ?", sessionId(byKakao));

        verifyError(link(old, tx.binding()), 403, "ACCESS_DENIED");
        verifyError(link(byKakao, tx.binding()), 403, "ACCESS_DENIED");
        verifyError(link(recent, null), 403, "ACCESS_DENIED");
        verifyError(link(recent, "short"), 403, "ACCESS_DENIED");
        verifyError(link(recent, startLogin().binding()), 403, "ACCESS_DENIED");
        verifyError(link(login(member()), tx.binding()), 403, "ACCESS_DENIED");
        verifyError(link(null, tx.binding()), 401, "AUTHENTICATION_REQUIRED");
        verifyError(send(linkRequest(recent, tx.binding(), "{\"consent\":false}", ORIGIN)), 400, "INVALID_REQUEST");
        verifyError(send(linkRequest(recent, tx.binding(), "{\"consent\":true}", "http://other.example.test")), 403,
                "REQUEST_ORIGIN_REJECTED");

        assertThat(status(tx)).isEqualTo("LINK_PENDING");
        assertThat(links(subject)).isZero();
        assertThat(link(recent, tx.binding()).statusCode()).isEqualTo(204);
    }

    /** 재발급은 세션 생성 시각을 바꾸지 않으므로 오래된 로그인을 최근 재인증으로 만들 수 없습니다. */
    @Test
    void reissueDoesNotCountAsReauthentication() throws Exception {
        String email = member();
        var tx = pendingLink(email, subject());
        var login = loginResponse(email);
        String access = JSON.readTree(login.body()).path("accessToken").asString();
        jdbc.update("update member_session set created_at = now() - interval '301 seconds' where id = ?",
                sessionId(access));

        verifyError(link(access(value(setCookie(login, REFRESH))), tx.binding()), 403, "ACCESS_DENIED");
    }

    /** 만료된 연결 대기는 409이고 연결되지 않습니다. */
    @Test
    void expiredLinkIsAConflict() throws Exception {
        String email = member();
        String subject = subject();
        var tx = pendingLink(email, subject);
        expire(tx);

        verifyError(link(login(email), tx.binding()), 409, "STATE_CONFLICT");

        assertThat(links(subject)).isZero();
    }

    /** 같은 거래를 동시에 완료하면 한 건만 성공합니다. */
    @Test
    void onlyOneConcurrentLinkSucceeds() throws Exception {
        String email = member();
        String subject = subject();
        var tx = pendingLink(email, subject);
        String access = login(email);

        var statuses = concurrently(4, () -> linkRequest(access, tx.binding(), "{\"consent\":true}", ORIGIN)).stream()
                .map(HttpResponse::statusCode).toList();

        assertThat(statuses).containsExactlyInAnyOrder(204, 409, 409, 409);
        assertThat(links(subject)).isOne();
    }

    /** 다른 회원에게 먼저 연결된 카카오 계정과 이미 다른 카카오를 연결한 회원은 409이며, 거래는 소비된 채 남습니다. */
    @Test
    void conflictingLinksConsumeTheTransaction() throws Exception {
        String subject = subject();
        String first = member();
        var firstTx = pendingLink(first, subject);
        String second = member();
        var secondTx = pendingLink(second, subject);
        var otherKakao = pendingLink(first, subject());

        assertThat(link(login(first), firstTx.binding()).statusCode()).isEqualTo(204);
        verifyError(link(login(second), secondTx.binding()), 409, "STATE_CONFLICT");
        verifyError(link(login(first), otherKakao.binding()), 409, "STATE_CONFLICT");

        assertThat(status(secondTx)).isEqualTo("FAILED");
        assertThat(status(otherKakao)).isEqualTo("FAILED");
        assertThat(links(subject)).isOne();
    }

    /** 사용자 취소와 토큰 교환 실패는 로그인 없이 실패 화면으로 보내고 거래를 소비합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"error=access_denied&error_description=User%20denied%20access", "code=rejected-code"})
    void cancellationAndExchangeFailureConsumeTheTransaction(String result) throws Exception {
        var tx = startLogin();

        var response = callback(tx, tx.state(), result);

        assertThat(location(response)).isEqualTo(FAILED);
        assertNoSession(response);
        assertThat(setCookie(response, TX)).contains("Max-Age=0");
        assertThat(status(tx)).isEqualTo("FAILED");
        kakao.identities.put("valid", new Identity(subject(), null, false));
        verifyError(callback(tx, "valid"), 409, "STATE_CONFLICT");
        assertThat(kakao.exchangedCodes).doesNotContain("valid");
    }

    /** 카카오를 부르기 전에 소비가 커밋되고, 성공한 콜백을 다시 보내도 세션이 늘지 않습니다. */
    @Test
    void callbackIsConsumedBeforeTheExchangeAndCannotBeReplayed() throws Exception {
        String subject = subject();
        var tx = startSignup(true, true);
        String code = code(subject, null, false);
        var consumedAtExchange = new AtomicReference<Boolean>();
        kakao.onCall = () -> consumedAtExchange.set(CompletableFuture.supplyAsync(() -> jdbc.queryForObject(
                "select consumed_at is not null from kakao_login_transaction where state_hash = ?", Boolean.class,
                sha256(tx.state()))).join());

        assertThat(location(callback(tx, code))).isEqualTo(SIGNED_IN);
        verifyError(callback(tx, code), 409, "STATE_CONFLICT");

        assertThat(consumedAtExchange).hasValue(true);
        assertThat(kakao.exchangedCodes).containsExactly(code);
        assertThat(jdbc.queryForObject("select count(*) from member_session where member_id = ?", Long.class,
                linkedMember(subject))).isOne();
    }

    /** 다른 state·다른 브라우저의 콜백은 403이고 진행 중인 거래를 건드리지 않으며, 만료된 거래는 409입니다. */
    @Test
    void callbackRejectsForgedAndExpiredTransactions() throws Exception {
        var tx = startLogin();
        var other = startLogin();
        String code = code(subject(), null, false);

        verifyError(callback(tx, other.state(), "code=" + code), 403, "ACCESS_DENIED");
        verifyError(callback(tx, "A".repeat(43), "code=" + code), 403, "ACCESS_DENIED");
        verifyError(callback(tx, "forged", "code=" + code), 403, "ACCESS_DENIED");
        verifyError(callback(new Tx(tx.state(), "short"), code), 403, "ACCESS_DENIED");
        assertThat(jdbc.queryForObject("select consumed_at is null from kakao_login_transaction where state_hash = ?",
                Boolean.class, sha256(tx.state()))).isTrue();

        expire(tx);
        verifyError(callback(tx, code), 409, "STATE_CONFLICT");
        assertThat(kakao.exchangedCodes).isEmpty();
    }

    /** 카카오 응답을 기다리는 사이 거래가 만료돼 파기되면, 이어 갈 수 없는 연결 화면 대신 실패로 돌려보냅니다. */
    @Test
    void transactionPurgedDuringTheExchangeDoesNotOfferALink() throws Exception {
        String email = member();
        var tx = startLogin();
        kakao.onCall = () -> jdbc.update("delete from kakao_login_transaction where state_hash = ?", sha256(tx.state()));

        var response = callback(tx, code(subject(), email, true));

        assertThat(location(response)).isEqualTo(FAILED);
        assertNoSession(response);
    }

    /** 같은 콜백이 동시에 오면 한 건만 처리합니다. */
    @Test
    void onlyOneConcurrentCallbackIsProcessed() throws Exception {
        String subject = subject();
        var tx = startSignup(true, true);
        String code = code(subject, null, false);

        var statuses = concurrently(4, () -> callbackRequest(tx, tx.state(), "code=" + code)).stream()
                .map(HttpResponse::statusCode).toList();

        assertThat(statuses).containsExactlyInAnyOrder(302, 409, 409, 409);
        assertThat(kakao.exchangedCodes).hasSize(1);
        assertThat(links(subject)).isOne();
    }

    /** 같은 카카오 계정으로 두 창에서 동시에 가입해도 회원은 하나이고 둘 다 그 회원으로 로그인합니다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void simultaneousSignupsOfOneKakaoAccountShareOneMember(boolean withEmail) throws Exception {
        String subject = subject();
        String email = withEmail ? address() : null;
        long before = members();
        var both = new CyclicBarrier(2);
        kakao.onCall = () -> await(both);
        var requests = List.of(callbackRequest(startSignup(true, true), code(subject, email, true)),
                callbackRequest(startSignup(true, true), code(subject, email, true)));

        var responses = requests.stream().map(request -> HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()))
                .toList().stream().map(CompletableFuture::join).toList();

        assertThat(responses).allSatisfy(response -> assertThat(location(response)).isEqualTo(SIGNED_IN));
        assertThat(members()).isEqualTo(before + 1);
        assertThat(links(subject)).isOne();
    }

    /** 카카오로 연결한 회원이 탈퇴하면 삭제를 커밋한 뒤 연결 해제를 요청하고, 같은 카카오로 새로 가입할 수 있습니다. */
    @Test
    void withdrawalUnlinksKakaoAfterCommit() throws Exception {
        String subject = subject();
        String access = access(value(setCookie(callback(startSignup(true, true), code(subject, null, false)), REFRESH)));
        long member = memberId(access);
        var membersAtUnlink = new AtomicReference<Long>();
        kakao.onCall = () -> membersAtUnlink.set(memberCount(member));

        assertThat(withdraw(access).statusCode()).isEqualTo(204);

        assertThat(kakao.unlinked).containsExactly(subject);
        assertThat(membersAtUnlink).hasValue(0L);
        assertThat(kakao.calledInsideTransaction).isEmpty();
        assertThat(location(callback(startSignup(true, true), code(subject, null, false)))).isEqualTo(SIGNED_IN);
        assertThat(linkedMember(subject)).isNotEqualTo(member);
    }

    /** 연결 해제가 실패해도 탈퇴는 유지하고, 1회 재시도한 뒤 회원번호 없이 지표와 경고만 남깁니다. */
    @Test
    void unlinkFailureKeepsTheWithdrawalAndLeavesNoIdentifier(CapturedOutput output) throws Exception {
        String subject = subject();
        String access = access(value(setCookie(callback(startSignup(true, true), code(subject, null, false)), REFRESH)));
        double before = unlinkFailures();
        kakao.unlinkFails = true;

        assertThat(withdraw(access).statusCode()).isEqualTo(204);

        assertThat(memberCount(memberId(access))).isZero();
        assertThat(kakao.unlinked).containsExactly(subject, subject);
        assertThat(unlinkFailures()).isEqualTo(before + 1);
        assertThat(output.getAll()).contains("카카오 연결 해제 실패").doesNotContain(subject);
    }

    /** 거절된 탈퇴와 카카오를 연결하지 않은 회원의 탈퇴는 카카오를 부르지 않습니다. */
    @Test
    void unlinkIsRequestedOnlyForCompletedWithdrawalsOfLinkedMembers() throws Exception {
        String access = access(value(setCookie(callback(startSignup(true, true), code(subject(), null, false)),
                REFRESH)));
        jdbc.update("update member_session set created_at = now() - interval '301 seconds' where id = ?",
                sessionId(access));

        verifyError(withdraw(access), 403, "ACCESS_DENIED");
        assertThat(withdraw(login(member())).statusCode()).isEqualTo(204);

        assertThat(kakao.unlinked).isEmpty();
    }

    /** 연결을 기다리는 사이 탈퇴가 먼저 커밋되면 500이 아니라 401입니다. */
    @Test
    void linkWaitingForWithdrawalIsRejected() throws Exception {
        String email = member();
        String subject = subject();
        var tx = pendingLink(email, subject);
        String access = login(email);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("delete from member where id = " + memberId(access));
            var pending = HTTP.sendAsync(linkRequest(access, tx.binding(), "{\"consent\":true}", ORIGIN),
                    HttpResponse.BodyHandlers.ofString());
            awaitLockWait();
            connection.commit();

            verifyError(pending.get(10, TimeUnit.SECONDS), 401, "AUTHENTICATION_REQUIRED");
        }
        assertThat(links(subject)).isZero();
    }

    /** 이동 주소와 로그 어디에도 토큰·코드·이메일·회원번호가 없고, 요청 값으로 이동 주소를 바꿀 수 없습니다. */
    @Test
    void redirectsAndLogsCarryNoSecrets(CapturedOutput output) throws Exception {
        String subject = subject();
        String email = member();
        var tx = startLogin();
        String code = code(subject, email, true);

        var pending = callback(tx, code);
        var linked = link(login(email), tx.binding());
        var failed = startLogin();
        callback(failed, failed.state(), "error=leaked-error-text&error_description=leaked-description");
        verifyError(send(request("/auth/kakao?mode=LOGIN&returnTo=https://evil.example.test").GET().build()), 400,
                "INVALID_REQUEST");

        assertThat(location(pending)).isEqualTo(LINK_REQUIRED);
        assertThat(linked.statusCode()).isEqualTo(204);
        assertThat(output.getAll()).doesNotContain(subject, code, tx.state(), tx.binding(), email, "leaked-error-text",
                "leaked-description");
    }

    private record Tx(String state, String binding) {
    }

    private Tx startLogin() throws Exception {
        return start("mode=LOGIN");
    }

    private Tx startSignup(boolean inApp, boolean email) throws Exception {
        return start("mode=SIGNUP&notifyInApp=" + inApp + "&notifyEmail=" + email);
    }

    private Tx start(String query) throws Exception {
        var response = send(request("/auth/kakao?" + query).GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(302);
        String location = location(response);
        return new Tx(location.substring(location.indexOf("state=") + 6), value(setCookie(response, TX)));
    }

    private Tx pendingLink(String email, String subject) throws Exception {
        var tx = startLogin();
        assertThat(location(callback(tx, code(subject, email, true)))).isEqualTo(LINK_REQUIRED);
        return tx;
    }

    /** 카카오 대역에 신원을 등록하고 그 신원으로 교환되는 인가 코드를 돌려줍니다. */
    private String code(String subject, String email, boolean verified) {
        String code = "code-" + UUID.randomUUID();
        kakao.identities.put(code, new Identity(subject, email, verified));
        return code;
    }

    private HttpResponse<String> callback(Tx tx, String code) throws Exception {
        return send(callbackRequest(tx, code));
    }

    private HttpResponse<String> callback(Tx tx, String state, String result) throws Exception {
        return send(callbackRequest(tx, state, result));
    }

    private HttpRequest callbackRequest(Tx tx, String code) {
        return callbackRequest(tx, tx.state(), "code=" + code);
    }

    private HttpRequest callbackRequest(Tx tx, String state, String result) {
        return request("/auth/kakao/callback?state=" + state + "&" + result)
                .header("Cookie", TX + "=" + tx.binding()).GET().build();
    }

    private HttpResponse<String> link(String access, String binding) throws Exception {
        return send(linkRequest(access, binding, "{\"consent\":true}", ORIGIN));
    }

    private HttpRequest linkRequest(String access, String binding, String body, String origin) {
        var request = request("/auth/kakao/link").header("Origin", origin).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (access != null) {
            request.header("Authorization", "Bearer " + access);
        }
        if (binding != null) {
            request.header("Cookie", TX + "=" + binding);
        }
        return request.build();
    }

    private List<HttpResponse<String>> concurrently(int count, java.util.function.Supplier<HttpRequest> request) {
        return IntStream.range(0, count)
                .mapToObj(index -> HTTP.sendAsync(request.get(), HttpResponse.BodyHandlers.ofString()))
                .toList().stream().map(CompletableFuture::join).toList();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String member() throws Exception {
        String email = address();
        var response = send(post("/auth/signup", Map.of("email", email, "password", PASSWORD,
                "notificationChoice", Map.of("inApp", false, "email", false))));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return email;
    }

    private String login(String email) throws Exception {
        return JSON.readTree(loginResponse(email).body()).path("accessToken").asString();
    }

    private HttpResponse<String> loginResponse(String email) throws Exception {
        var response = send(post("/auth/login", Map.of("email", email, "password", PASSWORD)));
        assertThat(response.statusCode()).isEqualTo(200);
        return response;
    }

    private String access(String refresh) throws Exception {
        var response = send(request("/auth/reissue").header("Origin", ORIGIN).header("Cookie", REFRESH + "=" + refresh)
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).path("accessToken").asString();
    }

    private HttpResponse<String> withdraw(String access) throws Exception {
        return send(request("/members/me").header("Origin", ORIGIN).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + access)
                .method("DELETE", HttpRequest.BodyPublishers.ofString("{\"confirmation\":\"WITHDRAW\"}")).build());
    }

    private static long memberId(String access) throws Exception {
        return Long.parseLong(SignedJWT.parse(access).getJWTClaimsSet().getSubject());
    }

    private static UUID sessionId(String access) throws Exception {
        return UUID.fromString(SignedJWT.parse(access).getJWTClaimsSet().getStringClaim("sid"));
    }

    private static String subject() {
        return Long.toString(UUID.randomUUID().getMostSignificantBits() >>> 4);
    }

    private static String address() {
        return "kakao-" + UUID.randomUUID() + "@example.test";
    }

    private long members() {
        return jdbc.queryForObject("select count(*) from member", Long.class);
    }

    private long memberCount(long member) {
        return jdbc.queryForObject("select count(*) from member where id = ?", Long.class, member);
    }

    private long links(String subject) {
        return jdbc.queryForObject("select count(*) from member_external_account where subject = ?", Long.class, subject);
    }

    private long linkedMember(String subject) {
        return jdbc.queryForObject("select member_id from member_external_account where subject = ?", Long.class, subject);
    }

    /** 채널별로 켜진 설정 수입니다. 가입하면 종류 6개 × 채널 2개가 모두 있어야 합니다. */
    private Map<String, Long> settings(long member) {
        assertThat(jdbc.queryForObject("select count(*) from notification_setting where member_id = ?", Long.class,
                member)).isEqualTo(12);
        return Map.of("IN_APP", enabled(member, "IN_APP"), "EMAIL", enabled(member, "EMAIL"));
    }

    private long enabled(long member, String channel) {
        return jdbc.queryForObject("""
                select count(*) from notification_setting where member_id = ? and channel = ? and enabled
                """, Long.class, member, channel);
    }

    private String status(Tx tx) {
        return jdbc.queryForObject("select status from kakao_login_transaction where state_hash = ?", String.class,
                sha256(tx.state()));
    }

    private void expire(Tx tx) {
        assertThat(jdbc.update("""
                update kakao_login_transaction set created_at = now() - interval '11 minutes',
                    expires_at = now() - interval '1 second' where state_hash = ?
                """, sha256(tx.state()))).isOne();
    }

    private double unlinkFailures() {
        var counter = meters.find("mycheongyak.kakao.unlink.failed").counter();
        return counter == null ? 0 : counter.count();
    }

    private void awaitLockWait() throws InterruptedException {
        for (int attempt = 0; attempt < 500; attempt++) {
            if (jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type = 'Lock'",
                    Long.class) > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("요청이 행 잠금을 기다리지 않았습니다.");
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String location(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(302);
        return response.headers().firstValue("Location").orElseThrow();
    }

    private static String setCookie(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream().filter(cookie -> cookie.startsWith(name + "="))
                .reduce((first, second) -> {
                    throw new AssertionError("같은 쿠키를 두 번 보냈습니다.");
                }).orElseThrow();
    }

    private static String value(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }

    private static void assertNoSession(HttpResponse<String> response) {
        assertThat(response.headers().allValues("Set-Cookie")).noneMatch(cookie -> cookie.startsWith(REFRESH));
    }

    private HttpRequest post(String path, Map<String, ?> body) {
        return request(path).header("Origin", ORIGIN).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(30));
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void verifyError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    record SentMail(String recipient, String subject, boolean linked) {
    }

    static class LinkMailRecorder implements TransactionalMailSender {
        final BlockingQueue<SentMail> sent = new LinkedBlockingQueue<>();
        private final JdbcTemplate jdbc;

        LinkMailRecorder(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public Result send(String idempotencyKey, String recipient, String subject, String message) {
            // 발송 스레드의 새 연결에서 연결 행이 보이면 이미 커밋된 것입니다.
            sent.add(new SentMail(recipient, subject, jdbc.queryForObject("""
                    select count(*) from member_external_account e join member m on m.id = e.member_id
                    where m.email = ?""", Long.class, recipient) == 1));
            return new Accepted("fixture");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MailConfig {
        @Bean
        @Primary
        LinkMailRecorder linkMailRecorder(JdbcTemplate jdbc) {
            return new LinkMailRecorder(jdbc);
        }
    }
}
