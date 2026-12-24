package kr.co.mycheongyak;

import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.sql.DataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// TODO(김한욱, #295): MemberAuthController의 미실행 분기를 테스트로 보강합니다.
/** 이메일 가입·로그인과 재발급·로그아웃을 실제 서버와 PostgreSQL로 확인합니다(#81·#82). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
class MemberAuthIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String PASSWORD = "fixture-password";
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final byte[] ACCESS_TEST_KEY = new SecureRandom().generateSeed(32);
    private static final String LH_LIST = """
            [
              {"dsSch": [{"SS_CODE": "Y"}]},
              {"dsList": [
                {"ALL_CNT": "1", "PAN_ID": "2026000010", "PAN_NM": "서울 공공임대 샘플", "CNP_CD_NM": "서울특별시",
                 "UPP_AIS_TP_CD": "06", "AIS_TP_CD": "07", "AIS_TP_CD_NM": "국민임대",
                 "SPL_INF_TP_CD": "060", "CCR_CNNT_SYS_DS_CD": "03", "PAN_DT": "20261101"}
              ]}
            ]
            """;
    private static final String LH_EMPTY_LIST = """
            [
              {"dsSch": [{"SS_CODE": "Y", "ALL_CNT": "0"}]},
              {"dsList": []}
            ]
            """;
    private static final String LH_DETAIL = """
            [
              {"dsSch": [{"SS_CODE": "Y"}]},
              {"dsSbd": [{"LGDN_ADR": "서울특별시 노원구 공릉동", "LGDN_DTL_ADR": "101"}]},
              {"dsSplScdl": [{"HS_SBSC_ACP_TRG_CD_NM": "1순위", "SBSC_ACP_ST_DT": "2026.11.10",
                              "SBSC_ACP_CLSG_DT": "2026.11.11", "PZWR_ANC_DT": "2026.11.20"}]}
            ]
            """;
    private static final String LH_SUPPLY = """
            [
              {"dsSch": [{"SS_CODE": "Y"}]},
              {"dsList01": [{"HTY_NM": "36A", "RSDN_DDO_AR": "36.50", "TOT_HSH_CNT": "100"}]}
            ]
            """;
    private static final AtomicInteger LH_LIST_CALLS = new AtomicInteger(0);
    private static final HttpServer LH_STUB = startLhStub();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.lh.base-url", () -> "http://127.0.0.1:" + LH_STUB.getAddress().getPort());
        properties.add("my-cheongyak.lh.service-key", () -> "fake-key");
        properties.add("my-cheongyak.origin", () -> ORIGIN);
        properties.add("my-cheongyak.jwt.issuer", () -> "https://issuer.example.test");
        properties.add("my-cheongyak.jwt.audience", () -> "mycheongyak-integration");
        properties.add("my-cheongyak.jwt.secret-base64", () -> Base64.getEncoder().encodeToString(ACCESS_TEST_KEY));
        for (String policy : List.of("signup", "account", "auth", "reissue", "write", "global", "admin-service")) {
            properties.add("mycheongyak.rate-limit.policies." + policy + ".requests", () -> 1000);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    MemberAuthService accounts;

    @LocalServerPort
    int port;

    /** 가입하면 비밀번호는 해시로만, 알림 설정은 고른 대로 저장되는지 확인합니다. */
    @Test
    void signUpStoresHashedPasswordAndChosenNotificationSettings() throws Exception {
        var response = signUp("  New.Member@Example.TEST ", PASSWORD, true, false);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        var member = jdbc.queryForMap("select * from member where email = 'new.member@example.test'");
        assertThat(member.get("role")).isEqualTo("USER");
        assertThat((String) member.get("password_hash")).startsWith("{pbkdf2}").doesNotContain(PASSWORD);
        assertThat(jdbc.queryForList("""
                select channel, enabled, count(*) as total from notification_setting where member_id = ?
                group by channel, enabled order by channel
                """, member.get("id")))
                .containsExactly(Map.of("channel", "EMAIL", "enabled", false, "total", 6L),
                        Map.of("channel", "IN_APP", "enabled", true, "total", 6L));
    }

    /** 같은 이메일로 동시에 가입해도 계정은 하나만 생기고 나머지는 409인지 확인합니다. */
    @Test
    void duplicateEmailIsRejectedEvenWhenRequestsRace() throws Exception {
        var responses = IntStream.range(0, 4)
                .mapToObj(index -> HTTP.sendAsync(post("/auth/signup",
                        signUpBody("race@example.test", PASSWORD, false, false)), HttpResponse.BodyHandlers.ofString()))
                .toList().stream().map(CompletableFuture::join).toList();

        assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409, 409, 409);
        var later = signUp(" RACE@example.test", PASSWORD, true, true);
        verifyError(later, 409, "EMAIL_EXISTS");
        assertThat(count("select count(*) from member where email = 'race@example.test'")).isEqualTo(1);
    }

    /** 가입 요청에 role을 넣어 관리자 계정을 만들 수 없는지 확인합니다. */
    @Test
    void signUpCannotChooseARole() throws Exception {
        var body = JSON.writeValueAsString(Map.of("email", "role@example.test", "password", PASSWORD,
                "role", "ADMIN", "notificationChoice", Map.of("inApp", true, "email", true)));

        verifyError(send(post("/auth/signup", body)), 400, "INVALID_REQUEST");

        assertThat(count("select count(*) from member where email = 'role@example.test'")).isZero();
    }

    /** 알림 설정 저장에 실패하면 계정도 남지 않는지 확인합니다. */
    @Test
    void failingSettingRowRollsBackTheAccount() throws Exception {
        jdbc.execute("""
                create function reject_last_setting() returns trigger language plpgsql as $$
                begin
                    if (select count(*) from notification_setting where member_id = new.member_id) = 11 then
                        raise exception 'rejected by test';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("""
                create trigger reject_last_setting before insert on notification_setting
                for each row execute function reject_last_setting()
                """);
        try {
            assertThat(signUp("rollback@example.test", PASSWORD, true, true).statusCode()).isEqualTo(500);

            assertThat(count("select count(*) from member where email = 'rollback@example.test'")).isZero();
        } finally {
            jdbc.execute("drop trigger reject_last_setting on notification_setting");
            jdbc.execute("drop function reject_last_setting()");
        }
    }

    /** 로그인하면 15분짜리 접근 토큰과 14일짜리 재발급 쿠키가 나오고, 토큰에 정해진 항목만 담기는지 확인합니다. */
    @Test
    void loginStartsAPasswordSessionAndIssuesTokens() throws Exception {
        signUp("login@example.test", PASSWORD, true, true);

        var response = login(" Login@Example.test ", PASSWORD);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.path("tokenType").asString()).isEqualTo("Bearer");
        assertThat(body.path("expiresInSeconds").asInt()).isEqualTo(900);
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).startsWith("mycheongyak_refresh=").contains("Max-Age=1209600", "Path=/api/v1/auth",
                "Secure", "HttpOnly", "SameSite=Lax").doesNotContain("Domain=");
        String refresh = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
        assertThat(refresh).matches("[A-Za-z0-9_-]{43}");

        var claims = SignedJWT.parse(body.path("accessToken").asString()).getJWTClaimsSet();
        assertThat(claims.getClaims().keySet())
                .isEqualTo(Set.of("sub", "role", "sid", "iss", "aud", "iat", "exp"));
        assertThat(claims.getStringClaim("role")).isEqualTo("USER");
        assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
                .isEqualTo(Duration.ofMinutes(15));
        var session = jdbc.queryForMap("""
                select member_id, auth_method, refresh_hash,
                       extract(epoch from expires_at - created_at)::bigint as lifetime
                from member_session where id = ?
                """, UUID.fromString(claims.getStringClaim("sid")));
        assertThat(session.get("member_id")).isEqualTo(Long.parseLong(claims.getSubject()));
        assertThat(session.get("auth_method")).isEqualTo("PASSWORD");
        assertThat((byte[]) session.get("refresh_hash")).isEqualTo(
                MessageDigest.getInstance("SHA-256").digest(refresh.getBytes(StandardCharsets.US_ASCII)));
        assertThat(session.get("lifetime")).isEqualTo(Duration.ofDays(14).toSeconds());
    }

    /** 없는 이메일과 틀린 비밀번호의 응답이 똑같은지 확인합니다. 가입 여부를 알아낼 수 없어야 합니다. */
    @Test
    void loginFailuresAreIndistinguishableAndStartNoSession() throws Exception {
        signUp("failure@example.test", PASSWORD, false, false);
        jdbc.update("""
                insert into member (email, created_at, updated_at) values ('kakao-only@example.test', now(), now())
                """);
        long sessions = count("select count(*) from member_session");

        var wrongPassword = login("failure@example.test", "wrong-password");
        var unknownEmail = login("unknown@example.test", PASSWORD);
        var withoutPassword = login("kakao-only@example.test", PASSWORD);

        verifyError(wrongPassword, 401, "AUTHENTICATION_REQUIRED");
        assertThat(List.of(unknownEmail, withoutPassword)).allSatisfy(response -> {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).isEqualTo(wrongPassword.body());
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        });
        assertThat(count("select count(*) from member_session")).isEqualTo(sessions);
    }

    /** 긴 비밀번호의 뒷부분만 달라도 로그인에 실패하는지 확인합니다. 앞부분만 비교하는 오류를 예방합니다. */
    @Test
    void passwordsLongerThanBcryptLimitAreComparedInFull() throws Exception {
        String password = "긴".repeat(127) + "a";

        assertThat(signUp("long@example.test", password, false, false).statusCode()).isEqualTo(201);

        assertThat(login("long@example.test", password).statusCode()).isEqualTo(200);
        assertThat(login("long@example.test", "긴".repeat(127) + "b").statusCode()).isEqualTo(401);
    }

    /** 비밀번호가 회원마다 다른 salt를 쓴 PBKDF2-SHA256으로 저장되는지 확인합니다. */
    @Test
    void storesPbkdf2HmacSha256WithARandomSaltPerMember() throws Exception {
        signUp("salt-a@example.test", PASSWORD, false, false);
        signUp("salt-b@example.test", PASSWORD, false, false);
        var hashes = jdbc.queryForList(
                "select password_hash from member where email like 'salt-%' order by email", String.class);

        assertThat(hashes).doesNotHaveDuplicates().allSatisfy(stored -> {
            byte[] saltAndKey = HexFormat.of().parseHex(stored.substring("{pbkdf2}".length()));
            assertThat(saltAndKey).hasSize(16 + 32);
            var spec = new PBEKeySpec(PASSWORD.toCharArray(), Arrays.copyOf(saltAndKey, 16), 600_000, 256);
            assertThat(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded())
                    .isEqualTo(Arrays.copyOfRange(saltAndKey, 16, 48));
        });
    }

    /** 비밀번호 최대 길이를 글자 수(이모지도 1자)로 세고, 한 글자만 넘겨도 400인지 확인합니다. */
    @Test
    void acceptsTheContractMaximumInCodePointsAndRejectsOneMore() throws Exception {
        String longest = "\uD83D\uDD11".repeat(128);

        assertThat(signUp("emoji@example.test", longest, false, false).statusCode()).isEqualTo(201);
        assertThat(login("emoji@example.test", longest).statusCode()).isEqualTo(200);
        verifyError(signUp("too-long@example.test", longest + "a", false, false), 400, "INVALID_REQUEST");
        verifyError(login("emoji@example.test", longest + "a"), 400, "INVALID_REQUEST");
    }

    /** 기기에 따라 한글이 다르게 입력(조합형/완성형)돼도 같은 비밀번호로 로그인되는지 확인합니다. */
    @Test
    void treatsComposedAndDecomposedHangulAsTheSamePassword() throws Exception {
        String composed = "비밀번호-안전한-문장";
        String decomposed = Normalizer.normalize(composed, Normalizer.Form.NFD);
        assertThat(decomposed).isNotEqualTo(composed);

        assertThat(signUp("hangul@example.test", decomposed, false, false).statusCode()).isEqualTo(201);

        assertThat(login("hangul@example.test", composed).statusCode()).isEqualTo(200);
        assertThat(login("hangul@example.test", decomposed).statusCode()).isEqualTo(200);
    }

    /** 이메일에 제어 문자가 있으면 DB 오류(500)가 아니라 400을 주는지 확인합니다. */
    @Test
    void rejectsControlCharactersInEmailBeforeTheDatabase() throws Exception {
        verifyError(signUp("nul\u0000@example.test", PASSWORD, false, false), 400, "INVALID_REQUEST");
        verifyError(login("nul\u0000@example.test", PASSWORD), 400, "INVALID_REQUEST");
    }

    /** 토큰의 권한이 일반·관리자를 구분하고, 세션이 끊기거나 위조된 토큰은 401인지 확인합니다. */
    @Test
    void issuedAccessTokenFollowsRoleAndSessionState() throws Exception {
        signUp("role-check@example.test", PASSWORD, false, false);
        String user = accessToken("role-check@example.test");

        assertThat(withBearer("GET", "/announcements", user).statusCode()).isEqualTo(200);
        assertThat(withBearer("GET", "/interests", user).statusCode()).isEqualTo(200);
        for (String source : List.of("APPLYHOME", "MYHOME", "LH", "LH_PRESUBSCRIPTION")) {
            verifyError(syncRequest(user, source), 403, "ACCESS_DENIED");
        }

        jdbc.update("update member set role = 'ADMIN' where email = 'role-check@example.test'");
        verifyError(withBearer("GET", "/interests", user), 401, "AUTHENTICATION_REQUIRED");
        String admin = accessToken("role-check@example.test");
        verifyError(syncRequest(admin, "UNKNOWN"), 400, "INVALID_REQUEST");
        for (String source : List.of("MYHOME", "LH", "LH_PRESUBSCRIPTION")) {
            jdbc.update("delete from announcement_import_batch");
            jdbc.update("delete from announcement_sync_stage");
            jdbc.update("delete from announcement_sync_request");
            assertThat(syncRequest(admin, source).statusCode()).as(source).isEqualTo(202);
            assertThat(awaitSyncStatus()).as(source).isEqualTo("COMPLETED");
        }
        assertThat(LH_LIST_CALLS.get()).isGreaterThanOrEqualTo(1);

        jdbc.update("""
                update member_session set revoked_at = now(), revoke_reason = 'LOGOUT'
                where id = ?
                """, UUID.fromString(SignedJWT.parse(admin).getJWTClaimsSet().getStringClaim("sid")));
        verifyError(withBearer("GET", "/interests", admin), 401, "AUTHENTICATION_REQUIRED");
        verifyError(withBearer("GET", "/interests", admin + "x"), 401, "AUTHENTICATION_REQUIRED");
    }

    /** 로그인 처리 중에 비밀번호가 바뀌면 옛 비밀번호로 세션이 열리지 않는지 확인합니다. */
    @Test
    void loginDoesNotOpenASessionWhenThePasswordChangesMeanwhile() throws Exception {
        signUp("changed@example.test", PASSWORD, false, false);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("update member set password_hash = 'x' where email = 'changed@example.test'");

            var pending = HTTP.sendAsync(post("/auth/login", credentials("changed@example.test", PASSWORD)),
                    HttpResponse.BodyHandlers.ofString());
            awaitLockWait();
            connection.commit();

            verifyError(pending.join(), 401, "AUTHENTICATION_REQUIRED");
        }
        assertThat(count("""
                select count(*) from member_session s join member m on m.id = s.member_id
                where m.email = 'changed@example.test'
                """)).isZero();
    }

    /** 같은 세션으로 새 토큰이 나오고, 쿠키 수명은 14일로 늘지 않고 남은 시간인지 확인합니다. */
    @Test
    void reissueRotatesTokensWithinTheRemainingSessionLifetime() throws Exception {
        var login = startSession("reissue@example.test");
        jdbc.update("update member_session set expires_at = now() + interval '1 hour' where id = ?", login.sessionId());

        var response = reissue(login.refresh());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        String next = refreshFrom(response);
        assertThat(next).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(login.refresh());
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).contains("Path=/api/v1/auth", "Secure", "HttpOnly", "SameSite=Lax");
        assertThat(maxAge(cookie)).isBetween(3500L, 3600L);
        String access = JSON.readTree(response.body()).path("accessToken").asString();
        var claims = SignedJWT.parse(access).getJWTClaimsSet();
        assertThat(claims.getStringClaim("sid")).isEqualTo(login.sessionId().toString());
        assertThat(claims.getStringClaim("role")).isEqualTo("USER");
        assertThat(withBearer("GET", "/interests", access).statusCode()).isIn(200, 501);
        assertThat(reissue(next).statusCode()).isEqualTo(200);
    }

    /** 같은 Refresh를 동시에 보내면 한 번만 교체되고, 진 요청은 쿠키와 세션을 건드리지 않는지 확인합니다. */
    @Test
    void onlyOneConcurrentRefreshSucceeds() throws Exception {
        var login = startSession("concurrent@example.test");

        var responses = IntStream.range(0, 20)
                .mapToObj(index -> HTTP.sendAsync(withRefresh("/auth/reissue", login.refresh()),
                        HttpResponse.BodyHandlers.ofString()))
                .toList().stream().map(CompletableFuture::join).toList();

        assertThat(responses).filteredOn(response -> response.statusCode() == 200).hasSize(1);
        assertThat(responses).filteredOn(response -> response.statusCode() == 401).hasSize(19)
                .allSatisfy(response -> assertThat(response.headers().firstValue("Set-Cookie")).isEmpty());
        String winner = responses.stream().filter(response -> response.statusCode() == 200)
                .map(MemberAuthIntegrationTest::refreshFrom).findFirst().orElseThrow();
        assertThat(reissue(winner).statusCode()).isEqualTo(200);
    }

    /** 유예 시간이 지난 직전 값은 탈취로 보고 세션 전체를 끊는지 확인합니다. */
    @Test
    void reusingAPreviousRefreshAfterTheGracePeriodRevokesTheSession() throws Exception {
        var login = startSession("reuse@example.test");
        var rotated = reissue(login.refresh());
        String access = JSON.readTree(rotated.body()).path("accessToken").asString();
        jdbc.update("update member_session set rotated_at = now() - interval '1 minute' where id = ?",
                login.sessionId());

        var reused = reissue(login.refresh());

        verifyError(reused, 401, "AUTHENTICATION_REQUIRED");
        assertThat(maxAge(reused.headers().firstValue("Set-Cookie").orElseThrow())).isZero();
        verifyError(reissue(refreshFrom(rotated)), 401, "AUTHENTICATION_REQUIRED");
        verifyError(withBearer("GET", "/interests", access), 401, "AUTHENTICATION_REQUIRED");
    }

    /** 새 Access 발급에 실패하면 Refresh 교체도 되돌아가는지 확인합니다. */
    @Test
    void failingIssueRollsBackTheRotation() throws Exception {
        var login = startSession("rollback-reissue@example.test");

        assertThatThrownBy(() -> accounts.reissue(login.refresh(), rotation -> {
            throw new IllegalStateException("발급 실패");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(reissue(login.refresh()).statusCode()).isEqualTo(200);
    }

    /** 로그아웃한 브라우저의 토큰만 못 쓰게 되고 같은 회원의 다른 세션은 남는지 확인합니다. */
    @Test
    void logoutRevokesOnlyTheCurrentBrowserSession() throws Exception {
        var first = startSession("logout@example.test");
        var other = session(login("logout@example.test", PASSWORD));

        var response = logout(first.refresh());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow())
                .startsWith("mycheongyak_refresh=;").contains("Max-Age=0", "Path=/api/v1/auth");
        verifyError(reissue(first.refresh()), 401, "AUTHENTICATION_REQUIRED");
        verifyError(withBearer("GET", "/interests", first.access()), 401, "AUTHENTICATION_REQUIRED");
        assertThat(withBearer("GET", "/interests", other.access()).statusCode()).isIn(200, 501);
        assertThat(reissue(other.refresh()).statusCode()).isEqualTo(200);
    }

    /** 재발급 직후 직전 값으로 로그아웃해도 세션이 폐기되고, 쿠키가 없거나 모르는 값도 204인지 확인합니다. */
    @Test
    void logoutAcceptsThePreviousValueAndIsAlwaysNoContent() throws Exception {
        var login = startSession("logout-previous@example.test");
        String next = refreshFrom(reissue(login.refresh()));

        assertThat(logout(login.refresh()).statusCode()).isEqualTo(204);

        verifyError(reissue(next), 401, "AUTHENTICATION_REQUIRED");
        assertThat(logout(login.refresh()).statusCode()).isEqualTo(204);
        assertThat(logout("unknown").statusCode()).isEqualTo(204);
        assertThat(send(post("/auth/logout", "")).statusCode()).isEqualTo(204);
        verifyError(send(post("/auth/reissue", "")), 401, "AUTHENTICATION_REQUIRED");
    }

    /** 재발급과 로그아웃이 겹쳐도 마지막 상태는 항상 폐기인지 확인합니다. */
    @Test
    void sessionEndsRevokedWhenReissueRacesWithLogout() throws Exception {
        var login = startSession("race-logout@example.test");

        var reissued = HTTP.sendAsync(withRefresh("/auth/reissue", login.refresh()),
                HttpResponse.BodyHandlers.ofString());
        var loggedOut = HTTP.sendAsync(withRefresh("/auth/logout", login.refresh()),
                HttpResponse.BodyHandlers.ofString());

        assertThat(loggedOut.join().statusCode()).isEqualTo(204);
        assertThat(reissued.join().statusCode()).isIn(200, 401);
        assertThat(count("select count(*) from member_session where revoked_at is null and id = '"
                + login.sessionId() + "'")).isZero();
    }

    /** 다른 Origin이 보낸 재발급·로그아웃은 거절하고 세션을 그대로 두는지 확인합니다. */
    @Test
    void foreignOriginCannotReissueOrLogout() throws Exception {
        var login = startSession("foreign-origin@example.test");

        for (String path : List.of("/auth/reissue", "/auth/logout")) {
            var response = send(request(path).header("Origin", "http://other.example.test")
                    .header("Cookie", "mycheongyak_refresh=" + login.refresh())
                    .POST(HttpRequest.BodyPublishers.noBody()).build());

            verifyError(response, 403, "REQUEST_ORIGIN_REJECTED");
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        }
        assertThat(reissue(login.refresh()).statusCode()).isEqualTo(200);
    }

    /** 만료·무효 Access가 헤더에 남아 있어도 Refresh 쿠키만으로 재발급과 로그아웃이 되는지 확인합니다. */
    @Test
    void invalidBearerDoesNotBlockReissueOrLogout() throws Exception {
        var login = startSession("stale-bearer@example.test");

        var reissued = send(withStaleBearer("/auth/reissue", login.refresh()));
        assertThat(reissued.statusCode()).as(reissued.body()).isEqualTo(200);
        String next = refreshFrom(reissued);

        assertThat(send(withStaleBearer("/auth/logout", next)).statusCode()).isEqualTo(204);
        verifyError(reissue(next), 401, "AUTHENTICATION_REQUIRED");
    }

    private HttpRequest withStaleBearer(String path, String refresh) {
        return HttpRequest.newBuilder(withRefresh(path, refresh), (name, value) -> true)
                .header("Authorization", "Bearer a.b.c").build();
    }

    private record Session(UUID sessionId, String access, String refresh) {
    }

    private Session startSession(String email) throws Exception {
        signUp(email, PASSWORD, false, false);
        return session(login(email, PASSWORD));
    }

    private static Session session(HttpResponse<String> login) throws Exception {
        String access = JSON.readTree(login.body()).path("accessToken").asString();
        var sid = UUID.fromString(SignedJWT.parse(access).getJWTClaimsSet().getStringClaim("sid"));
        return new Session(sid, access, refreshFrom(login));
    }

    private static String refreshFrom(HttpResponse<String> response) {
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }

    private static long maxAge(String cookie) {
        return Arrays.stream(cookie.split("; ")).filter(part -> part.startsWith("Max-Age="))
                .mapToLong(part -> Long.parseLong(part.substring("Max-Age=".length()))).findFirst().orElseThrow();
    }

    private HttpRequest withRefresh(String path, String refresh) {
        return request(path).header("Origin", ORIGIN).header("Cookie", "mycheongyak_refresh=" + refresh)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    private HttpResponse<String> reissue(String refresh) throws Exception {
        return send(withRefresh("/auth/reissue", refresh));
    }

    private HttpResponse<String> logout(String refresh) throws Exception {
        return send(withRefresh("/auth/logout", refresh));
    }

    private void awaitLockWait() throws InterruptedException {
        for (int attempt = 0; attempt < 500; attempt++) {
            if (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock'") > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("로그인 요청이 회원 행 잠금을 기다리지 않았습니다.");
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private HttpResponse<String> signUp(String email, String password, boolean inApp, boolean emailChoice)
            throws Exception {
        return send(post("/auth/signup", signUpBody(email, password, inApp, emailChoice)));
    }

    private static String signUpBody(String email, String password, boolean inApp, boolean emailChoice) {
        return JSON.writeValueAsString(Map.of("email", email, "password", password,
                "notificationChoice", Map.of("inApp", inApp, "email", emailChoice)));
    }

    private static String credentials(String email, String password) {
        return JSON.writeValueAsString(Map.of("email", email, "password", password));
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        return send(post("/auth/login", credentials(email, password)));
    }

    private String accessToken(String email) throws Exception {
        return JSON.readTree(login(email, PASSWORD).body()).path("accessToken").asString();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path));
    }

    private HttpRequest post(String path, String body) {
        return request(path).header("Origin", ORIGIN).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpResponse<String> withBearer(String method, String path, String token) throws Exception {
        return send(request(path).header("Authorization", "Bearer " + token)
                .method(method, HttpRequest.BodyPublishers.noBody()).build());
    }

    private HttpResponse<String> syncRequest(String token, String source) throws Exception {
        return send(request("/admin/announcements/sync").header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"source\":\"" + source + "\"}")).build());
    }

    @AfterAll
    static void stopLhStub() {
        LH_STUB.stop(0);
    }

    private static HttpServer startLhStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String query = exchange.getRequestURI().getQuery();
                String body;
                if (path.endsWith("lhLeaseNoticeBfhInfo1")) {
                    body = LH_EMPTY_LIST;
                } else if (path.endsWith("lhLeaseNoticeInfo1")) {
                    LH_LIST_CALLS.incrementAndGet();
                    body = query != null && query.contains("CNP_CD=41") ? LH_EMPTY_LIST : LH_LIST;
                } else if (path.contains("Dtl")) {
                    body = LH_DETAIL;
                } else {
                    body = LH_SUPPLY;
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException("LH 대역 서버 시작 실패", ex);
        }
    }

    private String awaitSyncStatus() throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(15);
        while (Instant.now().isBefore(deadline)) {
            var statuses = jdbc.queryForList(
                    "select status from announcement_sync_request", String.class);
            if (statuses.size() == 1
                    && ("COMPLETED".equals(statuses.getFirst()) || "FAILED".equals(statuses.getFirst()))) {
                return statuses.getFirst();
            }
            Thread.sleep(50);
        }
        var statuses = jdbc.queryForList("select status from announcement_sync_request", String.class);
        return statuses.size() == 1 ? statuses.getFirst() : "NONE";
    }

    private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void verifyError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
    }
}
