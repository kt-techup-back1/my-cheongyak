package kr.co.mycheongyak;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.persistence.EntityManager;
import kr.co.mycheongyak.common.ratelimit.RateLimitExceeded;
import kr.co.mycheongyak.common.ratelimit.RateLimitSettings;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMember;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberPreference;
import kr.co.mycheongyak.member.profile.persistence.MemberProfile;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouse;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecord;
import kr.co.mycheongyak.member.profile.persistence.ProfileResidence;
import kr.co.mycheongyak.member.profile.persistence.ProfileSubscription;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 서버와 실제 PostgreSQL로 주요 API를 검사하는 대표 통합 테스트입니다.
 * <h2>무엇이 실제로 뜨나요?</h2>
 * <ul>
 * <li>Docker로 postgres:17.12-alpine을 띄우고 Flyway 마이그레이션을 적용합니다. 공용 Supabase는 건드리지 않습니다.</li>
 * <li>빈 포트에 웹 서버를 띄우고 실제 HTTP 요청을 보내므로 보안 필터·오류 처리·JSON 변환까지 거칩니다.</li>
 * <li>문래 표본(fixtures/munrae.sql)을 일부러 두 번 넣어 중복이 생기지 않는지 확인하고, 경계 사례 표본을 추가합니다.</li>
 * </ul>
 * <h2>실패했을 때 확인 순서</h2>
 * Docker 실행 여부 → 기대한 상태 코드와 실제 값 → 응답의 code → 관련 Controller·ApiSecurity·마이그레이션.
 * 보안·API 계약의 기대값을 바꿔 통과시키지 않습니다. 계약 변경은 OpenAPI와 담당자 합의가 먼저입니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
@Import(FakeKakaoIdentityProvider.Config.class)
class FirstIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String DETAIL = "/api/v1/announcements/1024";
    private static final String GUEST = "/api/v1/guest/draft";
    private static final String ELIGIBILITY = DETAIL + "/supplies/2050/eligibility";
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final byte[] ACCESS_TEST_KEY = new SecureRandom().generateSeed(32);
    private static final String ONE_TIME_TOKEN = "A".repeat(43);
    private static final String JWT_ISSUER = "https://issuer.example.test";
    private static final String JWT_AUDIENCE = "mycheongyak-integration";


    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configure(properties, POSTGRES, false);
    }

    static void configure(DynamicPropertyRegistry properties, PostgreSQLContainer database, boolean familyEnabled) {
        properties.add("spring.datasource.url", database::getJdbcUrl);
        properties.add("spring.datasource.username", database::getUsername);
        properties.add("spring.datasource.password", database::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
        properties.add("my-cheongyak.privacy.family-profile-collection-enabled", () -> familyEnabled);
        properties.add("my-cheongyak.jwt.issuer", () -> JWT_ISSUER);
        properties.add("my-cheongyak.jwt.audience", () -> JWT_AUDIENCE);
        properties.add("my-cheongyak.jwt.secret-base64", () -> Base64.getEncoder().encodeToString(ACCESS_TEST_KEY));
    }

    /** 실제 앱에서도 예약 스케줄러가 둘로 나뉘고, 기존 전용 실행기가 그대로 남는지 확인합니다. */
    @Test
    void schedulersAreSeparatedWithoutReplacingExistingExecutors(@Autowired ApplicationContext context) {
        assertThat(context.getBeanNamesForType(ThreadPoolTaskScheduler.class))
                .containsExactlyInAnyOrder("taskScheduler", "notificationScheduler");
        assertThat(context.getBeanNamesForType(ThreadPoolTaskExecutor.class))
                .containsExactlyInAnyOrder("accountMailExecutor", "announcementSyncExecutor");
    }

    @BeforeAll
    static void setupFixture(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        fixture.execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(dataSource);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RequestRateLimiter rateLimiter;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    @LocalServerPort
    int port;

    /** DB에서 읽은 공고 1024 상세가 API 명세의 승인 예시와 같은지 확인합니다(S01). */
    @Test
    void s01ReturnsTheApprovedExampleThroughPostgres() throws Exception {
        assertThat(SpringBootVersion.getVersion()).isEqualTo(System.getProperty("my-cheongyak.expected-boot-version"));
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success", Long.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("show server_version_num", String.class)).isEqualTo("170012");
        assertThat(jdbc.queryForObject("select notice_no from announcement where id = 1024", String.class))
                .isEqualTo("2026000560");
        var actual = request("GET", DETAIL, null, null);
        var yaml = new YAMLMapper();
        try (var input = new ClassPathResource("contracts/openapi-first-integration.yaml").getInputStream()) {
            JsonNode expected = yaml.readTree(input)
                    .at("/paths/~1announcements~1{announcementId}/get/responses/200/content/application~1json/example");
            assertThat(actual.statusCode()).isEqualTo(200);
            // YAML과 JSON의 숫자 표현(정수/소수)을 맞추려고 한 번 변환합니다.
            assertThat(JSON.readTree(actual.body())).isEqualTo(JSON.readTree(JSON.writeValueAsString(expected)));
            AnnouncementResponseContract.verify(JSON.readTree(actual.body()));
        }
    }

    /** 로그인 없이 볼 수 있는 API라도 잘못된 토큰을 보내면 401인지, 로그아웃(세션 폐기) 직후 옛 토큰이 막히는지 확인합니다. */
    @Test
    void bearerHeaderIsVerifiedEvenOnPublicApiAndRevokedSessionStopsAccess() throws Exception {
        // Given: 격리 DB에 실제 세션을 저장하고 테스트 전용 키로 토큰을 서명합니다.
        long memberId = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
        UUID sessionId = jdbc.queryForObject("""
                insert into member_session (member_id, auth_method, refresh_hash, created_at, expires_at)
                values (?, 'PASSWORD', ?, now(), now() + interval '14 days') returning id
                """, UUID.class, memberId, new byte[32]);
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer(JWT_ISSUER).audience(JWT_AUDIENCE)
                .subject(Long.toString(memberId)).claim("sid", sessionId.toString()).claim("role", "USER")
                .issueTime(Date.from(now.minusSeconds(60))).expirationTime(Date.from(now.plusSeconds(900)));
        String valid = sign(claims.build(), ACCESS_TEST_KEY);

        // When/Then: 일치하는 세션만 통과하고 다른 서명·발급자·대상·회원·만료는 모두 401입니다.
        assertThat(withBearer(valid).statusCode()).isEqualTo(200);
        verifyError(request("GET", "/api/v1/interests", null, null), 401, "AUTHENTICATION_REQUIRED");
        verifyError(interestRequest("GET", "/api/v1/interests?size=0", valid, null), 400, "INVALID_REQUEST");
        assertThat(interestRequest("GET", "/api/v1/interests", valid, null).statusCode()).isEqualTo(200);
        verifyError(interestRequest("PUT", "/api/v1/interests/" + Long.MAX_VALUE, valid, null),
                404, "RESOURCE_NOT_FOUND");
        verifyError(interestRequest("PUT", "/api/v1/interests/" + Long.MAX_VALUE, valid, ORIGIN),
                404, "RESOURCE_NOT_FOUND");
        verifyError(withBearer(sign(claims.build(), new SecureRandom().generateSeed(32))), 401, "AUTHENTICATION_REQUIRED");
        verifyError(withBearer(sign(claims.issuer("https://other.example.test").build(), ACCESS_TEST_KEY)),
                401, "AUTHENTICATION_REQUIRED");
        claims.issuer(JWT_ISSUER);
        verifyError(withBearer(sign(claims.audience("other").build(), ACCESS_TEST_KEY)), 401, "AUTHENTICATION_REQUIRED");
        claims.audience(JWT_AUDIENCE);
        verifyError(withBearer(sign(claims.subject(Long.toString(memberId + 1)).build(), ACCESS_TEST_KEY)),
                401, "AUTHENTICATION_REQUIRED");
        claims.subject(Long.toString(memberId));
        verifyError(withBearer(sign(claims.expirationTime(Date.from(now.minusSeconds(1))).build(), ACCESS_TEST_KEY)),
                401, "AUTHENTICATION_REQUIRED");

        // When/Then: 이전에 유효했던 Access도 DB 세션이 폐기된 직후에는 401입니다.
        jdbc.update("update member_session set revoked_at = now(), revoke_reason = 'LOGOUT' where id = ?", sessionId);
        verifyError(withBearer(valid), 401, "AUTHENTICATION_REQUIRED");
        assertThat(request("GET", DETAIL, null, null).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> withBearer(String token) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + DETAIL))
                .header("Authorization", "Bearer " + token).GET().build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** 남의 알림 ID를 넣으면 없는 알림과 똑같이 404를 주는지 확인합니다. 알림 존재 여부가 새지 않아야 합니다. */
    @Test
    void notificationReadDoesNotRevealAnotherMembersNotification() throws Exception {
        String owner = newAccessToken("USER");
        String other = newAccessToken("USER");
        long notification = seedNotification(owner);
        String endpoint = "/api/v1/notifications/" + notification + "/read";

        var forbidden = interestRequest("PUT", endpoint, other, null);
        verifyError(forbidden, 404, "RESOURCE_NOT_FOUND");
        var missing = interestRequest("PUT", "/api/v1/notifications/" + Long.MAX_VALUE + "/read", other, null);
        assertThat(missing.statusCode()).isEqualTo(forbidden.statusCode());
        assertThat(JSON.readTree(missing.body())).isEqualTo(JSON.readTree(forbidden.body()));
        assertThat(jdbc.queryForObject("select read_at is null from notification where id = ?", Boolean.class,
                notification)).isTrue();
        var first = notificationResponse(interestRequest("PUT", endpoint, owner, null));
        assertThat(first.path("id").asString()).isEqualTo(Long.toString(notification));
        assertThat(first.path("readAt").isString()).isTrue();
        var repeated = notificationResponse(interestRequest("PUT", endpoint, owner, null));
        assertThat(repeated.path("readAt")).isEqualTo(first.path("readAt"));
        assertThat(jdbc.queryForObject("select read_at is not null from notification where id = ?", Boolean.class,
                notification)).isTrue();
        var unread = notificationResponse(interestRequest("GET", "/api/v1/notifications?unreadOnly=true", owner, null));
        assertThat(unread.path("totalElements").asLong()).isZero();
    }

    private JsonNode notificationResponse(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertPersonal(response);
        return JSON.readTree(response.body());
    }

    @Test
    void notificationFeedScopesVisibleRowsAndBreaksTimeTiesById() throws Exception {
        String token = newAccessToken("USER");
        long first = seedNotification(token);
        seedNotification(newAccessToken("USER"));
        long next = copyNotification(first, "second", true);
        long hidden = copyNotification(first, "email-only", false);
        String path = "/api/v1/notifications";
        var page = notificationResponse(interestRequest("GET", path + "?size=1", token, null));
        assertThat(page.path("totalElements").asLong()).isEqualTo(2);
        assertThat(page.at("/items/0/id").asString()).isEqualTo(Long.toString(next));
        assertThat(page.at("/items/0/announcementId").asString()).isEqualTo("1024");
        assertThat(page.at("/items/0/readAt").isNull()).isTrue();
        var second = notificationResponse(interestRequest("GET", path + "?page=1&size=1", token, null));
        assertThat(second.at("/items/0/id").asString()).isEqualTo(Long.toString(first));
        verifyError(interestRequest("PUT", path + "/" + hidden + "/read", token, null), 404, "RESOURCE_NOT_FOUND");
        notificationResponse(interestRequest("PUT", path + "/" + first + "/read", token, null));
        var unread = notificationResponse(interestRequest("GET", path + "?unreadOnly=true", token, null));
        assertThat(unread.path("totalElements").asLong()).isOne();
        assertThat(unread.at("/items/0/id").asString()).isEqualTo(Long.toString(next));
    }

    private long copyNotification(long source, String event, boolean visible) {
        return jdbc.queryForObject("""
                insert into notification (member_id, announcement_id, type, event_key, created_at, in_app_visible)
                select member_id, announcement_id, type, ?, created_at, ? from notification where id = ? returning id
                """, Long.class, event, visible, source);
    }

    @Test
    void notificationEndpointsRequireAuthentication() throws Exception {
        String path = "/api/v1/notifications";
        for (String endpoint : List.of(path, path + "/settings")) {
            verifyError(request("GET", endpoint, null, null), 401, "AUTHENTICATION_REQUIRED");
        }
        for (String endpoint : List.of(path + "/1/read", path + "/settings")) {
            verifyError(interestRequest("PUT", endpoint, "invalid", null), 401, "AUTHENTICATION_REQUIRED");
            verifyError(request("PUT", endpoint, ORIGIN, "{}"), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    private void seedNotificationSettings(long member) {
        jdbc.update("""
                insert into notification_setting (member_id, type, channel, enabled)
                select ?, t, c, false from unnest(array['NEW_MATCH','RECEIPT_START','RECEIPT_DEADLINE',
                    'WINNER','CORRECTED','CANCELED']) t cross join unnest(array['IN_APP','EMAIL']) c
                """, member);
    }

    @Test
    void notificationSettingsKeepOmittedChoicesAndIgnoreEmptyUpdates() throws Exception {
        String token = newAccessToken("USER");
        seedNotificationSettings(Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject()));
        String path = "/api/v1/notifications/settings";
        var before = notificationResponse(interestRequest("GET", path, token, null));
        var partial = notificationResponse(memberJson(path, token, """
                {"items":[{"type":"WINNER","channel":"IN_APP","enabled":true}]}
                """));
        var expected = before.deepCopy();
        for (var item : expected.path("items")) {
            if ("WINNER".equals(item.path("type").asString()) && "IN_APP".equals(item.path("channel").asString())) {
                ((ObjectNode) item).put("enabled", true);
            }
        }
        assertThat(partial).isEqualTo(expected);
        assertThat(notificationResponse(memberJson(path, token, "{\"items\":[]}"))).isEqualTo(expected);
        assertThat(notificationResponse(interestRequest("GET", path, token, null))).isEqualTo(expected);
    }

    @Test
    void notificationSettingsRespectAddressOwnershipAndRejectInvalidWritesAtomically() throws Exception {
        String token = newAccessToken("USER");
        long member = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        seedNotificationSettings(member);
        String path = "/api/v1/notifications/settings";
        var before = notificationResponse(interestRequest("GET", path, token, null));
        assertThat(before.path("items").size()).isEqualTo(12);
        assertThat(before.path("emailVerified").asBoolean()).isFalse();
        assertThat(notificationResponse(memberJson(path, token, before.toString()))).isEqualTo(before);
        String other = newAccessToken("USER");
        var otherBefore = notificationResponse(interestRequest("GET", path, other, null));
        var update = before.deepCopy();
        for (var item : update.path("items")) {
            ((ObjectNode) item).put("enabled", "EMAIL".equals(item.path("channel").asString()));
        }
        ((ObjectNode) update).put("emailVerified", true);
        verifyError(memberJson(path, token, update.toString()), 409, "EMAIL_NOT_VERIFIED");
        assertThat(notificationResponse(interestRequest("GET", path, token, null))).isEqualTo(before);

        jdbc.update("update member set email = ? where id = ?", UUID.randomUUID() + "@example.invalid", member);
        var saved = notificationResponse(memberJson(path, token, update.toString()));
        assertThat(saved.path("emailVerified").asBoolean()).isFalse();
        assertThat(saved.path("items")).isEqualTo(update.path("items"));
        assertThat(notificationResponse(interestRequest("GET", path, other, null))).isEqualTo(otherBefore);
        assertThat(notificationResponse(interestRequest("GET", path, token, null))).isEqualTo(saved);
        jdbc.update("update member set email_verified_at = now() where id = ?", member);
        var disabled = notificationResponse(memberJson(path, token, before.toString()));
        assertThat(disabled.path("emailVerified").asBoolean()).isTrue();
        assertThat(disabled.path("items")).isEqualTo(before.path("items"));
        verifyError(memberJson(path, token, "{\"memberId\":1,\"items\":[]}"), 400, "INVALID_REQUEST");
        verifyError(memberJson(path, token, """
                {"items":[{"type":"WINNER","channel":"EMAIL","enabled":"true"}]}
                """), 400, "INVALID_REQUEST");
    }

    /** 모르는 쿼리, 같은 쿼리 두 번, TRUE처럼 정해진 표기가 아닌 값, 너무 긴 기간을 400으로 거절하는지 확인합니다. */
    @Test
    void mvpQueriesRejectUnknownDuplicateAndNoncanonicalValues() throws Exception {
        String token = newAccessToken("USER");
        for (String query : List.of("unknown=1", "memberId=999", "page=0&page=1", "page=00", "size=%2B20")) {
            verifyError(interestRequest("GET", "/api/v1/interests?" + query, token, null), 400, "INVALID_REQUEST");
        }
        verifyError(interestRequest("GET", "/api/v1/notifications?unreadOnly=TRUE", token, null), 400, "INVALID_REQUEST");
        verifyError(request("GET", "/api/v1/announcements/calendar?from=2026-01-01&to=2027-01-02", null, null),
                400, "INVALID_REQUEST");
    }

    /** 이미 쓴 재발급 토큰이 다시 오면 세션 폐기가 실제로 저장되고 쿠키가 지워지는지 확인합니다. 동시 요청의 패자는 쿠키를 지우지 않습니다. */
    @Test
    void reissueRejectionCommitsReuseRevocationAndExpiresKnownInvalidCookie() throws Exception {
        long member = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
        var rng = new SecureRandom();
        String previous = Base64.getUrlEncoder().withoutPadding().encodeToString(rng.generateSeed(32));
        String current = Base64.getUrlEncoder().withoutPadding().encodeToString(rng.generateSeed(32));
        var digest = MessageDigest.getInstance("SHA-256");
        UUID session = jdbc.queryForObject("""
                insert into member_session (member_id, auth_method, refresh_hash, previous_refresh_hash,
                                            created_at, rotated_at, expires_at)
                values (?, 'PASSWORD', ?, ?, now() - interval '1 minute', now(), now() + interval '1 day')
                returning id
                """, UUID.class, member, digest.digest(current.getBytes(StandardCharsets.US_ASCII)),
                digest.digest(previous.getBytes(StandardCharsets.US_ASCII)));
        var race = reissueRequest(previous);
        verifyError(race, 401, "AUTHENTICATION_REQUIRED");
        assertThat(race.headers().firstValue("Set-Cookie")).isEmpty();

        jdbc.update("update member_session set rotated_at = now() - interval '30 seconds' where id = ?", session);
        var stale = reissueRequest(previous);
        verifyError(stale, 401, "AUTHENTICATION_REQUIRED");
        assertThat(stale.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0", "Path=/api/v1/auth");
        assertThat(jdbc.queryForObject("select revoke_reason from member_session where id = ?", String.class, session))
                .isEqualTo("REUSE_DETECTED");
        assertThat(reissueRequest(current).headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
        String unknown = Base64.getUrlEncoder().withoutPadding().encodeToString(rng.generateSeed(32));
        var rejected = reissueRequest(unknown);
        verifyError(rejected, 401, "AUTHENTICATION_REQUIRED");
        assertThat(rejected.headers().firstValue("Set-Cookie")).isEmpty();
    }

    /** 유효 기간이 끝난 세션으로 재발급하면 401과 함께 쿠키를 지우고 토큰을 교체하지 않는지 확인합니다. */
    @Test
    void reissueExpiresKnownAbsolutelyExpiredSessionCookie() throws Exception {
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(new SecureRandom().generateSeed(32));
        long member = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
        jdbc.update("""
                insert into member_session (member_id, auth_method, refresh_hash, created_at, expires_at)
                values (?, 'PASSWORD', ?, now() - interval '15 days', now() - interval '1 day')
                """, member, MessageDigest.getInstance("SHA-256").digest(refresh.getBytes(StandardCharsets.US_ASCII)));
        var response = reissueRequest(refresh);
        verifyError(response, 401, "AUTHENTICATION_REQUIRED");
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
        assertThat(jdbc.queryForObject("select rotated_at is null from member_session where member_id = ?",
                Boolean.class, member)).isTrue();
    }

    private HttpResponse<String> reissueRequest(String refresh) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/reissue"))
                .header("Origin", ORIGIN).header("Cookie", "mycheongyak_refresh=" + refresh)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private long seedNotification(String token) throws Exception {
        long member = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        return jdbc.queryForObject("""
                insert into notification (member_id, announcement_id, type, event_key, created_at)
                values (?, 1024, 'NEW_MATCH', 'fixture', now()) returning id
                """, Long.class, member);
    }

    private HttpResponse<String> interestRequest(String method, String path, String token, String origin)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token);
        if (origin != null) {
            request.header("Origin", origin);
        }
        if ("PUT".equals(method)) {
            request.header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString("{\"status\":\"PLANNED\"}"));
        } else {
            request.GET();
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String sign(JWTClaimsSet claims, byte[] key) throws Exception {
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(key));
        return jwt.serialize();
    }

    /** 0·음수·문자처럼 형식이 틀린 공고 ID는 400 INVALID_REQUEST인지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "092", "9223372036854775808"})
    void invalidIdsReturnContractError(String id) throws Exception {
        verifyError(request("GET", "/api/v1/announcements/" + id, null, null), 400, "INVALID_REQUEST");
    }

    /** 형식은 맞지만 없는 공고는 404 RESOURCE_NOT_FOUND인지 확인합니다. */
    @Test
    void missingIdReturnsContractError() throws Exception {
        verifyError(request("GET", "/api/v1/announcements/9223372036854775807", null, null),
                404, "RESOURCE_NOT_FOUND");
    }

    /** 단지가 여러 개인 공고에서 주택형이 자기 단지 아래에만 나오고, 단지가 없는 주택형은 따로 나오는지 확인합니다. */
    @Test
    void detailSeparatesModelsAcrossComplexesAndUnassigned() throws Exception {
        var response = request("GET", "/api/v1/announcements/1027", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        var body = JSON.readTree(response.body());
        AnnouncementResponseContract.verify(body);
        assertThat(body.path("complexes").size()).isEqualTo(2);
        assertThat(body.at("/complexes/0/id").asString()).isEqualTo("1111");
        assertThat(body.at("/complexes/0/housingModels").size()).isEqualTo(1);
        assertThat(body.at("/complexes/0/housingModels/0/id").asString()).isEqualTo("3111");
        assertThat(body.at("/complexes/1/id").asString()).isEqualTo("1112");
        assertThat(body.at("/complexes/1/housingModels").size()).isEqualTo(1);
        assertThat(body.at("/complexes/1/housingModels/0/id").asString()).isEqualTo("3112");
        assertThat(body.path("unassignedHousingModels").size()).isEqualTo(1);
        assertThat(body.at("/unassignedHousingModels/0/id").asString()).isEqualTo("3113");
    }

    /** 목록 API가 최대 크기(50)는 받고, 잘못된 지역·페이지·크기는 400으로 거절하는지 확인합니다. */
    @Test
    void listValidatesAllowedFilters() throws Exception {
        String list = "/api/v1/announcements";
        assertThat(request("GET", list + "?region=SEOUL&page=0&size=50", null, null).statusCode()).isEqualTo(200);
        for (String query : Set.of("region=INCHEON", "page=-1", "size=51", "size=0", "size=1&size=2",
                "sort=title", "page=2147483648", "size=")) {
            verifyError(request("GET", list + "?" + query, null, null), 400, "INVALID_REQUEST");
        }
    }
    /** 다른 사이트에서 보낸 것처럼 Origin이 틀리면 403, 입력이 틀리면 400이며 응답을 캐시하지 않는지 확인합니다. */
    @Test
    void rejectsInvalidOriginAndInput() throws Exception {
        for (String origin : Set.of("null", "https://other.example", ORIGIN + "/")) {
            var response = request("POST", GUEST, origin, "{");
            verifyError(response, 403, "REQUEST_ORIGIN_REJECTED");
            assertPersonal(response);
        }
        verifyError(request("DELETE", GUEST, null, null), 403, "REQUEST_ORIGIN_REJECTED");
        for (String body : Set.of("{", "{\"birthDate\":\"2026-02-29\"}", "{\"phone\":1}", " ".repeat(16384) + "{}")) {
            var response = request("PUT", GUEST, ORIGIN, body);
            verifyError(response, 400, "INVALID_REQUEST");
            assertPersonal(response);
        }
        verifyError(request("POST", ELIGIBILITY + "?housingModelId=0", ORIGIN, null), 400, "INVALID_REQUEST");
        verifyError(request("POST", DETAIL + "/supplies/0/eligibility", ORIGIN, null), 400, "INVALID_REQUEST");
    }

    /** Origin 헤더를 두 개 보내면 403이고, 다른 경로의 기본 CSRF 보호가 꺼지지 않았는지 확인합니다. */
    @Test
    void rejectsDuplicateOriginAndKeepsDefaultCsrfOnOtherRoutes() throws Exception {
        var duplicate = HttpRequest.newBuilder(URI.create("http://localhost:" + port + GUEST))
                .headers("Origin", ORIGIN, "Origin", ORIGIN, "Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        var response = HTTP.send(duplicate, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        verifyError(response, 403, "REQUEST_ORIGIN_REJECTED");
        assertPersonal(response);
        assertThat(request("POST", DETAIL, ORIGIN, null).statusCode()).isEqualTo(403);
    }

    /** 없는 경로는 404, 지원하지 않는 응답 형식 요청은 406인지 확인합니다. 새 API를 ApiSecurity에 등록하지 않아도 404가 나옵니다. */
    @Test
    void unknownAndUnacceptableRequestsKeepTheirStatus() throws Exception {
        verifyError(request("GET", "/api/v1/unknown", null, null), 404, "RESOURCE_NOT_FOUND");
        verifyError(request("GET", DETAIL + "/", null, null), 404, "RESOURCE_NOT_FOUND");
        var xml = HttpRequest.newBuilder(URI.create("http://localhost:" + port + DETAIL))
                .header("Accept", "application/xml").GET().build();
        verifyError(HTTP.send(xml, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)),
                406, "NOT_ACCEPTABLE");
    }

    /** 개인 정보 경로에 지원하지 않는 메서드를 보내면 405와 허용 메서드를 알려주고 캐시하지 않는지 확인합니다. */
    @Test
    void unsupportedPersonalMethodsKeep405AndNoStore() throws Exception {
        var patch = request("PATCH", GUEST, ORIGIN, null);
        verifyError(patch, 405, "METHOD_NOT_ALLOWED");
        assertPersonal(patch);
        assertThat(patch.headers().firstValue("Allow")).hasValueSatisfying(value -> assertThat(value).contains("POST"));
        var get = request("GET", ELIGIBILITY, null, null);
        verifyError(get, 405, "METHOD_NOT_ALLOWED");
        assertPersonal(get);
    }

    /** DB 오류가 나도 응답에 SQL·테이블 이름 같은 내부 정보가 나오지 않는지 확인합니다. */
    @Test
    void databaseFailureDoesNotLeakInternalDetails() throws Exception {
        jdbc.execute("alter table announcement rename to temporarily_unavailable");
        try {
            var response = request("GET", DETAIL, null, null);
            verifyError(response, 500, "INTERNAL_ERROR");
            assertThat(response.body()).doesNotContain("SQL", "stackTrace", "jdbc", "announcement");
        } finally {
            jdbc.execute("alter table temporarily_unavailable rename to announcement");
        }
    }

    /** DB 제약 위반 메시지에 사용자의 답변 값이 실려 서버 로그에 남지 않는지 확인합니다. */
    @Test
    void databaseErrorsDoNotEchoStoredAnswers() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into guest_draft(token_hash, answers, created_at, expires_at)
                values ('constraint-probe', '{"birthDate":"1990-01-02"}', now(), now() + interval '1 day')
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .hasMessageContaining("violates check constraint")
                .hasMessageNotContaining("1990-01-02");
    }

    /** 누락 항목·단지 없는 주택형은 그대로 보여 주되, 위험한 링크는 빼고 취소 공고에만 취소 URL을 주는지 확인합니다. */
    @Test
    void publishesMissingFieldsAndUnassignedModelsWithoutLeakingUnsafeLinks() throws Exception {
        var cancelled = request("GET", "/api/v1/announcements/1025", null, null);
        assertThat(cancelled.statusCode()).isEqualTo(200);
        try (var expected = new ClassPathResource("fixtures/announcement-detail-cancelled.json").getInputStream()) {
            assertThat(JSON.readTree(cancelled.body())).isEqualTo(JSON.readTree(expected));
        }
        AnnouncementResponseContract.verify(JSON.readTree(cancelled.body()));
        var active = request("GET", "/api/v1/announcements/1026", null, null);
        assertThat(active.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(active.body()).path("cancellationNoticeUrl").isNull()).isTrue();
    }

    /** /error를 직접 호출하면 403인지 확인합니다. */
    @Test
    void directErrorEndpointRemainsForbidden() throws Exception {
        assertThat(request("GET", "/error", null, null).statusCode()).isEqualTo(403);
    }

    /** 개발 환경에서는 화면이 답변 입력과 검증 패널을 켠 채로 열리는지 확인합니다. */
    @Test
    void opensDraftAndInspectionOnDevelopmentScreens() throws Exception {
        assertThat(request("GET", "/notice/1024", null, null).body())
                .contains("data-draft=\"on\"", "data-inspection=\"on\"");
        assertThat(request("GET", "/assets/inspection-fixture.js", null, null).statusCode()).isEqualTo(200);
    }

    /** test 프로필에서 Swagger 문서와 확인 페이지가 열리는지 확인합니다. */
    @Test
    void servesSwaggerAndVerificationPageOnTheApiOrigin() throws Exception {
        var swagger = request("GET", "/swagger-ui/index.html", null, null);
        assertThat(swagger.statusCode()).isEqualTo(200);
        var config = request("GET", "/v3/api-docs/swagger-config", null, null);
        assertThat(config.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(config.body()).path("url").asString()).isEqualTo("/dev/openapi");
        var contract = JSON.readTree(request("GET", "/dev/openapi", null, null).body());
        assertThat(contract.at("/paths/~1guest~1draft/post/responses/501").isMissingNode()).isTrue();
        assertThat(contract.at("/paths/~1guest~1draft/get/responses/501").isMissingNode()).isTrue();
        assertThat(request("GET", "/dev/verify", null, null).body()).contains("Swagger 명세");
        assertThat(request("GET", "/dev/verify.js", null, null).body()).contains("credentials: 'omit'");
    }

    /** 토큰과 비회원 쿠키가 함께 오면 회원으로 처리하고, 토큰이 틀리면 쿠키로 넘어가지 않고 401인지 확인합니다. */
    @Test
    void eligibilityUsesMemberTokenBeforeGuestDraft() throws Exception {
        var draft = request("POST", GUEST, ORIGIN, "{}");
        assertThat(draft.statusCode()).isEqualTo(201);
        String cookie = draft.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        String token = newAccessToken("USER");

        assertThat(supplyEligibility(ELIGIBILITY, null, cookie, ORIGIN).statusCode()).isEqualTo(200);
        var memberResponse = supplyEligibility(ELIGIBILITY, token, cookie, ORIGIN);
        assertThat(memberResponse.statusCode()).isEqualTo(200);
        var result = JSON.readTree(memberResponse.body());
        assertThat(result.path("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.path("deferralCauses").toString()).contains("USER_INPUT_MISSING");
        assertThat(result.path("checks").size()).isZero();
        assertPersonal(memberResponse);
        var withoutCookie = supplyEligibility(ELIGIBILITY, token, null, ORIGIN);
        assertThat(withoutCookie.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(withoutCookie.body())).isEqualTo(result);
        verifyError(supplyEligibility(ELIGIBILITY, "invalid", cookie, ORIGIN), 401, "AUTHENTICATION_REQUIRED");
        verifyError(supplyEligibility(ELIGIBILITY, token, cookie, null), 403, "REQUEST_ORIGIN_REJECTED");
        verifyError(supplyEligibility(ELIGIBILITY + "?housingModelId=0", token, cookie, ORIGIN), 400, "INVALID_REQUEST");
        verifyError(supplyEligibility(DETAIL + "/supplies/9223372036854775807/eligibility", token, null, ORIGIN),
                404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void applicantIsAnAuthenticatedEnumAndCannotOverrideMemberIdentity() throws Exception {
        var token = newAccessToken("USER");
        for (String query : java.util.List.of("applicant=", "applicant=42", "applicant=FIANCE",
                "applicant=SELF&applicant=SPOUSE", "applicant=SPOUSE&memberId=42")) {
            verifyError(supplyEligibility(ELIGIBILITY + "?" + query, token, null, ORIGIN), 400, "INVALID_REQUEST");
        }
        var response = supplyEligibility(ELIGIBILITY + "?applicant=SPOUSE", token, null, ORIGIN);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).path("applicant").asString()).isEqualTo("SPOUSE");
        assertPersonal(response);
        var draft = request("POST", GUEST, ORIGIN, "{}");
        var cookie = draft.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        verifyError(supplyEligibility(ELIGIBILITY + "?applicant=FIANCE", null, cookie, ORIGIN), 400, "INVALID_REQUEST");
        var guest = supplyEligibility(ELIGIBILITY + "?applicant=SPOUSE", null, cookie, ORIGIN);
        assertThat(guest.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(guest.body()).path("applicant").asString()).isEqualTo("SPOUSE");
    }

    private HttpResponse<String> supplyEligibility(String path, String token, String cookie, String origin) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (origin != null) {
            request.header("Origin", origin);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** API 명세의 42개 API가 실제 Controller와 일대일로 맞고, 아직 구현하지 않은 API만 501인지 확인합니다. */
    @Test
    void allMvpOperationsMatchMvcAndOnlyUnimplementedOperationsReturn501() throws Exception {
        // Given: 개발 Swagger와 실제 Spring MVC 매핑, 회원/관리자 테스트 세션.
        var contract = JSON.readTree(request("GET", "/dev/openapi", null, null).body());
        var mapped = new HashSet<String>();
        handlerMapping.getHandlerMethods().keySet().forEach(info -> {
            for (String path : info.getPatternValues()) {
                if (path.startsWith("/api/v1/")) {
                    info.getMethodsCondition().getMethods().forEach(method ->
                            mapped.add(method.name() + " " + path.substring("/api/v1".length())));
                }
            }
        });
        String user = newAccessToken("USER");
        String admin = newAccessToken("ADMIN");
        var documented = new HashSet<String>();
        var skeletons = new HashSet<String>();
        var listed = new HashSet<String>();
        contract.path("x-scaffolding-contract").path("notImplemented").path("operationIds")
                .forEach(id -> listed.add(id.asString()));

        // When: 개발 계약의 모든 operation을 유효한 입력·Origin·인증으로 호출합니다.
        for (var path : contract.path("paths").properties()) {
            for (var method : path.getValue().properties()) {
                String verb = method.getKey().toUpperCase(Locale.ROOT);
                if (!Set.of("GET", "POST", "PUT", "DELETE").contains(verb)) {
                    continue;
                }
                documented.add(verb + " " + path.getKey());
                var definition = method.getValue();
                String operation = definition.path("operationId").asString();
                if (definition.path("responses").has("501")) {
                    skeletons.add(operation);
                }
                var principal = switch (operation) {
                    case "requestAnnouncementSync", "confirmAnnouncementCancellation" -> admin;
                    // 앞선 프로필 PUT의 실행 순서와 무관하게 미작성 회원의 자동 이관을 검사합니다.
                    case "importGuestDraft" -> newAccessToken("USER");
                    // 탈퇴하면 토큰이 무효가 되므로 뒤 operation과 회원을 나눕니다. 비밀번호 세션에는 비밀번호가 있어야 합니다.
                    case "withdrawMember" -> sessionToken(jdbc, jdbc.queryForObject("""
                            insert into member (password_hash, created_at, updated_at) values ('fixture', now(), now())
                            returning id""", Long.class), "USER");
                    default -> user;
                };
                var response = callOperation(verb, path.getKey(), operation, principal);
                if (listed.contains(operation)) {
                    verifyError(response, 501, "NOT_IMPLEMENTED");
                } else {
                    assertThat(response.statusCode()).as("%s response: %s", operation, response.body()).isBetween(200, 399);
                }
            }
        }

        // Then: 회원·비회원 분석 모두 구현되어 501 응답은 미구현 operation 목록과 정확히 일치합니다.
        assertThat(documented).hasSize(44).isEqualTo(mapped);
        assertThat(listed).doesNotContain("analyzeGuestEligibility");
        assertThat(skeletons).doesNotContain("analyzeGuestEligibility");
        assertThat(skeletons).isEqualTo(listed);
    }

    /** 지도 API가 잘못된 좌표 범위·필터·중복 쿼리를 400으로 거절하는지 확인합니다. */
    @Test
    void mapRejectsInvalidBoundsFiltersAndRepeatedParameters() throws Exception {
        // Given/When: 지도 요청에 계약과 다른 쿼리 또는 범위를 넣습니다.
        for (String query : List.of("", "?bbox=1&bbox=2&bbox=3", "?bbox=x&bbox=37&bbox=127&bbox=38", "?bbox=127&bbox=38&bbox=126&bbox=37",
                "?bbox=-181&bbox=37&bbox=127&bbox=38", "?bbox=126&bbox=37&bbox=181&bbox=38", "?bbox=126&bbox=-91&bbox=127&bbox=38",
                "?bbox=126&bbox=37&bbox=127&bbox=91", "?bbox=126&bbox=37&bbox=127&bbox=38&region=OTHER",
                "?bbox=126&bbox=37&bbox=127&bbox=38&districtCode=111", "?bbox=126&bbox=37&bbox=127&bbox=38&housingType=OTHER",
                "?bbox=126&bbox=37&bbox=127&bbox=38&minExclusiveAreaM2=-1", "?bbox=126&bbox=37&bbox=127&bbox=38&maxExclusiveAreaM2=-1",
                "?bbox=126&bbox=37&bbox=127&bbox=38&minExclusiveAreaM2=80&maxExclusiveAreaM2=40",
                "?bbox=126&bbox=37&bbox=127&bbox=38&region=SEOUL&region=GYEONGGI",
                "?bbox=126&bbox=37&bbox=127&bbox=38&keyword=" + "a".repeat(81))) {
            // Then: 조회 서비스의 501 전에 입력 오류를 반환합니다.
            verifyError(request("GET", "/api/v1/announcements/map" + query, null, null), 400, "INVALID_REQUEST");
        }
        verifyError(request("GET", "/api/v1/announcements/map?bbox=126&bbox=37&bbox=127&bbox=38&region=SEOUL"
                + "&housingType=PRIVATE_APT&minExclusiveAreaM2=40&maxExclusiveAreaM2=80", null, null),
                501, "NOT_IMPLEMENTED");
    }

    /** 카카오 콜백 위조와 잘못된 입력을 업무 처리 전에 거절하는지 확인합니다. 이름의 "Unimplemented"는 구현 전 표현이며 지금은 실제 처리 결과를 봅니다. */
    @Test
    void kakaoAndInterestValidateInputBeforeUnimplementedBusinessFlow() throws Exception {
        // Given: 실제 테스트 세션과 가상 카카오 브라우저 결속 쿠키를 사용합니다.
        String token = newAccessToken("USER");
        String callback = "/api/v1/auth/kakao/callback";
        String bound = "mycheongyak_kakao_tx=fixture";

        // When/Then: 콜백 상태·결속이 없으면 403, 승인 코드와 취소 코드가 함께 있으면 400입니다.
        verifyError(request("GET", callback + "?state=fixture&code=ok", null, null), 403, "ACCESS_DENIED");
        verifyError(kakaoRequest(callback + "?code=ok", bound), 403, "ACCESS_DENIED");
        verifyError(kakaoRequest(callback + "?state=fixture&code=ok&error=denied", bound), 400, "INVALID_REQUEST");
        verifyError(kakaoRequest(callback + "?state=fixture&error=denied&error_description=", bound),
                403, "ACCESS_DENIED");
        verifyError(kakaoRequest(callback + "?state=fixture&error=denied&error_description=User%20denied%20access", bound),
                403, "ACCESS_DENIED");
        verifyError(request("GET", "/api/v1/auth/kakao?mode=SIGNUP", null, null), 400, "INVALID_REQUEST");
        verifyError(request("GET", "/api/v1/auth/kakao?mode=LOGIN&notifyInApp=false", null, null), 400, "INVALID_REQUEST");
        assertThat(request("GET", "/api/v1/auth/kakao?mode=SIGNUP&notifyInApp=false&notifyEmail=true", null, null)
                .statusCode()).isEqualTo(302);

        // When/Then: 회원 쓰기는 요청의 필수 값·중복을 먼저 검사합니다.
        verifyError(memberJson("/api/v1/interests/1024", token, "{\"status\":\"UNKNOWN\"}"), 400, "INVALID_REQUEST");
        verifyError(memberJson("/api/v1/interests/1024", token, "{\"status\":\"APPLIED\",\"bookmarked\":null}"),
                400, "INVALID_REQUEST");
        String item = "{\"type\":\"CORRECTED\",\"channel\":\"EMAIL\",\"enabled\":true}";
        verifyError(memberJson("/api/v1/notifications/settings", token, "{\"items\":[" + item + "," + item + "]}"),
                400, "INVALID_REQUEST");
        verifyError(memberJson("/api/v1/notifications/settings", token, "{\"items\":[" + item + "]}"),
                409, "EMAIL_NOT_VERIFIED");
    }

    private HttpResponse<String> kakaoRequest(String path, String cookie) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Cookie", cookie).GET();
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> memberJson(String path, String token, String payload) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(payload));
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 가족 정보 수집을 꺼 두면 비회원·회원·초안 이관 어느 길로도 저장되지 않는지 확인합니다. */
    @Test
    void disabledCollectionRejectsGuestMemberAndDraftImportInputs() throws Exception {
        // Given: 두 수집 정책이 꺼져 있고, 과거에 수집된 가상 가족 데이터가 임시 DB에 있습니다.
        String access = newAccessToken("USER");
        String draftToken = Base64.getUrlEncoder().withoutPadding().encodeToString(new SecureRandom().generateSeed(32));
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(draftToken.getBytes(StandardCharsets.UTF_8)));
        String family = """
                {"spouse":{"ownsHome":false}}
                """;
        jdbc.update("""
                insert into guest_draft (token_hash, answers, created_at, expires_at)
                values (?, cast(? as jsonb), now(), now() + interval '168 hours')
                """, hash, family);
        String cookie = "mycheongyak_draft=" + draftToken;

        // When/Then: 후기 가족 정보를 직접 POST·PUT하거나 이전 초안을 이관해도 400입니다.
        verifyError(request("POST", GUEST, ORIGIN, family), 400, "INVALID_REQUEST");
        verifyError(request("POST", GUEST, ORIGIN, "{\"unbornChildCount\":0}"), 400, "INVALID_REQUEST");
        verifyError(HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + GUEST))
                .header("Origin", ORIGIN).header("Cookie", cookie).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(family)).build(), HttpResponse.BodyHandlers.ofString()),
                400, "INVALID_REQUEST");
        verifyError(HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile"))
                .header("Authorization", "Bearer " + access).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(family)).build(), HttpResponse.BodyHandlers.ofString()),
                400, "INVALID_REQUEST");
        verifyError(HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/members/me/profile/import-draft"))
                .header("Origin", ORIGIN).header("Authorization", "Bearer " + access).header("Cookie", cookie)
                .header("Idempotency-Key", UUID.randomUUID().toString()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"consent\":true,\"overwriteExisting\":false}"))
                .build(), HttpResponse.BodyHandlers.ofString()), 400, "INVALID_REQUEST");
        assertThat(jdbc.queryForObject("select count(*) from guest_draft where token_hash = ?", Long.class, hash))
                .isEqualTo(1);
    }

    /** 요청 제한 통계는 관리자만 볼 수 있는지 확인합니다. */
    @Test
    void rateLimitMetricsAreAvailableToLocalAdministratorOnly() throws Exception {
        // Given: 거절 지표가 있는 테스트 앱과 일반·관리자 세션을 준비합니다.
        for (int i = 0; i < 5; i++) {
            rateLimiter.requireIdentity("account", Long.MAX_VALUE);
        }
        assertThatThrownBy(() -> rateLimiter.requireIdentity("account", Long.MAX_VALUE))
                .isInstanceOf(RateLimitExceeded.class);
        String path = "/actuator/metrics/mycheongyak.rate_limit.rejected";

        // When/Then: 익명과 일반 회원은 거절되고 ADMIN은 정책·키 종류별 지표를 읽습니다.
        verifyError(request("GET", path, null, null), 401, "AUTHENTICATION_REQUIRED");
        verifyError(interestRequest("GET", path, newAccessToken("USER"), null), 403, "ACCESS_DENIED");
        var metrics = interestRequest("GET", path, newAccessToken("ADMIN"), null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(metrics.body()).path("name").asString()).isEqualTo("mycheongyak.rate_limit.rejected");
        assertThat(metrics.body()).contains("policy", "kind").doesNotContain(Long.toString(Long.MAX_VALUE));
    }

    @Test
    void memberReadsRequireAuthenticationAndKeepEmptyProfilesEmpty(@Autowired EntityManager entities) throws Exception {
        String token = newAccessToken("USER");
        long member = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        for (String path : List.of("/api/v1/members/me/profile", "/api/v1/members/me/preferences")) {
            verifyError(request("GET", path, null, null), 401, "AUTHENTICATION_REQUIRED");
        }
        assertEmptyMember(token);
        assertThat(entities.find(MemberProfile.class, member)).isNull();
        assertThat(entities.find(MemberPreference.class, member)).isNull();
    }

    @Test
    void profileAndPreferenceOperationsEnforceMemberRateLimits(@Autowired RateLimitSettings settings,
                                                               @Autowired EntityManager entities) throws Exception {
        for (String resource : List.of("profile", "preferences")) {
            String token = newAccessToken("USER");
            long member = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
            String path = "/api/v1/members/me/" + resource;

            // 호출자별 한도를 실제 필터와 같은 버킷에서 소진하고 마지막 요청은 HTTP로 검증합니다.
            exhaustMemberLimit(settings, "read", member);
            assertMemberRateLimited(interestRequest("GET", path, token, null));
            exhaustMemberLimit(settings, "write", member);
            var response = "profile".equals(resource) ? putProfile(token, "{\"ownsHome\":false}")
                    : putPreferences(token, "{\"preferredRegions\":[\"SEOUL\"],\"facilityCategories\":[]}");
            assertMemberRateLimited(response);
            assertThat(entities.find(MemberProfile.class, member)).isNull();
            assertThat(entities.find(MemberPreference.class, member)).isNull();
        }
        assertEmptyMember(newAccessToken("USER"));
    }

    private void exhaustMemberLimit(RateLimitSettings settings, String group, long member) {
        long capacity = settings.policies().get(group).requests();
        for (long index = 0; index < capacity; index++) {
            rateLimiter.requireIdentity(group, member);
        }
    }

    private static void assertMemberRateLimited(HttpResponse<String> response) {
        verifyError(response, 429, "RATE_LIMITED");
        assertThat(response.headers().firstValue("Retry-After").orElseThrow()).matches("[1-9][0-9]*");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
    }

    @Test
    void memberReadsPreserveOwnershipDatesAndRevision(@Autowired EntityManager entities,
                                                     @Autowired TransactionTemplate transactions) throws Exception {
        // Given: 가상 회원 한 명에게만 소유자별 이력과 선호를 저장합니다.
        String owner = newAccessToken("USER");
        String other = newAccessToken("USER");
        long id = Long.parseLong(SignedJWT.parse(owner).getJWTClaimsSet().getSubject());
        transactions.executeWithoutResult(status -> seedMemberAnswers(entities, id));

        // When: 서로 다른 회원의 인증 세션으로 같은 경로를 조회합니다.
        var profile = memberRead("profile", owner);
        var preferences = memberRead("preferences", owner);
        assertEmptyMember(other);

        // Then: 미입력과 실제 입력을 구별하고 소유자별 키와 이력을 유지합니다.
        assertThat(preferences).isEqualTo(JSON.readTree("""
                {"preferredRegions":["GYEONGGI","SEOUL"],"facilityCategories":["PARK","SUBWAY"],
                 "preferredHousingTypes":["HAPPY_RENTAL","PRIVATE_APT"]}
                """));
        assertThat(profile).isEqualTo(JSON.readTree("""
                {
                 "revision":1,"applyingWith":"ALONE","maritalStatus":"MARRIED","birthDate":null,
                 "isHouseholder":false,"ownsHome":null,"ownedHomePreviously":null,"disposedHomeOn":null,
                 "hasDisqualifiedWinCancellation":null,"disqualifiedWonOn":null,
                 "hasWinningHistory":null,"householdSize":null,"childCount":0,"householdMembersComplete":null,
                 "householdOwnedHomeCount":null,"ownedHomesComplete":null,"monthlyApplicantIncomeWon":null,
                 "unbornChildCount":null,"isSingleParentHousehold":null,"employmentStartedOn":null,
                 "totalEmploymentMonths":null,"marriagePlannedOn":null,"paidIncomeTaxForFiveYears":null,
                 "monthlyHouseholdIncomeWon":null,"householdAssetsWon":null,"realEstateAssetsWon":null,
                 "carValueWon":null,"dualIncome":null,"youthStatus":null,"graduatedOn":null,
                 "monthlyParentIncomeWon":null,"parentAssetsWon":null,"supportStatus":null,
                 "factConfirmationDates":{"householdConfirmedOn":"2025-01-01","housingConfirmedOn":"2025-02-01",
                   "incomeAssetConfirmedOn":"2025-03-01","subscriptionConfirmedOn":"2025-04-01",
                   "incomeReferenceYear":2024,"assetReferenceYear":2025},
                 "residence":{"current":{"sidoCode":"11","sigunguCode":null},"overseasStayExceeded":null,
                   "currentlyInKorea":null,"overseasStayBusinessExempt":null,
                   "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                 "winningHistory":[{"wonOn":null,"type":"APPLICANT","supplyCategory":null,
                   "specialSupplyExemptionType":null,"rewinningRestrictionUntil":null}],
                 "spouse":{"marriedOn":null,"remarriedToSamePerson":null,"sameResidentRegisterAsApplicant":null,
                   "ownsHome":null,
                   "ownedHomePreviously":null,"disposedHomeOn":null,"hasWinningHistory":null,
                   "hasDisqualifiedWinCancellation":null,"disqualifiedWonOn":null,
                   "monthlyIncomeWon":null,"birthDate":null,"isHouseholder":null,"paidIncomeTaxForFiveYears":false,
                   "subscriptionAccount":{"hasAccount":true,"type":null,"qualifyingJoinedOn":null,
                     "recognizedAmountWon":null,"openedOn":null,"recognizedPaymentCount":null,
                     "recognizedPaymentWon":null,"depositWon":null,"wasUsedForWinning":null},
                   "winningHistory":[{"wonOn":null,"type":"SPOUSE","supplyCategory":null,
                     "specialSupplyExemptionType":null,"rewinningRestrictionUntil":null}]},
                 "household":[{"memberKey":"family-a","relationship":"OTHER","birthDate":null,"ownsHome":null,
                   "joinedHouseholdOn":null,"ownsHomePreviously":true,"disposedHomeOn":null,
                   "sameResidentRegister":null,"registeredWith":null,"actuallyResidingTogether":null,
                   "isUnmarried":null,"overseasStayExceeded":null,"spouseOwnsHome":null,
                   "isAdopted":null,"adoptedOn":null,
                   "winningHistory":[{"wonOn":null,"type":"HOUSEHOLD_MEMBER","supplyCategory":null,
                     "specialSupplyExemptionType":null,"rewinningRestrictionUntil":null}]}],
                 "ownedHomes":[{"homeKey":"home-a","ownerRole":"HOUSEHOLD_MEMBER","ownerMemberKey":"family-a",
                   "ownershipNeedsReconfirmation":false}]
                }
                """));
        assertThat(memberRead("profile", owner)).isEqualTo(profile);
        assertThat(memberRead("preferences", owner)).isEqualTo(preferences);
        assertThat(entities.find(MemberProfile.class, id).revision()).isEqualTo(1);
    }

    private void assertEmptyMember(String token) throws Exception {
        assertThat(memberRead("profile", token)).isEqualTo(profileExample("profile", "get", "200", "empty"));
        assertThat(memberRead("preferences", token)).isEqualTo(profileExample("preferences", "get", "200", "empty"));
        assertThat(memberRead("profile", token)).isEqualTo(JSON.readTree("{}"));
        assertThat(memberRead("preferences", token)).isEqualTo(JSON.readTree("""
                {"preferredRegions":[],"facilityCategories":[],"preferredHousingTypes":[]}
                """));
    }

    private JsonNode profileExample(String resource, String method, String status, String name) throws IOException {
        try (var input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            var example = new YAMLMapper().readTree(input).path("paths").path("/members/me/" + resource)
                    .path(method).path("responses").path(status).path("content").path("application/json")
                    .path("examples").path(name).path("value");
            assertThat(example.isObject()).isTrue();
            return example;
        }
    }

    private JsonNode memberRead(String resource, String token) throws Exception {
        var response = interestRequest("GET", "/api/v1/members/me/" + resource, token, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertPersonal(response);
        return JSON.readTree(response.body());
    }

    private static void seedMemberAnswers(EntityManager entities, long id) {
        var now = OffsetDateTime.now();
        var profile = new MemberProfile(id, MemberProfile.ApplyingWith.ALONE, MemberProfile.MaritalStatus.MARRIED, now);
        entities.persist(profile);
        entities.flush();
        profile.replaceFacts(JSON.readValue("""
                {"childCount":0,"isHouseholder":false}
                """, MemberProfile.Facts.class), JSON.readValue("""
                {"householdConfirmedOn":"2025-01-01","housingConfirmedOn":"2025-02-01",
                 "incomeAssetConfirmedOn":"2025-03-01","subscriptionConfirmedOn":"2025-04-01",
                 "incomeReferenceYear":2024,"assetReferenceYear":2025}
                """, MemberProfile.ConfirmationDates.class), JSON.readValue("""
                {"currentSidoCode":"11","continuousSidoCode":"11","continuousSidoSince":"2020-01-01"}
                """, ProfileResidence.class), null, now);
        entities.persist(new MemberProfileSpouse(id, JSON.readValue("""
                {"paidIncomeTaxForFiveYears":false}
                """, MemberProfileSpouse.Facts.class), null, JSON.readValue("""
                {"accountHasAccount":true}
                """, ProfileSubscription.class)));
        var member = new MemberHouseholdMember(id, "family-a", (short) 0, JSON.readValue("""
                {"relationship":"OTHER","ownsHomePreviously":true}
                """, MemberHouseholdMember.Facts.class));
        entities.persist(member);
        entities.persist(new MemberOwnedHome(id, "home-a", (short) 0, MemberOwnedHome.OwnerRole.HOUSEHOLD_MEMBER,
                member.id(), null));
        for (var role : MemberWinningRecord.OwnerRole.values()) {
            entities.persist(new MemberWinningRecord(id, role,
                    role == MemberWinningRecord.OwnerRole.HOUSEHOLD_MEMBER ? member.id() : null,
                    new MemberWinningRecord.Facts(null, role.name(), null, null, null)));
        }
        var preferences = new MemberPreference(id, now);
        preferences.replace(Set.of(MemberPreference.Region.SEOUL, MemberPreference.Region.GYEONGGI),
                Set.of(MemberPreference.Facility.SUBWAY, MemberPreference.Facility.PARK),
                Set.of(MemberPreference.HousingType.PRIVATE_APT, MemberPreference.HousingType.HAPPY_RENTAL), now);
        entities.persist(preferences);
    }

    @Test
    void preferencesPutCreatesSortsAndClearsSelections(@Autowired EntityManager entities) throws Exception {
        String token = newAccessToken("USER");
        long id = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        String input = """
                {"preferredRegions":["SEOUL","GYEONGGI"],"facilityCategories":["SUBWAY","PARK"],
                 "preferredHousingTypes":["PRIVATE_APT","HAPPY_RENTAL"]}
                """;
        var sorted = JSON.readTree("""
                {"preferredRegions":["GYEONGGI","SEOUL"],"facilityCategories":["PARK","SUBWAY"],
                 "preferredHousingTypes":["HAPPY_RENTAL","PRIVATE_APT"]}
                """);
        var response = savedPreferences(token, input);
        assertThat(response).isEqualTo(profileExample("preferences", "put", "200", "replaced"));
        assertThat(response).isEqualTo(sorted);
        assertThat(memberRead("preferences", token)).isEqualTo(profileExample("preferences", "get", "200", "saved"));
        assertThat(memberRead("preferences", token)).isEqualTo(sorted);
        assertThat(savedPreferences(token, input)).isEqualTo(sorted);
        assertThat(memberRead("preferences", token)).isEqualTo(sorted);

        // 선택 항목인 주택 유형을 생략한 요청도 기존 세 집합을 모두 교체합니다.
        assertThat(savedPreferences(token, """
                {"preferredRegions":[],"facilityCategories":["GYM"]}
                """)).isEqualTo(JSON.readTree("""
                {"preferredRegions":[],"facilityCategories":["GYM"],"preferredHousingTypes":[]}
                """));
        String empty = """
                {"preferredRegions":[],"facilityCategories":[],"preferredHousingTypes":[]}
                """;
        assertThat(savedPreferences(token, empty)).isEqualTo(JSON.readTree(empty));
        assertEmptyMember(token);
        assertThat(entities.find(MemberProfile.class, id)).isNull();
    }

    @Test
    void preferencesPutOnlyChangesOwnersSelections(@Autowired EntityManager entities,
                                                   @Autowired TransactionTemplate transactions) throws Exception {
        String owner = newAccessToken("USER");
        String other = newAccessToken("USER");
        long id = Long.parseLong(SignedJWT.parse(owner).getJWTClaimsSet().getSubject());
        long otherId = Long.parseLong(SignedJWT.parse(other).getJWTClaimsSet().getSubject());
        transactions.executeWithoutResult(status -> {
            seedMemberAnswers(entities, id);
            seedMemberAnswers(entities, otherId);
        });
        var profile = memberRead("profile", owner);
        var before = entities.find(MemberProfile.class, id);
        var otherProfile = memberRead("profile", other);
        var otherSelections = memberRead("preferences", other);
        String replacement = """
                {"preferredRegions":["SEOUL"],"facilityCategories":["MEDICAL"],"preferredHousingTypes":["PUBLIC_SALE"]}
                """;
        assertThat(savedPreferences(owner, replacement)).isEqualTo(JSON.readTree(replacement));
        assertThat(memberRead("preferences", owner)).isEqualTo(JSON.readTree(replacement));
        assertThat(memberRead("profile", owner)).isEqualTo(profile);
        assertThat(memberRead("profile", other)).isEqualTo(otherProfile);
        assertThat(memberRead("preferences", other)).isEqualTo(otherSelections);
        transactions.executeWithoutResult(status -> {
            var saved = entities.find(MemberPreference.class, id);
            assertThat(saved.regions()).containsExactly(MemberPreference.Region.SEOUL);
            assertThat(saved.facilities()).containsExactly(MemberPreference.Facility.MEDICAL);
            assertThat(saved.housingTypes()).containsExactly(MemberPreference.HousingType.PUBLIC_SALE);
            var after = entities.find(MemberProfile.class, id);
            assertThat(after.revision()).isEqualTo(before.revision());
            assertThat(after.confirmationDates()).isEqualTo(before.confirmationDates());
        });
    }

    @Test
    void preferencesPutRejectsInvalidRequestsWithoutChangingData() throws Exception {
        String token = newAccessToken("USER");
        String valid = """
                {"preferredRegions":["SEOUL"],"facilityCategories":["PARK"],"preferredHousingTypes":["PRIVATE_APT"]}
                """;
        verifyError(request("PUT", "/api/v1/members/me/preferences", ORIGIN, valid), 401, "AUTHENTICATION_REQUIRED");
        var original = savedPreferences(token, valid);
        for (String invalid : List.of(
                valid.replace("SEOUL", "INVALID"), valid.replace("PARK", "INVALID"),
                valid.replace("PRIVATE_APT", "INVALID"),
                valid.replace("SEOUL", "SEOUL\",\"SEOUL"), valid.replace("PARK", "PARK\",\"PARK"),
                valid.replace("PRIVATE_APT", "PRIVATE_APT\",\"PRIVATE_APT"),
                valid.replace("[\"SEOUL\"]", "null"), valid.replace("[\"PARK\"]", "null"),
                valid.replace("[\"PRIVATE_APT\"]", "null"),
                "{\"preferredRegions\":[]}", "{\"facilityCategories\":[]}")) {
            verifyError(putPreferences(token, invalid), 400, "INVALID_REQUEST");
        }
        assertThat(memberRead("preferences", token)).isEqualTo(original);
    }

    @Test
    void preferencesPutRollsBackAllSelectionsAfterFlush(@Autowired MemberProfileService service,
                                                       @Autowired TransactionTemplate transactions,
                                                       @Autowired EntityManager entities) throws Exception {
        String token = newAccessToken("USER");
        long id = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        var original = savedPreferences(token, """
                {"preferredRegions":["SEOUL"],"facilityCategories":["PARK"],"preferredHousingTypes":["PRIVATE_APT"]}
                """);
        var changed = new MemberProfileService.Preferences(List.of("GYEONGGI"), List.of("GYM"), List.of("PUBLIC_SALE"));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            service.replacePreferences(id, changed);
            entities.flush();
            entities.clear();
            assertThat(service.readPreferences(id)).isEqualTo(changed);
            throw new IllegalStateException("rollback after preference flush");
        })).isInstanceOf(IllegalStateException.class).hasMessage("rollback after preference flush");
        assertThat(memberRead("preferences", token)).isEqualTo(original);
    }

    @Test
    void preferencesPutSerializesConcurrentCreatesAndReplacements() throws Exception {
        String token = newAccessToken("USER");
        String first = """
                {"preferredRegions":["SEOUL"],"facilityCategories":["PARK"],"preferredHousingTypes":["PRIVATE_APT"]}
                """;
        String second = """
                {"preferredRegions":["GYEONGGI"],"facilityCategories":["GYM"],"preferredHousingTypes":["PUBLIC_SALE"]}
                """;
        racePreferences(token, first, second);
        racePreferences(token, first.replace("PARK", "SUBWAY"), second.replace("GYM", "MEDICAL"));
    }

    private void racePreferences(String token, String first, String second) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return savedPreferences(token, first);
            });
            var b = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return savedPreferences(token, second);
            });
            assertThat(a.get(20, TimeUnit.SECONDS)).isEqualTo(JSON.readTree(first));
            assertThat(b.get(20, TimeUnit.SECONDS)).isEqualTo(JSON.readTree(second));
        }
        assertThat(memberRead("preferences", token)).isIn(JSON.readTree(first), JSON.readTree(second));
    }

    private JsonNode savedPreferences(String token, String body) throws IOException, InterruptedException {
        var response = putPreferences(token, body);
        assertThat(response.statusCode()).isEqualTo(200);
        assertPersonal(response);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> putPreferences(String token, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/preferences"))
                .header("Authorization", "Bearer " + token).header("Origin", ORIGIN)
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void profileReadReturnsMinimalStoredResponse(@Autowired EntityManager entities,
                                                 @Autowired TransactionTemplate transactions) throws Exception {
        String token = newAccessToken("USER");
        long id = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        transactions.executeWithoutResult(status -> entities.persist(new MemberProfile(id,
                MemberProfile.ApplyingWith.ALONE, MemberProfile.MaritalStatus.SINGLE, OffsetDateTime.now())));
        assertThat(memberRead("profile", token)).isEqualTo(JSON.readTree("""
                {"revision":0,"applyingWith":"ALONE","maritalStatus":"SINGLE","winningHistory":[],"household":[],"ownedHomes":[]}
                """));
        assertThat(memberRead("profile", token)).isEqualTo(profileExample("profile", "get", "200", "minimal"));
        var conflict = putProfile(token, "{}");
        assertThat(conflict.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(JSON.readTree(conflict.body())).isEqualTo(profileExample("profile", "put", "409", "revisionConflict"));
        verifyError(conflict, 409, "STATE_CONFLICT");
        assertThat(JSON.readTree(conflict.body()).path("message").asString()).isEqualTo("현재 상태와 충돌하는 요청입니다.");
    }

    @Test
    void profilePutChecksRevisionPrivacyAndMemberIsolation() throws Exception {
        verifyError(request("PUT", "/api/v1/members/me/profile", ORIGIN, "{}"), 401, "AUTHENTICATION_REQUIRED");
        String token = newAccessToken("USER");
        String other = newAccessToken("USER");
        var untouched = memberRead("profile", other);
        verifyError(putProfile(token, "{\"childCount\":0}"), 400, "INVALID_REQUEST");
        verifyError(putProfile(token, "{\"unbornChildCount\":0}"), 400, "INVALID_REQUEST");
        verifyError(putProfile(token, "{\"revision\":0}"), 409, "STATE_CONFLICT");
        assertThat(memberRead("profile", token).isEmpty()).isTrue();
        var created = putProfile(token, "{\"revision\":null,\"ownsHome\":false}");
        assertThat(created.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(created.body())).isEqualTo(memberRead("profile", token));
        assertThat(JSON.readTree(created.body()).path("revision").longValue()).isZero();

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writes = List.of(true, false).stream().map(value -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return putProfile(token, "{\"revision\":0,\"ownsHome\":" + value + "}");
            })).toList();
            var first = writes.get(0).get(30, TimeUnit.SECONDS);
            var second = writes.get(1).get(30, TimeUnit.SECONDS);
            assertThat(List.of(first.statusCode(), second.statusCode())).containsExactlyInAnyOrder(200, 409);
            verifyError(first.statusCode() == 409 ? first : second, 409, "STATE_CONFLICT");
            assertThat(JSON.readTree((first.statusCode() == 200 ? first : second).body()))
                    .isEqualTo(memberRead("profile", token));
        }
        var original = memberRead("profile", token);
        assertThat(original.path("revision").longValue()).isOne();
        for (String body : List.of("{}", "{\"revision\":null}", "{\"revision\":0}")) {
            verifyError(putProfile(token, body), 409, "STATE_CONFLICT");
        }
        assertThat(memberRead("profile", token)).isEqualTo(original);
        assertThat(memberRead("profile", other)).isEqualTo(untouched);
    }

    private HttpResponse<String> putProfile(String token, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile"))
                .header("Authorization", "Bearer " + token).header("Origin", ORIGIN)
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String newAccessToken(String role) throws Exception {
        long memberId = jdbc.queryForObject(
                "insert into member (role, created_at, updated_at) values (?, now(), now()) returning id",
                Long.class, role);
        return sessionToken(jdbc, memberId, role);
    }

    static String sessionToken(JdbcTemplate jdbc, long memberId, String role) throws Exception {
        UUID sessionId = jdbc.queryForObject("""
                insert into member_session (member_id, auth_method, refresh_hash, created_at, expires_at)
                values (?, 'PASSWORD', ?, now(), now() + interval '14 days') returning id
                """, UUID.class, memberId, new SecureRandom().generateSeed(32));
        var now = Instant.now();
        return sign(new JWTClaimsSet.Builder().issuer(JWT_ISSUER).audience(JWT_AUDIENCE)
                .subject(Long.toString(memberId)).claim("sid", sessionId.toString()).claim("role", role)
                .issueTime(Date.from(now.minusSeconds(5))).expirationTime(Date.from(now.plusSeconds(900))).build(),
                ACCESS_TEST_KEY);
    }

    private void seedOneTimeToken(String purpose) throws Exception {
        long member = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(ONE_TIME_TOKEN.getBytes(StandardCharsets.US_ASCII));
        jdbc.update("delete from member_one_time_token where token_hash = ?", hash);
        jdbc.update("""
                insert into member_one_time_token (member_id, purpose, token_hash, created_at, expires_at)
                values (?, ?, ?, now(), now() + interval '30 minutes')
                """, member, purpose, hash);
    }

    /** 콜백 대기 또는 이 회원의 연결 대기 거래를 만듭니다. state와 결속 값은 모두 ONE_TIME_TOKEN입니다. */
    private void seedKakaoTransaction(boolean linkPending, String token) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(ONE_TIME_TOKEN.getBytes(StandardCharsets.US_ASCII));
        long member = Long.parseLong(com.nimbusds.jwt.SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        jdbc.update("delete from kakao_login_transaction where state_hash = ?", hash);
        jdbc.update("""
                insert into kakao_login_transaction (state_hash, browser_binding_hash, mode, status, created_at,
                    expires_at, consumed_at, kakao_subject, link_member_id)
                values (?, ?, 'LOGIN', ?, now(), now() + interval '10 minutes', ?, ?, ?)
                """, hash, hash, linkPending ? "LINK_PENDING" : "PENDING",
                linkPending ? OffsetDateTime.now() : null, linkPending ? "contract" : null,
                linkPending ? member : null);
    }

    private HttpResponse<String> callOperation(String verb, String template, String operation, String token) throws Exception {
        String path = template.replace("{date}", "2026-11-20").replace("{complexId}", "1101")
                .replace("{supplyId}", "2050").replace("{modelId}", "3101").replaceAll("\\{[^}]+}", "1024");
        if ("markMyNotificationRead".equals(operation)) {
            path = "/notifications/" + seedNotification(token) + "/read";
        } else if ("getWalkingRoute".equals(operation)) {
            // 표본 단지는 좌표 미확인이라 외부 호출 없이 LOCATION_UNCONFIRMED로 답합니다.
            jdbc.update("""
                    insert into facility (id, source, source_key, category, name, latitude, longitude, fetched_at)
                    values (1024, 'TEST', 'contract', 'PARK', '시설', 37.5, 126.9, now()) on conflict (id) do nothing""");
        } else if (Set.of("confirmPasswordReset", "confirmEmailVerification").contains(operation)) {
            seedOneTimeToken("confirmPasswordReset".equals(operation) ? "PASSWORD_RESET" : "EMAIL_VERIFICATION");
        } else if ("confirmAnnouncementCancellation".equals(operation)) {
            jdbc.update("""
                    insert into announcement (id, source, house_manage_no, notice_no, title, region, notice_date,
                        source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                    values (999901, 'MYHOME', 'CANCEL-TMP', 'CANCEL-TMP', '임시 공고', 'SEOUL', date '2026-12-01',
                        'ACTIVE', 1, 'cancel-tmp', now(), now()) on conflict (id) do nothing""");
            path = "/admin/announcements/999901/cancellation";
        }
        path += switch (operation) {
            case "listAnnouncementMapPins" -> "?bbox=126.9&bbox=37.4&bbox=127.0&bbox=37.6";
            case "getCalendarSummary" -> "?from=2026-11-01&to=2026-11-30";
            case "completeKakaoLogin" -> "?code=fixture&state=" + ONE_TIME_TOKEN;
            default -> "";
        };
        var exampleBodies = Map.ofEntries(
                Map.entry("createGuestDraft", "{}"),
                Map.entry("replaceGuestDraft", "{}"),
                Map.entry("signUp", "{\"email\":\"fixture@example.test\",\"password\":\"fixture\",\"notificationChoice\":{\"inApp\":false,\"email\":false}}"),
                Map.entry("login", "{\"email\":\"fixture@example.test\",\"password\":\"fixture\"}"),
                Map.entry("requestPasswordReset", "{\"email\":\"fixture@example.test\"}"),
                Map.entry("confirmPasswordReset", "{\"token\":\"" + ONE_TIME_TOKEN + "\",\"newPassword\":\"fixture\"}"),
                Map.entry("confirmEmailVerification", "{\"token\":\"" + ONE_TIME_TOKEN + "\"}"),
                Map.entry("completeKakaoLink", "{\"consent\":true}"),
                Map.entry("withdrawMember", "{\"confirmation\":\"WITHDRAW\"}"),
                Map.entry("replaceMyProfile", "{}"),
                Map.entry("importGuestDraft", "{\"consent\":true,\"overwriteExisting\":false}"),
                Map.entry("replaceMyPreferences", "{\"preferredRegions\":[],\"facilityCategories\":[]}"),
                Map.entry("requestAnnouncementSync", "{\"source\":\"MYHOME\"}"),
                Map.entry("confirmAnnouncementCancellation", "{\"officialUrl\":\"https://example.test/cancel\","
                        + "\"publishedOn\":\"2026-12-01\",\"entireNotice\":true}"),
                Map.entry("searchRecommendations", "{\"scope\":\"ALL\"}"),
                Map.entry("estimateFinances", "{}"),
                Map.entry("saveMyInterest", "{\"status\":\"PLANNED\"}"),
                Map.entry("replaceMyNotificationSettings", "{\"items\":[]}")
        );
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", ORIGIN);
        if (!Set.of("listAnnouncements", "getAnnouncement", "createGuestDraft", "getGuestDraft", "replaceGuestDraft",
                "deleteGuestDraft", "analyzeGuestEligibility").contains(operation)) {
            request.header("Authorization", "Bearer " + token);
        }
        if ("reissue".equals(operation)) {
            String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(new SecureRandom().generateSeed(32));
            long member = jdbc.queryForObject(
                    "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(refresh.getBytes(StandardCharsets.US_ASCII));
            jdbc.update("""
                    insert into member_session (member_id, auth_method, refresh_hash, created_at, expires_at)
                    values (?, 'PASSWORD', ?, now(), now() + interval '14 days')
                    """, member, hash);
            request.header("Cookie", "mycheongyak_refresh=" + refresh);
        }
        if (Set.of("completeKakaoLogin", "completeKakaoLink").contains(operation)) {
            seedKakaoTransaction("completeKakaoLink".equals(operation), token);
            request.header("Cookie", "mycheongyak_kakao_tx=" + ONE_TIME_TOKEN);
        }
        if (Set.of("importGuestDraft", "getGuestDraft", "replaceGuestDraft", "deleteGuestDraft",
                "analyzeGuestEligibility").contains(operation)) {
            var draft = request("POST", GUEST, ORIGIN, "{}");
            assertThat(draft.statusCode()).isEqualTo(201);
            String cookie = draft.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
            request.header("Cookie", cookie);
            if ("importGuestDraft".equals(operation)) {
                request.header("Idempotency-Key", UUID.randomUUID().toString());
            }
        }
        String body = exampleBodies.get(operation);
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return HTTP.send(request.method(verb, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** "확정인데 세대수 없음", "종료일이 시작일보다 앞섬" 같은 데이터를 DB가 거부하는지 확인합니다. */
    @Test
    void rejectsInvalidQuantityAndScheduleDatesAtTheDatabase() {
        for (String update : Set.of("status = 'CONFIRMED', household_count = NULL",
                "status = 'SOURCE_EMPTY', household_count = 1", "status = 'UNVERIFIED_MAPPING', household_count = 1",
                "status = 'CONFIRMED', household_count = -1")) {
            assertThatThrownBy(() -> jdbc.update("update housing_model_supply set " + update
                    + " where housing_model_id = 3101 and supply_id = 2050"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("model_supply_quantity");
        }
        assertThatThrownBy(() -> jdbc.update(
                "update announcement_schedule set ends_on = starts_on - 1 where id = 4101"))
                .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("schedule_dates");
    }

    /** 다른 공고의 공급·주택형·단지를 연결한 데이터를 DB가 거부하는지 확인합니다. */
    @Test
    void rejectsCrossAnnouncementSupplyModelAndComplexReferences() {
        jdbc.update("""
                insert into announcement (id, source, house_manage_no, notice_no, title, region, source_status,
                revision, notice_fingerprint, updated_at, last_seen_at)
                values (9401, 'FIXTURE', 'cross', 'cross', 'Other', 'SEOUL', 'ACTIVE', 1, 'cross', now(), now())
                """);
        try {
            jdbc.update("insert into announcement_supply (id, announcement_id, type) values (9402, 9401, 'GENERAL')");
            jdbc.update("insert into housing_model (id, announcement_id, model_key, model_no, source_supply_counts)"
                    + " values (9403, 9401, 'cross', 'cross', '{}')");
            assertThatThrownBy(() -> jdbc.update("update announcement_schedule set supply_id = 9402 where id = 4103"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("foreign key");
            assertThatThrownBy(() -> jdbc.update("update housing_model_supply set supply_id = 9402 where housing_model_id"
                    + " = 3101 and supply_id = 2050")).isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("foreign key");
            assertThatThrownBy(() -> jdbc.update("update housing_model_supply set housing_model_id = 9403 where"
                    + " housing_model_id = 3101 and supply_id = 2050")).isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("foreign key");
            assertThatThrownBy(() -> jdbc.update("update housing_model set notice_complex_id = 1101 where id = 9403"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("foreign key");
        } finally {
            jdbc.update("delete from housing_model where id = 9403");
            jdbc.update("delete from announcement_supply where id = 9402");
            jdbc.update("delete from announcement where id = 9401");
        }
    }

    private HttpResponse<String> request(String method, String path, String origin, String body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return HTTP.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void verifyError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as("API status for %s", code).isEqualTo(status);
        JsonNode error = JSON.readTree(response.body());
        assertThat(error.propertyNames()).isEqualTo(Set.of("code", "message"));
        assertThat(error.path("code").asString()).isEqualTo(code);
        assertThat(error.path("message").asString()).isNotBlank();
    }

    private static void assertPersonal(HttpResponse<String> response) {
        var headerNames = response.headers().map().keySet().stream()
                .map(String::toLowerCase).collect(Collectors.toSet());
        assertThat(headerNames).doesNotContain("set-cookie");
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }
}
