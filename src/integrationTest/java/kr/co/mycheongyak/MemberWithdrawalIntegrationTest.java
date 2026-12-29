package kr.co.mycheongyak;

import com.nimbusds.jwt.SignedJWT;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 회원 탈퇴(#182)가 본인 데이터만 모두 지우고 남은 토큰을 막는지 실제 서버와 PostgreSQL로 확인합니다.
 * <p>회원 소유 테이블은 이름을 적어 두지 않고 스키마의 외래 키에서 찾습니다. 새 회원 테이블이 생기면
 * {@link #insertOwnedRows}에 표본을 넣기 전까지 실패하므로 검증에서 빠지지 않습니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class MemberWithdrawalIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String PASSWORD = "fixture-password";
    private static final String CONFIRMATION = "{\"confirmation\":\"WITHDRAW\"}";
    private static final String SYNC_REQUEST = "announcement_sync_request";
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    /** 회원에서 CASCADE 외래 키를 따라 도달하는 모든 테이블(회원 포함)입니다. */
    private static final String OWNED = """
            with recursive owned(id) as (
                select 'member'::regclass::oid
                union
                select fk.conrelid from pg_constraint fk join owned on fk.confrelid = owned.id
                where fk.contype = 'f' and fk.confdeltype = 'c'
            )
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
        // 실행 환경에 키가 있어도 실제 카카오에 연결 해제를 요청하지 않습니다. 해제는 KakaoLoginIntegrationTest가 확인합니다.
        properties.add("my-cheongyak.kakao.login.admin-key", () -> "");
        for (String policy : List.of("signup", "account", "auth", "reissue", "write", "global")) {
            properties.add("my-cheongyak.rate-limit.policies." + policy + ".requests", () -> 1000);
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

    /** 탈퇴한 회원의 행은 모든 소유 테이블에서 사라지고, 다른 회원과 공고 데이터는 그대로인지 확인합니다. */
    @Test
    void withdrawalDeletesEveryOwnedRowAndNothingElse() throws Exception {
        // Given: 모든 소유 테이블에 데이터가 있는 회원 B와 공고, 그 뒤에 같은 데이터를 넣은 회원 A
        long announcement = insertAnnouncement("withdrawal");
        var other = startSession("owner-b@example.test");
        insertOwnedRows(other.memberId(), announcement);
        var before = snapshot();
        var target = startSession("owner-a@example.test");
        insertOwnedRows(target.memberId(), announcement);
        long syncRequest = jdbc.queryForObject("""
                insert into announcement_sync_request (source, requested_by, status, requested_at)
                values ('MYHOME', ?, 'COMPLETED', now()) returning id
                """, Long.class, target.memberId());
        var filled = snapshot();
        assertThat(ownedTables()).contains("member", "member_profile", "notification_email_delivery")
                .allSatisfy(table -> assertThat(filled.get(table).size())
                        .as("%s: insertOwnedRows에 이 회원 테이블의 표본을 추가하세요", table)
                        .isGreaterThan(before.get(table).size()));

        // When
        var response = withdraw(target.access());

        // Then: A를 넣기 전과 모든 테이블의 내용이 같고, 수집 이력은 요청자만 비운 채 남습니다.
        assertThat(response.statusCode()).as(response.body()).isEqualTo(204);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow())
                .startsWith("mycheongyak_refresh=;").contains("Max-Age=0", "Path=/api/v1/auth");
        var after = snapshot();
        assertThat(jdbc.queryForMap("select requested_by, status from announcement_sync_request where id = ?",
                syncRequest)).containsEntry("requested_by", null).containsEntry("status", "COMPLETED");
        before.remove(SYNC_REQUEST);
        after.remove(SYNC_REQUEST);
        assertThat(after).isEqualTo(before);
        assertThat(interests(other.access()).statusCode()).isEqualTo(200);
    }

    /** 새 테이블이 회원을 참조하면서 CASCADE나 외래 키를 빠뜨려 탈퇴 뒤 남거나 탈퇴를 막는 일을 예방합니다. */
    @Test
    void everyMemberReferenceIsDeletedByCascade() {
        var notCascaded = jdbc.queryForList(OWNED + """
                select fk.conrelid::regclass || '.' || pg_get_constraintdef(fk.oid) from pg_constraint fk
                where fk.contype = 'f' and fk.confrelid in (select id from owned)
                  and fk.conrelid not in (select id from owned)
                """, String.class);
        assertThat(notCascaded).as("수집 요청자만 SET NULL로 남깁니다(ERD 6절)").singleElement().asString()
                .startsWith(SYNC_REQUEST + ".").contains("(requested_by)", "ON DELETE SET NULL");

        assertThat(jdbc.queryForList("""
                select c.relname || '.' || a.attname from pg_attribute a join pg_class c on c.oid = a.attrelid
                where c.relnamespace = 'public'::regnamespace and c.relkind = 'r' and a.attnum > 0
                  and not a.attisdropped and a.attname ~ '(^|_)member_id$'
                  and not exists (select 1 from pg_constraint fk where fk.contype = 'f'
                      and fk.conrelid = a.attrelid and a.attnum = any (fk.conkey))
                """, String.class)).as("외래 키가 없는 회원 ID 열").isEmpty();
    }

    /** 탈퇴 전에 받은 모든 브라우저의 토큰이 막히고, 같은 이메일로 새 계정을 만들 수 있는지 확인합니다. */
    @Test
    void earlierTokensStopWorkingAndTheEmailCanSignUpAgain() throws Exception {
        var current = startSession("again@example.test");
        var otherBrowser = session(login("again@example.test"));

        assertThat(withdraw(current.access()).statusCode()).isEqualTo(204);

        for (var session : List.of(current, otherBrowser)) {
            verifyError(interests(session.access()), 401, "AUTHENTICATION_REQUIRED");
            verifyError(withdraw(session.access()), 401, "AUTHENTICATION_REQUIRED");
            verifyError(reissue(session.refresh()), 401, "AUTHENTICATION_REQUIRED");
        }
        verifyError(login("again@example.test"), 401, "AUTHENTICATION_REQUIRED");
        assertThat(startSession("again@example.test").memberId()).isNotEqualTo(current.memberId());
    }

    /** 로그인한 지 5분이 지난 세션은 재발급을 받거나 다른 최근 세션이 있어도 거절되는지 확인합니다. */
    @Test
    void sessionOlderThanFiveMinutesIsRejectedAndDeletesNothing() throws Exception {
        var old = startSession("old@example.test");
        login("old@example.test");
        jdbc.update("update member_session set created_at = now() - interval '301 seconds' where id = ?",
                old.sessionId());
        String reissued = JSON.readTree(reissue(old.refresh()).body()).path("accessToken").asString();
        var before = snapshot();

        for (String access : List.of(old.access(), reissued)) {
            var response = withdraw(access);

            verifyError(response, 403, "ACCESS_DENIED");
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        }
        assertThat(snapshot()).isEqualTo(before);
    }

    /** 비밀번호가 있는 회원은 비밀번호, 카카오 전용 회원은 카카오로 5분 안에 로그인한 세션만 인정합니다. */
    @ParameterizedTest
    @CsvSource({"true,PASSWORD,280,204", "true,KAKAO,0,403", "false,KAKAO,280,204", "false,KAKAO,301,403",
            "false,PASSWORD,0,403"})
    void acceptsOnlyARecentLoginWithTheMembersOwnMethod(boolean hasPassword, String method, int ageSeconds, int status)
            throws Exception {
        String email = (hasPassword + "-" + method + "-" + ageSeconds + "@example.test").toLowerCase(java.util.Locale.ROOT);
        var session = startSession(email);
        if (!hasPassword) {
            jdbc.update("update member set password_hash = null where id = ?", session.memberId());
        }
        jdbc.update("update member_session set auth_method = ?, created_at = now() - make_interval(secs => ?) where id = ?",
                method, ageSeconds, session.sessionId());

        assertThat(withdraw(session.access()).statusCode()).isEqualTo(status);

        assertThat(memberCount(session.memberId())).isEqualTo(status == 204 ? 0 : 1);
    }

    /** 로그인하지 않았거나 확인 문구가 틀리면 아무것도 지우지 않는지 확인합니다. */
    @Test
    void requiresAccessTokenAndExplicitConfirmation() throws Exception {
        var session = startSession("confirmation@example.test");

        verifyError(send(withdrawal(null, CONFIRMATION)), 401, "AUTHENTICATION_REQUIRED");
        for (String body : List.of("{}", "{\"confirmation\":\"YES\"}",
                "{\"confirmation\":\"WITHDRAW\",\"memberId\":1}")) {
            verifyError(send(withdrawal(session.access(), body)), 400, "INVALID_REQUEST");
        }

        assertThat(memberCount(session.memberId())).isEqualTo(1);
    }

    /** 재발급이 먼저 세션을 잡고 있으면 탈퇴가 기다렸다가 새로 나온 토큰까지 무효로 만드는지 확인합니다. */
    @Test
    void withdrawalAfterAnInFlightReissueInvalidatesTheNewTokens() throws Exception {
        var session = startSession("reissue-first@example.test");
        var withdrawal = new AtomicReference<CompletableFuture<HttpResponse<String>>>();

        var result = accounts.reissue(session.refresh(), rotation -> {
            withdrawal.set(HTTP.sendAsync(withdrawal(session.access(), CONFIRMATION),
                    HttpResponse.BodyHandlers.ofString()));
            awaitLockWait();
            return new AccessSession(null, rotation.refresh(), Duration.ofMinutes(1));
        });

        assertThat(withdrawal.get().join().statusCode()).isEqualTo(204);
        String next = ((AccessSession) result).refresh();
        verifyError(reissue(next), 401, "AUTHENTICATION_REQUIRED");
        assertThat(memberCount(session.memberId())).isZero();
    }

    /** 회원 삭제가 먼저 진행 중이면 기다리던 재발급이 토큰을 내주지 않는지 확인합니다. */
    @Test
    void reissueWaitingForWithdrawalIssuesNothing() throws Exception {
        var session = startSession("withdraw-first@example.test");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("delete from member where id = " + session.memberId());

            var pending = HTTP.sendAsync(reissueRequest(session.refresh()), HttpResponse.BodyHandlers.ofString());
            awaitLockWait();
            connection.commit();

            verifyError(pending.join(), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    /** 탈퇴와 재발급을 실제로 동시에 보내도 교착·500 없이 탈퇴하고, 받은 토큰은 모두 막히는지 확인합니다. */
    @Test
    void simultaneousWithdrawalAndReissueLeaveNoUsableToken() throws Exception {
        for (int round = 0; round < 10; round++) {
            var session = startSession("simultaneous-" + round + "@example.test");

            var reissued = HTTP.sendAsync(reissueRequest(session.refresh()), HttpResponse.BodyHandlers.ofString());
            var withdrawn = HTTP.sendAsync(withdrawal(session.access(), CONFIRMATION),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(withdrawn.join().statusCode()).isEqualTo(204);
            assertThat(reissued.join().statusCode()).isIn(200, 401);
            if (reissued.join().statusCode() == 200) {
                verifyError(interests(session(reissued.join()).access()), 401, "AUTHENTICATION_REQUIRED");
                verifyError(reissue(refreshFrom(reissued.join())), 401, "AUTHENTICATION_REQUIRED");
            }
            assertThat(memberCount(session.memberId())).isZero();
        }
    }

    /** 탈퇴 요청이 겹치면 한 번만 성공하고 나머지는 500이 아니라 401인지 확인합니다. */
    @Test
    void onlyOneConcurrentWithdrawalSucceeds() throws Exception {
        var session = startSession("double@example.test");

        var statuses = IntStream.range(0, 5).mapToObj(index -> HTTP.sendAsync(
                        withdrawal(session.access(), CONFIRMATION), HttpResponse.BodyHandlers.ofString()))
                .toList().stream().map(response -> response.join().statusCode()).toList();

        assertThat(statuses).containsExactlyInAnyOrder(204, 401, 401, 401, 401);
    }

    /** 기다리는 사이 비밀번호 재설정이 세션을 끊으면, 끊긴 세션으로는 탈퇴할 수 없는지 확인합니다. */
    @Test
    void sessionRevokedWhileWaitingCannotWithdraw() throws Exception {
        var session = startSession("revoked-meanwhile@example.test");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("update member set updated_at = now() where id = " + session.memberId());
            var pending = HTTP.sendAsync(withdrawal(session.access(), CONFIRMATION),
                    HttpResponse.BodyHandlers.ofString());
            awaitLockWait();
            statement.executeUpdate("update member_session set revoked_at = now(), revoke_reason = 'PASSWORD_RESET'"
                    + " where member_id = " + session.memberId());
            connection.commit();

            verifyError(pending.join(), 401, "AUTHENTICATION_REQUIRED");
        }
        assertThat(memberCount(session.memberId())).isEqualTo(1);
    }

    @Test
    void interestCreationWaitingForAnAnnouncementFailsWhenTheMemberWithdraws() throws Exception {
        var session = startSession("withdraw-during-interest-save@example.test");
        long announcementId = insertAnnouncement("withdraw-during-interest-save");
        var save = request("/interests/" + announcementId)
                .header("Authorization", "Bearer " + session.access())
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"status\":\"INTERESTED\",\"bookmarked\":true}"))
                .build();
        CompletableFuture<HttpResponse<String>> pending;
        try (var connection = dataSource.getConnection();
             var lock = connection.prepareStatement(
                     "select pg_backend_pid() from announcement where id = ? for update")) {
            connection.setAutoCommit(false);
            lock.setLong(1, announcementId);
            int blocker;
            try (var locked = lock.executeQuery()) {
                assertThat(locked.next()).isTrue();
                blocker = locked.getInt(1);
            }
            // 인증을 마친 저장 요청이 공고 행을 기다리는 동안 실제 탈퇴 요청을 커밋합니다.
            pending = HTTP.sendAsync(save, HttpResponse.BodyHandlers.ofString());
            awaitLockWait("""
                    select count(*) from pg_stat_activity
                    where ? = any(pg_blocking_pids(pid)) and query ilike 'insert into member_interest%'
                    """, blocker);

            var withdrawn = HTTP.sendAsync(withdrawal(session.access(), CONFIRMATION),
                    HttpResponse.BodyHandlers.ofString()).get(10, TimeUnit.SECONDS);
            assertThat(withdrawn.statusCode()).as(withdrawn.body()).isEqualTo(204);
            connection.commit();
        }

        var result = pending.get(10, TimeUnit.SECONDS);
        assertThat(memberCount(session.memberId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from member_interest where member_id = ?",
                Long.class, session.memberId())).isZero();
        verifyError(result, 401, "AUTHENTICATION_REQUIRED");
    }

    private long insertAnnouncement(String key) {
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, source_status, revision,
                    notice_fingerprint, updated_at, last_seen_at)
                values ('FIXTURE', ?, ?, '탈퇴 검증 공고', 'SEOUL', 'ACTIVE', 1, ?, now(), now()) returning id
                """, Long.class, key, key, key);
    }

    /** 가입·로그인이 만드는 회원·알림 설정·세션을 뺀 나머지 소유 테이블에 한 행씩 넣습니다. */
    private void insertOwnedRows(long memberId, long announcementId) {
        jdbc.execute("""
                insert into member_external_account (member_id, provider, subject, linked_at)
                    values (:member, 'KAKAO', 'fixture-:member', now());
                insert into member_one_time_token (member_id, purpose, token_hash, created_at, expires_at)
                    values (:member, 'EMAIL_VERIFICATION', sha256('token-:member'), now(), now() + interval '1 hour');
                insert into kakao_login_transaction (state_hash, browser_binding_hash, mode, status, created_at,
                    expires_at, kakao_subject, link_member_id)
                    values (sha256('state-:member'), sha256('binding-:member'), 'LOGIN', 'LINK_PENDING', now(),
                    now() + interval '10 minutes', 'fixture-:member', :member);
                insert into member_profile (member_id, revision, updated_at) values (:member, 0, now());
                insert into member_profile_spouse (member_id) values (:member);
                insert into member_household_member (member_id, member_key, sort_order) values (:member, 'key', 0);
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, household_member_id)
                    select :member, 'home', 0, 'HOUSEHOLD_MEMBER', id from member_household_member
                    where member_id = :member;
                insert into member_winning_record (member_id, owner_role, household_member_id)
                    select :member, 'HOUSEHOLD_MEMBER', id from member_household_member where member_id = :member;
                insert into member_preference (member_id, updated_at) values (:member, now());
                insert into member_preferred_region (member_id, region) values (:member, 'SEOUL');
                insert into member_preferred_facility (member_id, category) values (:member, 'PARK');
                insert into member_preferred_housing_type (member_id, housing_type) values (:member, 'PRIVATE_APT');
                insert into profile_draft_import (member_id, idempotency_key, request_hash, completed_at)
                    values (:member, 'fixture', sha256('import-:member'), now());
                insert into member_interest (member_id, announcement_id, status, updated_at)
                    values (:member, :announcement, 'INTERESTED', now());
                insert into notification (member_id, announcement_id, type, event_key, created_at)
                    values (:member, :announcement, 'CANCELED', 'canceled', now());
                insert into notification_email_delivery (notification_id, status, attempt_count)
                    select id, 'CANCELED', 0 from notification where member_id = :member;
                """.replace(":member", Long.toString(memberId))
                .replace(":announcement", Long.toString(announcementId)));
    }

    private List<String> ownedTables() {
        return jdbc.queryForList(OWNED + "select id::regclass::text from owned", String.class);
    }

    /** 모든 테이블의 전체 행입니다. 어떤 테이블이 바뀌었는지 이름으로 드러나게 비교합니다. */
    private Map<String, List<String>> snapshot() {
        var rows = new TreeMap<String, List<String>>();
        for (String table : jdbc.queryForList("""
                select relname from pg_class where relnamespace = 'public'::regnamespace and relkind = 'r'
                """, String.class)) {
            rows.put(table, jdbc.queryForList(
                    "select to_jsonb(t)::text from \"" + table + "\" t order by 1", String.class));
        }
        return rows;
    }

    private long memberCount(long memberId) {
        return jdbc.queryForObject("select count(*) from member where id = ?", Long.class, memberId);
    }

    private void awaitLockWait() {
        awaitLockWait("select count(*) from pg_stat_activity where wait_event_type = 'Lock'");
    }

    private void awaitLockWait(String sql, Object... params) {
        for (int attempt = 0; attempt < 500; attempt++) {
            if (jdbc.queryForObject(sql, Long.class, params) > 0) {
                return;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new AssertionError("요청이 행 잠금을 기다리지 않았습니다.");
    }

    private record Session(long memberId, UUID sessionId, String access, String refresh) {
    }

    private Session startSession(String email) throws Exception {
        var response = send(post("/auth/signup", JSON.writeValueAsString(Map.of("email", email, "password", PASSWORD,
                "notificationChoice", Map.of("inApp", true, "email", false)))));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return session(login(email));
    }

    private static Session session(HttpResponse<String> login) throws Exception {
        String access = JSON.readTree(login.body()).path("accessToken").asString();
        var claims = SignedJWT.parse(access).getJWTClaimsSet();
        return new Session(Long.parseLong(claims.getSubject()), UUID.fromString(claims.getStringClaim("sid")), access,
                refreshFrom(login));
    }

    private static String refreshFrom(HttpResponse<String> response) {
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }

    private HttpResponse<String> login(String email) throws Exception {
        return send(post("/auth/login", JSON.writeValueAsString(Map.of("email", email, "password", PASSWORD))));
    }

    private HttpResponse<String> interests(String access) throws Exception {
        return send(request("/interests").header("Authorization", "Bearer " + access).GET().build());
    }

    private HttpResponse<String> reissue(String refresh) throws Exception {
        return send(reissueRequest(refresh));
    }

    private HttpRequest reissueRequest(String refresh) {
        return request("/auth/reissue").header("Origin", ORIGIN).header("Cookie", "mycheongyak_refresh=" + refresh)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    private HttpResponse<String> withdraw(String access) throws Exception {
        return send(withdrawal(access, CONFIRMATION));
    }

    private HttpRequest withdrawal(String access, String body) {
        var request = request("/members/me").header("Origin", ORIGIN).header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString(body));
        if (access != null) {
            request.header("Authorization", "Bearer " + access);
        }
        return request.build();
    }

    private HttpRequest post(String path, String body) {
        return request(path).header("Origin", ORIGIN).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path));
    }

    private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void verifyError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
    }
}
