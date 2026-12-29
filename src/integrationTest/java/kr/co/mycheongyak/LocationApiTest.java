package kr.co.mycheongyak;

import kr.co.mycheongyak.common.integration.WalkingRouteProvider;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주변 시설 목록과 도보 경로 API를 실제 PostgreSQL로 확인합니다(#190). 카카오 대신 Fake 도보 공급자를 씁니다.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.rate-limit.policies.external.requests=1000",
        "my-cheongyak.rate-limit.policies.compute.requests=1000"})
@ActiveProfiles("test")
@Import(LocationApiTest.FakeRoutes.class)
class LocationApiTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();
    /** 시험용 단지 좌표. 위도 0.001도는 약 111m입니다. */
    private static final double LAT = 37.5;
    private static final double LON = 126.9;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }

    @TestConfiguration
    static class FakeRoutes {
        @Bean
        @Primary
        FakeProvider fakeWalkingRouteProvider() {
            return new FakeProvider();
        }
    }

    static class FakeProvider implements WalkingRouteProvider {
        final List<Point[]> calls = new CopyOnWriteArrayList<>();
        volatile Result next;
        /** 두 요청이 함께 캐시를 놓치게 할 때만 설정합니다. */
        volatile CyclicBarrier together;

        @Override
        public Result findRoute(Point origin, Point destination) {
            calls.add(new Point[]{origin, destination});
            if (together != null) {
                try {
                    together.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
                    throw new IllegalStateException(e);
                }
            }
            return next;
        }
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeProvider routes;

    private long announcement;
    private long complex;

    @BeforeEach
    void seed() {
        jdbc.update("delete from walking_route_cache");
        jdbc.update("delete from facility");
        routes.calls.clear();
        routes.together = null;
        routes.next = new Result.Route(500, 600);
        announcement = announcement();
        complex = complex(announcement, true);
    }

    /** 적재 스크립트로 넣은 문래 표본이 실제 조회까지 이어지는지 확인합니다(#257). 경기 표본은 범위 밖입니다. */
    @Test
    void loadedMunraeSampleIsFoundForEveryCategory() throws Exception {
        POSTGRES.copyFileToContainer(MountableFile.forHostPath("scripts/facility/load.sql"), "/load.sql");
        POSTGRES.copyFileToContainer(MountableFile.forHostPath("fixtures/facilities-munrae.csv"), "/sample.csv");
        var loaded = POSTGRES.execInContainer("sh", "-c", "psql -X -v ON_ERROR_STOP=1 -U " + POSTGRES.getUsername()
                + " -d " + POSTGRES.getDatabaseName() + " -f /load.sql < /sample.csv");
        assertThat(loaded.getExitCode()).as(loaded.getStderr()).isZero();
        jdbc.update("update notice_complex set latitude = 37.5179, longitude = 126.8947 where id = ?", complex);

        for (String category : List.of("SUBWAY", "BUS_STOP", "CONVENIENCE_STORE", "SUPERMARKET", "MEDICAL",
                "ELEMENTARY_SCHOOL", "GYM", "PARK")) {
            assertThat(ids(get(facilitiesPath() + "?category=" + category))).as(category).hasSize(3);
        }
        assertThat(ids(get(facilitiesPath() + "?category=HYPERMARKET"))).isEmpty();
    }

    @Test
    void listsOnlyFacilitiesWithinFifteenHundredMetersNearestFirst() throws Exception {
        long far = facility("PARK", LAT + 0.0117);          // 약 1,301m
        long near = facility("SUBWAY", LAT + 0.001);        // 약 111m
        long edge = facility("PARK", LAT + 0.013489);       // 1,499.9m
        facility("PARK", LAT + 0.013500);                   // 1,501m
        // 사각 범위 안이지만 직선거리는 1,500m를 넘는 모서리입니다.
        facility("PARK", LAT + 0.012, LON + 0.015);

        var list = get(facilitiesPath());

        assertThat(list.path("status").asString()).isEqualTo("AVAILABLE");
        assertThat(ids(list)).containsExactly(near, far, edge);
        var first = list.path("items").get(0);
        assertThat(first.path("category").asString()).isEqualTo("SUBWAY");
        assertThat(first.path("straightMeters").asInt()).isEqualTo(111);
        assertThat(first.path("point").path("latitude").asDouble()).isEqualTo(LAT + 0.001);
        assertThat(ids(get(facilitiesPath() + "?category=PARK"))).containsExactly(far, edge);
        assertThat(routes.calls).isEmpty();
    }

    @Test
    void coordinatesWithoutSourceAndCheckTimeAreNotVerified() throws Exception {
        facility("PARK", LAT + 0.001);
        jdbc.update("update notice_complex set coordinate_source = null, coordinate_verified_at = null where id = ?", complex);

        assertThat(get(facilitiesPath()).path("status").asString()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void addressVerifiedGroupedComplexCanReadFacilities() throws Exception {
        long nearby = facility("PARK", LAT + 0.001);
        jdbc.update("update notice_complex set association_status = 'NOTICE_GROUP', coordinate_source = 'KAKAO_LOCAL' "
                + "where id = ?", complex);

        var list = get(facilitiesPath());

        assertThat(list.path("status").asString()).isEqualTo("AVAILABLE");
        assertThat(ids(list)).containsExactly(nearby);
    }

    @Test
    void unverifiedLocationIsNotEvaluatedAndNeverReachesProvider() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        complex = complex(announcement, false);

        var list = get(facilitiesPath());
        var route = get(routePath(id));

        assertThat(list.path("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(list.path("items").size()).isZero();
        assertThat(route.path("evaluationState").asString()).isEqualTo("LOCATION_UNCONFIRMED");
        assertUnconfirmed(route);
        assertThat(routes.calls).isEmpty();
    }

    @Test
    void confirmedRouteDecidesTenMinuteConditionFromVerifiedCoordinates() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        long over = facility("PARK", LAT + 0.002);

        var met = get(routePath(id));
        routes.next = new Result.Route(500, 601);
        var notMet = get(routePath(over));

        assertThat(met.path("status").asString()).isEqualTo("AVAILABLE");
        assertThat(met.path("evaluationState").asString()).isEqualTo("MET");
        assertThat(met.path("distanceMeters").asInt()).isEqualTo(500);
        assertThat(met.path("durationSeconds").asInt()).isEqualTo(600);
        assertThat(met.path("withinTenMinutes").asBoolean()).isTrue();
        assertThat(notMet.path("evaluationState").asString()).isEqualTo("NOT_MET");
        assertThat(notMet.path("withinTenMinutes").asBoolean()).isFalse();
        var call = routes.calls.getFirst();
        assertThat(call[0].latitude()).isEqualByComparingTo("37.5");
        assertThat(call[0].longitude()).isEqualByComparingTo("126.9");
        assertThat(call[1].latitude()).isEqualByComparingTo("37.501");
    }

    @Test
    void providerFailureAndQuotaAreNotReportedAsNotMetAndAreNotCached() throws Exception {
        long id = facility("PARK", LAT + 0.001);

        routes.next = Result.Unavailable.ROUTE_FAILED;
        var failed = get(routePath(id));
        routes.next = Result.Unavailable.QUOTA_EXCEEDED;
        var quota = get(routePath(id));

        assertThat(failed.path("evaluationState").asString()).isEqualTo("ROUTE_FAILED");
        assertUnconfirmed(failed);
        assertThat(quota.path("evaluationState").asString()).isEqualTo("QUOTA_PARTIAL");
        assertUnconfirmed(quota);
        assertThat(routes.calls).hasSize(2);
        assertThat(cacheRows()).isZero();
    }

    @Test
    void cachedRouteIsReusedForThirtyDaysAndRefreshedAfterExpiry() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        get(routePath(id));
        assertThat(jdbc.queryForObject("""
                select provider = 'KAKAO_WALK' and expires_at = fetched_at + interval '30 days'
                from walking_route_cache""", Boolean.class)).isTrue();

        routes.next = new Result.Route(900, 900);
        assertThat(get(routePath(id)).path("durationSeconds").asInt()).isEqualTo(600);
        assertThat(routes.calls).hasSize(1);

        jdbc.update("update walking_route_cache set expires_at = now() - interval '1 second'");
        assertThat(get(routePath(id)).path("durationSeconds").asInt()).isEqualTo(900);
        assertThat(routes.calls).hasSize(2);
        assertThat(jdbc.queryForObject("""
                select duration_seconds = 900 and expires_at > now() + interval '29 days'
                from walking_route_cache""", Boolean.class)).isTrue();
    }

    @Test
    void ignoresCacheFromAnotherProviderOrFromOtherCoordinates() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        get(routePath(id));

        jdbc.update("update walking_route_cache set provider = 'OTHER'");
        get(routePath(id));
        assertThat(routes.calls).hasSize(2);

        // 확인 시각이 저장 시각보다 이른 좌표를 나중에 적재해도 옛 경로를 쓰지 않습니다.
        jdbc.update("""
                update notice_complex set latitude = latitude + 0.0001,
                    coordinate_verified_at = now() - interval '2 days' where id = ?""", complex);
        get(routePath(id));
        assertThat(routes.calls).hasSize(3);

        jdbc.update("update facility set longitude = longitude + 0.0001 where id = ?", id);
        get(routePath(id));
        get(routePath(id));
        assertThat(routes.calls).hasSize(4);
    }

    @Test
    void cachedRouteOverTenMinutesIsNotMet() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        routes.next = new Result.Route(500, 601);
        get(routePath(id));

        var cached = get(routePath(id));

        assertThat(cached.path("evaluationState").asString()).isEqualTo("NOT_MET");
        assertThat(routes.calls).hasSize(1);
    }

    @Test
    void concurrentMissesBothSucceedAndKeepOneRow() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        routes.together = new CyclicBarrier(2);

        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> get(routePath(id)));
            var second = pool.submit(() -> get(routePath(id)));
            assertThat(first.get(30, TimeUnit.SECONDS).path("evaluationState").asString()).isEqualTo("MET");
            assertThat(second.get(30, TimeUnit.SECONDS).path("evaluationState").asString()).isEqualTo("MET");
        }

        assertThat(routes.calls).hasSize(2);
        assertThat(cacheRows()).isOne();
    }

    @Test
    void cacheWriteFailureStillReturnsTheRoute() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        jdbc.execute("alter table walking_route_cache add constraint reject_all check (false) not valid");
        try {
            assertThat(get(routePath(id)).path("evaluationState").asString()).isEqualTo("MET");
            assertThat(cacheRows()).isZero();
        } finally {
            jdbc.execute("alter table walking_route_cache drop constraint reject_all");
        }
    }

    @Test
    void selectedFacilityBeyondPrefilterDistanceIsStillRouted() throws Exception {
        long id = facility("PARK", LAT + 0.0117);

        assertThat(get(routePath(id)).path("evaluationState").asString()).isEqualTo("MET");
        assertThat(routes.calls).hasSize(1);
    }

    @Test
    void onlyPointsCloserThanFiveMetersSkipProvider() throws Exception {
        long near = facility("PARK", LAT + 0.000044);       // 약 4.9m
        long apart = facility("PARK", LAT + 0.000045);      // 약 5.0m

        var route = get(routePath(near));

        assertThat(route.path("evaluationState").asString()).isEqualTo("MET");
        assertThat(route.path("distanceMeters").asInt()).isZero();
        assertThat(route.path("durationSeconds").asInt()).isZero();
        assertThat(routes.calls).isEmpty();
        get(routePath(apart));
        assertThat(routes.calls).hasSize(1);
    }

    @Test
    void rejectsUnknownForeignAndOutOfRangeTargets() throws Exception {
        long inside = facility("PARK", LAT + 0.001);
        long outside = facility("PARK", LAT + 0.0135);
        long other = announcement();

        assertThat(send(routePath(outside)).statusCode()).isEqualTo(404);
        assertThat(send(routePath(outside + 1_000)).statusCode()).isEqualTo(404);
        assertThat(send(path(other, complex) + "/" + inside + "/walking-route").statusCode()).isEqualTo(404);
        assertThat(send(path(other, complex)).statusCode()).isEqualTo(404);
        assertThat(send(facilitiesPath() + "?category=UNKNOWN").statusCode()).isEqualTo(400);
        assertThat(routes.calls).isEmpty();
    }

    @Nested
    @TestPropertySource(properties = "my-cheongyak.walking.cache-enabled=false")
    class CacheDisabled {
        @Test
        void neitherReadsNorWritesCache() throws Exception {
            long id = facility("PARK", LAT + 0.001);
            jdbc.update("""
                    insert into walking_route_cache (complex_id, facility_id, distance_meters, duration_seconds,
                        provider, fetched_at, expires_at)
                    values (?, ?, 1, 1, 'KAKAO_WALK', now(), now() + interval '1 day')""", complex, id);
            routes.next = new Result.Route(700, 700);

            assertThat(get(routePath(id)).path("durationSeconds").asInt()).isEqualTo(700);
            assertThat(get(routePath(id)).path("durationSeconds").asInt()).isEqualTo(700);

            assertThat(routes.calls).hasSize(2);
            assertThat(jdbc.queryForObject("select duration_seconds from walking_route_cache", Integer.class))
                    .isEqualTo(1);
        }
    }

    @Nested
    @TestPropertySource(properties = "my-cheongyak.rate-limit.policies.walking-service.requests=1")
    class DailyProviderQuota {
        @Test
        void onlyProviderCallsUseTheDailyQuota() throws Exception {
            long first = facility("PARK", LAT + 0.001);
            long second = facility("PARK", LAT + 0.002);
            long verified = complex;

            // 없는 시설, 좌표 미확인 단지, 캐시 적중은 카카오를 부르지 않으므로 한도를 쓰지 않습니다.
            assertThat(send(routePath(second + 1_000)).statusCode()).isEqualTo(404);
            complex = complex(announcement, false);
            get(routePath(first));
            complex = verified;
            assertThat(get(routePath(first)).path("evaluationState").asString()).isEqualTo("MET");
            assertThat(get(routePath(first)).path("evaluationState").asString()).isEqualTo("MET");

            var exhausted = get(routePath(second));

            assertThat(exhausted.path("evaluationState").asString()).isEqualTo("QUOTA_PARTIAL");
            assertUnconfirmed(exhausted);
            assertThat(routes.calls).hasSize(1);
        }
    }

    /** 공개 배포는 약관 때문에 캐시를 끕니다. 같은 시설을 다시 물어도 매번 하루 상한을 써야 합니다(#378). */
    @Nested
    @TestPropertySource(properties = {"my-cheongyak.walking.cache-enabled=false",
            "my-cheongyak.rate-limit.policies.walking-service.requests=2"})
    class DailyProviderQuotaWithoutCache {
        @Test
        void repeatedRequestsStopAtTheDailyQuota() throws Exception {
            long id = facility("PARK", LAT + 0.001);

            assertThat(get(routePath(id)).path("evaluationState").asString()).isEqualTo("MET");
            assertThat(get(routePath(id)).path("evaluationState").asString()).isEqualTo("MET");
            var exhausted = get(routePath(id));

            assertThat(exhausted.path("evaluationState").asString()).isEqualTo("QUOTA_PARTIAL");
            assertUnconfirmed(exhausted);
            assertThat(routes.calls).hasSize(2);
            assertThat(cacheRows()).isZero();
        }
    }

    private static void assertUnconfirmed(JsonNode route) {
        assertThat(route.path("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(route.path("distanceMeters").isNull()).isTrue();
        assertThat(route.path("durationSeconds").isNull()).isTrue();
        assertThat(route.path("withinTenMinutes").isNull()).isTrue();
    }

    private long announcement() {
        String key = UUID.randomUUID().toString();
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', 'SEOUL', date '2026-12-10', 'ACTIVE', 1, ?, now(), now())
                returning id""", Long.class, key, key, key);
    }

    /** 수동 확인한 단지에서 좌표 유무에 따른 시설·도보 API 동작을 시험합니다. */
    private long complex(long announcementId, boolean located) {
        return jdbc.queryForObject("""
                insert into notice_complex (announcement_id, complex_key, association_status, name, address,
                    latitude, longitude, coordinate_source, coordinate_verified_at)
                values (?, ?, 'VERIFIED', '단지', '주소', ?, ?, 'TEST', now() - interval '1 day')
                returning id""", Long.class, announcementId, UUID.randomUUID().toString(),
                located ? LAT : null, located ? LON : null);
    }

    private long facility(String category, double latitude) {
        return facility(category, latitude, LON);
    }

    private long facility(String category, double latitude, double longitude) {
        return jdbc.queryForObject("""
                insert into facility (source, source_key, category, name, latitude, longitude, fetched_at)
                values ('TEST', ?, ?, '시설', ?, ?, now()) returning id""",
                Long.class, UUID.randomUUID().toString(), category, latitude, longitude);
    }

    private long cacheRows() {
        return jdbc.queryForObject("select count(*) from walking_route_cache", Long.class);
    }

    private String path(long announcementId, long complexId) {
        return "/api/v1/announcements/" + announcementId + "/complexes/" + complexId + "/facilities";
    }

    private String facilitiesPath() {
        return path(announcement, complex);
    }

    private String routePath(long facilityId) {
        return facilitiesPath() + "/" + facilityId + "/walking-route";
    }

    private static List<Long> ids(JsonNode list) {
        return list.path("items").values().stream().map(item -> Long.parseLong(item.path("id").asString())).toList();
    }

    private JsonNode get(String path) throws IOException, InterruptedException {
        var response = send(path);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> send(String path) throws IOException, InterruptedException {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
