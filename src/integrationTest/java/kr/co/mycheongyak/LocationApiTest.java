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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주변 시설 목록과 도보 경로 API를 실제 PostgreSQL로 확인합니다(#190). 카카오 대신 Fake 도보 공급자를 씁니다.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "mycheongyak.rate-limit.policies.external.requests=1000",
        "mycheongyak.rate-limit.policies.compute.requests=1000"})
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
        final List<Point[]> calls = new ArrayList<>();
        volatile Result next;

        @Override
        public synchronized Result findRoute(Point origin, Point destination) {
            calls.add(new Point[]{origin, destination});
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
        routes.next = new Result.Route(500, 600);
        announcement = announcement();
        complex = complex(announcement, true);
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
    void ignoresCacheFromAnotherProviderOrFromBeforeCoordinatesWereVerified() throws Exception {
        long id = facility("PARK", LAT + 0.001);
        get(routePath(id));

        jdbc.update("update walking_route_cache set provider = 'OTHER'");
        get(routePath(id));
        assertThat(routes.calls).hasSize(2);

        jdbc.update("update notice_complex set coordinate_verified_at = now() + interval '1 second' where id = ?",
                complex);
        get(routePath(id));
        assertThat(routes.calls).hasSize(3);
    }

    @Test
    void selectedFacilityBeyondPrefilterDistanceIsStillRouted() throws Exception {
        long id = facility("PARK", LAT + 0.0117);

        assertThat(get(routePath(id)).path("evaluationState").asString()).isEqualTo("MET");
        assertThat(routes.calls).hasSize(1);
    }

    @Test
    void samePointSkipsProvider() throws Exception {
        long id = facility("PARK", LAT + 0.00004);          // 약 4m

        var route = get(routePath(id));

        assertThat(route.path("evaluationState").asString()).isEqualTo("MET");
        assertThat(route.path("distanceMeters").asInt()).isZero();
        assertThat(route.path("durationSeconds").asInt()).isZero();
        assertThat(routes.calls).isEmpty();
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

    private long complex(long announcementId, boolean verified) {
        return jdbc.queryForObject("""
                insert into notice_complex (announcement_id, complex_key, association_status, name, address,
                    latitude, longitude, coordinate_source, coordinate_verified_at)
                values (?, ?, 'VERIFIED', '단지', '주소', ?, ?, ?, case when ? then now() - interval '1 day' end)
                returning id""", Long.class, announcementId, UUID.randomUUID().toString(),
                verified ? LAT : null, verified ? LON : null, verified ? "TEST" : null, verified);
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
