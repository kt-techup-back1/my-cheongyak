package kr.co.mycheongyak;

import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.doReturn;

/** 실제 HTTP 인증과 PostgreSQL의 일정 겹침 조회를 함께 확인합니다(#186). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class CalendarApiTest {
    private static final String BASE = "/announcements/calendar";
    private static final String WINNER = "/2026-12-02?scope=CANDIDATE";
    private static final String ORIGIN = "http://localhost:8080";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        FirstIntegrationTest.configure(registry, POSTGRES, true);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired RequestRateLimiter limiter;
    @MockitoSpyBean Clock clock;
    @LocalServerPort int port;

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        new JdbcTemplate(dataSource).execute("create table quantity_backup as select * from housing_model_supply");
        var db = new JdbcTemplate(dataSource);
        long seoul = notice(db, "SEOUL", "ACTIVE");
        long old = notice(db, "SEOUL", "ACTIVE");
        db.update("update announcement set superseded_by_announcement_id = ? where id = ?", seoul, old);
        event(db, old, "WINNER", "2028-02-28", null);
        event(db, notice(db, "SEOUL", "MISSING_UNCONFIRMED"), "WINNER", "2028-02-29", null);
        event(db, seoul, "RECEIPT", "2028-02-28", "2028-03-01");
        event(db, seoul, "WINNER", "2028-02-29", null);
        event(db, seoul, "CONTRACT", "2028-03-03", null);
        event(db, seoul, "SPECIAL_RECEIPT", "2027-12-31", "2028-01-01");
        event(db, notice(db, "GYEONGGI", "ACTIVE"), "WINNER", "2028-02-29", null);
    }

    private static long notice(JdbcTemplate db, String region, String status) {
        String key = UUID.randomUUID().toString();
        return db.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', ?, date '2027-12-10', ?, 1, ?, now(), now())
                returning id""", Long.class, key, key, region, status, key);
    }

    private static void event(JdbcTemplate db, long id, String type, String start, String end) {
        db.update("""
                insert into announcement_schedule (announcement_id, event_key, type, starts_on, ends_on)
                values (?, ?, ?, ?::date, ?::date)""", id, type, type, start, end);
    }

    @Test
    void calendarMonthAndDayUseSameOfficialEvents() throws Exception {
        checkDays(null, "", "2028-02-27", 0, 1, 3, 1, 0);
        checkDays(null, "&region=SEOUL&region=GYEONGGI", "2028-02-29", 3);
        checkDays(null, "&scope=ALL&region=SEOUL&eventType=WINNER", "2028-02-29", 1, 0);
        checkDays(null, "&eventType=SPECIAL_RECEIPT", "2027-12-30", 0, 1, 1, 0);
        checkDays(null, "&eventType=CONTRACT", "2026-12-14", 1, 1, 1);
    }

    @Test
    void prioritySchedulesKeepSupplyAndArea() throws Exception {
        checkDays(null, "&eventType=PRIORITY_2_RECEIPT", "2026-11-26", 2);
        checkDays(null, "&eventType=RECEIPT", "2026-11-26", 1);
        var detail = read("/2026-11-24?eventType=PRIORITY_1_RECEIPT", null, null);
        assertThat(detail).isEqualTo(JSON.readTree("""
                {"items":[{"announcementId":"1024","title":"해링턴 플레이스 문래",
                "schedule":{"id":"4103","supplyId":"2050","type":"PRIORITY_1_RECEIPT",
                "startsOn":"2026-11-24","endsOn":"2026-11-24","area":"LOCAL"}}]}
                """));
    }

    @Test
    void preferenceCanBeOverriddenWithoutSaving() throws Exception {
        var token = token();
        checkDays(token, "", "2028-02-29", 3);
        var path = "/members/me/preferences";
        var saved = send(path, token, null, """
                {"preferredRegions":["SEOUL"],"facilityCategories":[],"preferredHousingTypes":[]}
                """);
        assertThat(saved.statusCode()).isEqualTo(200);
        checkDays(token, "", "2028-02-29", 2);
        checkDays(token, "&region=GYEONGGI", "2028-02-29", 1);
        assertThat(JSON.readTree(send(path, token, null, null).body())).isEqualTo(JSON.readTree(saved.body()));
    }

    @Test
    void onlyOwnerSeesBookmark() throws Exception {
        var owner = token();
        assertThat(send("/interests/1024", owner, null, """
                {"status":"APPLIED","bookmarked":true}
                """).statusCode()).isEqualTo(200);
        var filter = "&scope=FAVORITES&region=SEOUL&eventType=CONTRACT";
        checkDays(owner, filter, "2026-12-14", 1, 1);
        checkDays(token(), filter, "2026-12-14", 0);
        checkDays(owner, filter.replace("SEOUL", "GYEONGGI"), "2026-12-14", 0);
    }

    @Test
    void dashboardKeepsTheCalendarContractOnceEvenWhenNotificationsFail() throws Exception {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse("2026-12-14T03:00:00Z"), seoul)).when(clock).withZone(seoul);
        var owner = token();
        assertThat(send("/interests/1024", owner, null, """
                {"status":"APPLIED","bookmarked":true}
                """).statusCode()).isEqualTo(200);
        checkDays(owner, "&scope=FAVORITES", "2026-12-14", 1, 1, 1);
        var contract = read("/2026-12-14?scope=FAVORITES", owner, null).required("items");
        assertThat(contract.get(0).required("schedule").required("id").asString()).isEqualTo("4108");
        var normal = dashboard(owner);
        assertThat(normal.required("unavailableSections").isEmpty()).isTrue();
        assertThat(normal.required("upcomingEvents")).isEqualTo(contract);
        assertThat(dashboard(token()).required("upcomingEvents")).isEqualTo(JSON.createArrayNode());

        // 알림 조회만 실제로 차단해도 사흘짜리 계약 일정은 대시보드에 한 번 남습니다.
        try (var blocker = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); var statement = blocker.createStatement()) {
            blocker.setAutoCommit(false);
            try {
                statement.execute("lock table notification in access exclusive mode");
                var partial = dashboard(owner);
                assertThat(partial.required("unavailableSections"))
                        .isEqualTo(JSON.createArrayNode().add("newMatchCount"));
                assertThat(partial.required("upcomingEvents")).isEqualTo(contract);
            } finally {
                blocker.rollback();
            }
        }
    }

    private JsonNode dashboard(String token) throws Exception {
        var response = send("/dashboard", token, null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    @Test
    void candidateIncludesClosedAndDeferredForMemberAndGuest() throws Exception {
        var token = token();
        checkDays(token, "&scope=CANDIDATE&region=SEOUL&eventType=WINNER", "2026-12-02", 1);
        checkDays(token, "&scope=CANDIDATE", "2026-12-14", 1, 1, 1);
        var draft = send("/guest/draft", null, null, "{}");
        assertThat(draft.statusCode()).isEqualTo(201);
        var cookie = draft.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        assertThat(read(WINNER, null, cookie).path("items").size()).isOne();
        assertThat(read(WINNER, token, "mycheongyak_draft=invalid").path("items").size()).isOne();
        assertThat(jdbc.update("""
                update guest_draft set created_at = now() - interval '169 hours',
                    expires_at = now() - interval '1 hour'
                """)).isOne();
        error(WINNER, null, cookie, 404, "GUEST_DRAFT_NOT_FOUND");
    }

    @Test
    void onlyConfirmedIneligibleNoticeIsExcluded() throws Exception {
        long id = memberWithProfile();
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        checkDays(token, "&scope=CANDIDATE", "2026-12-02", 1);
        try {
            jdbc.update("update member_profile set account_has_account = false, account_type = 'NONE', "
                        + "account_qualifying_joined_on = null, account_opened_on = null, account_deposit_won = null, "
                        + "account_was_used_for_winning = null where member_id = ?", id);
            jdbc.update("update housing_model_supply set household_count = 0, status = 'CONFIRMED' where supply_id <> 2050");
            checkDays(token, "&scope=CANDIDATE", "2026-12-02", 0);
        } finally {
            jdbc.update("""
                    update housing_model_supply s set household_count = b.household_count, status = b.status
                    from quantity_backup b where b.housing_model_id = s.housing_model_id and b.supply_id = s.supply_id""");
        }
    }

    @Test
    void invalidFiltersAndPeriodsReturnBadRequest() throws Exception {
        assertThat(read("?from=2028-01-01&to=2028-12-31", null, null).path("days").size()).isEqualTo(366);
        for (String suffix : List.of("?from=2028-01-01&to=2029-01-01", "?from=2028-01-02&to=2028-01-01",
                "/bad-date", "/2028-02-29?scope=BAD", "/2028-02-29?eventType=BAD", "/2028-02-29?region=BAD",
                "/2028-02-29?region=", "/2028-02-29?region=SEOUL&region=SEOUL")) {
            error(suffix, null, null, 400, "INVALID_REQUEST");
        }
    }

    @Test
    void invalidCredentialsNeverBecomeAnonymous() throws Exception {
        error("/2026-12-02?scope=FAVORITES", null, null, 401, "AUTHENTICATION_REQUIRED");
        error(WINNER, null, null, 401, "AUTHENTICATION_REQUIRED");
        error("/2026-12-02", "invalid", null, 401, "AUTHENTICATION_REQUIRED");
        error(WINNER, null, "mycheongyak_draft=invalid", 404, "GUEST_DRAFT_NOT_FOUND");
    }

    @Test
    void onlyCandidateSharesTheThreeAnalysisSlots() throws Exception {
        var token = token();
        var summary = "?from=2026-12-02&to=2026-12-02&scope=CANDIDATE";
        var occupied = new CountDownLatch(3);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var holders = new ArrayList<Future<Boolean>>();
            try {
                for (int i = 0; i < 3; i++) {
                    holders.add(pool.submit(() -> limiter.runAnalysis(() -> {
                        occupied.countDown();
                        try {
                            return release.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(ex);
                        }
                    })));
                }
                assertThat(occupied.await(10, TimeUnit.SECONDS)).isTrue();
                var recommendation = send("/recommendations", token, null, """
                        {"scope":"ALL"}
                        """);
                assertThat(recommendation.statusCode()).isEqualTo(429);
                assertThat(recommendation.headers().firstValue("Retry-After")).hasValue("1");
                assertAll(
                        () -> error(summary, token, null, 429, "RATE_LIMITED"),
                        () -> error(WINNER, token, null, 429, "RATE_LIMITED"),
                        () -> error(WINNER, null, null, 401, "AUTHENTICATION_REQUIRED"),
                        () -> error("/0000-01-01?scope=CANDIDATE", token, null, 400, "INVALID_REQUEST"),
                        () -> checkDays(token, "&scope=ALL", "2026-12-02", 1),
                        () -> checkDays(token, "&scope=FAVORITES", "2026-12-02", 0));
            } finally {
                release.countDown();
            }
            for (var holder : holders) {
                assertThat(holder.get(10, TimeUnit.SECONDS)).isTrue();
            }
        }
        checkDays(token, "&scope=CANDIDATE", "2026-12-02", 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0000-01-01", "-9999-01-01", "%2B10000-01-01", "%2B9999999-01-01",
            "%2B999999999-12-31"})
    void rejectsYearsOutsideTheCalendarRange(String date) {
        assertAll(
                () -> error("/" + date, null, null, 400, "INVALID_REQUEST"),
                () -> error("?from=" + date + "&to=" + date, null, null, 400, "INVALID_REQUEST"));
    }

    @Test
    void rejectsSingleOutOfRangeEndpointEvenForTwoDays() throws Exception {
        error("?from=0000-12-31&to=0001-01-01", null, null, 400, "INVALID_REQUEST");
        error("?from=9999-12-31&to=%2B10000-01-01", null, null, 400, "INVALID_REQUEST");
    }

    @Test
    void acceptsFirstAndLastCalendarDates() throws Exception {
        checkDays(null, "", "0001-01-01", 0);
        checkDays(null, "", "9999-12-31", 0);
    }

    @Test
    void emptyCalendarStillRequiresCandidateIdentity() throws Exception {
        checkDays(null, "&scope=ALL", "2030-01-01", 0);
        error("/2030-01-01?scope=CANDIDATE", null, null, 401, "AUTHENTICATION_REQUIRED");
        error("?from=2030-01-01&to=2030-01-01&scope=CANDIDATE", null, null, 401, "AUTHENTICATION_REQUIRED");
        checkDays(token(), "&scope=CANDIDATE", "2030-01-01", 0);
    }

    @Test
    void summaryAndDayRejectTheSameInvalidRegions() throws Exception {
        for (String region : List.of("BAD", "", "SEOUL&region=SEOUL", "SEOUL&region=", "SEOUL,GYEONGGI")) {
            error("/2028-02-29?region=" + region, null, null, 400, "INVALID_REQUEST");
            error("?from=2028-02-29&to=2028-02-29&region=" + region, null, null, 400, "INVALID_REQUEST");
        }
    }

    private void checkDays(String token, String filter, String first, int... counts) throws Exception {
        var from = LocalDate.parse(first);
        var summary = read("?from=" + from + "&to=" + from.plusDays(counts.length - 1) + filter, token, null);
        var days = JSON.createArrayNode();
        for (int index = 0; index < counts.length; index++) {
            var date = from.plusDays(index);
            days.addObject().put("date", date.toString()).put("count", counts[index]);
            var detail = read("/" + date + (filter.isEmpty() ? "" : "?" + filter.substring(1)), token, null);
            var items = detail.required("items");
            assertThat(items.size()).as("%s %s", date, filter).isEqualTo(counts[index]);
            assertThat(items.valueStream().map(item -> item.required("schedule").required("id").asString()))
                    .doesNotHaveDuplicates();
        }
        assertThat(summary).isEqualTo(JSON.createObjectNode().set("days", days));
    }

    private void error(String suffix, String token, String cookie, int status, String code) throws Exception {
        var response = send(BASE + suffix, token, cookie, null);
        assertThat(response.statusCode()).as(suffix).isEqualTo(status);
        var body = JSON.readTree(response.body());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message");
        assertThat(body.path("code").asString()).isEqualTo(code);
        assertThat(body.path("message").asString()).isNotBlank();
        if (status == 429) {
            assertThat(response.headers().firstValue("Retry-After")).hasValue("1");
        }
    }

    private JsonNode read(String suffix, String token, String cookie) throws Exception {
        var response = send(BASE + suffix, token, cookie, null);
        assertThat(response.statusCode()).as(suffix).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        return JSON.readTree(response.body());
    }

    private String token() throws Exception {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        return FirstIntegrationTest.sessionToken(jdbc, id, "USER");
    }

    private HttpResponse<String> send(String path, String token, String cookie, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", ORIGIN).header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (body != null) {
            boolean post = path.equals("/guest/draft") || path.equals("/recommendations");
            request.method(post ? "POST" : "PUT", HttpRequest.BodyPublishers.ofString(body));
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private long memberWithProfile() {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, current_sido_code, continuous_sido_code, continuous_sido_since,
                    overseas_stay_exceeded, account_has_account, account_type, account_qualifying_joined_on,
                    account_opened_on, account_deposit_won, account_was_used_for_winning, has_winning_history,
                    has_disqualified_win_cancellation, household_size, child_count, unborn_child_count)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        ?::date, ?::date, ?::date, '11', '11', '2020-01-01', 'NO', true,
                        'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000, false, false, false, 1, 0, 0)
                """, id, "2026-11-13", "2026-11-13", "2026-11-13");
        return id;
    }
}
