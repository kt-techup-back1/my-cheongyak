package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** 지도 핀 조회의 공개 조건·경계·상한을 PostgreSQL로 확인합니다(#193). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementMapPinsTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String SEOUL_BOUNDS = "?bbox=126.9&bbox=37.4&bbox=127.1&bbox=37.6";

    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> "http://localhost:8080");
    }

    @BeforeEach
    void clearAnnouncements() {
        jdbc.execute("TRUNCATE announcement CASCADE");
    }

    @Test
    void includesCoordinatesOnEveryBoundaryAndExcludesJustOutside() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        complex(11, 1, "37.400000", "126.900000");
        complex(12, 1, "37.600000", "127.100000");
        complex(13, 1, "37.399999", "127.000000");
        complex(14, 1, "37.600001", "127.000000");
        complex(15, 1, "37.500000", "126.899999");
        complex(16, 1, "37.500000", "127.100001");

        assertThat(complexIds(pins(SEOUL_BOUNDS))).containsExactly("11", "12");
    }

    @Test
    void returnsOnePinPerComplexWithItsAnnouncementAndPoint() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        complex(11, 1, "37.450000", "127.000000");
        complex(12, 1, "37.550000", "127.050000");

        var body = pins(SEOUL_BOUNDS);

        assertThat(body.path("truncated").asBoolean()).isFalse();
        assertThat(body.path("items")).extracting(item -> item.path("announcementId").asString()
                        + ":" + item.path("complexId").asString()
                        + ":" + item.path("point").path("longitude").asDouble()
                        + ":" + item.path("point").path("latitude").asDouble())
                .containsExactly("1:11:127.0:37.45", "1:12:127.05:37.55");
    }

    @Test
    void excludesMissingUnverifiedSupersededAndUnconfirmedNoticesButKeepsThemListed() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        complex(11, 1, "37.500000", "127.000000");
        // 좌표 없음
        notice(2, "SEOUL", "ACTIVE");
        complex(21, 2, null, null);
        // 좌표는 있지만 검증 시각이 없음
        notice(3, "SEOUL", "ACTIVE");
        complex(31, 3, "37.500000", "127.000000");
        jdbc.update("UPDATE notice_complex SET coordinate_verified_at = NULL WHERE id = 31");
        // 좌표는 있지만 출처가 없음
        notice(4, "SEOUL", "ACTIVE");
        complex(41, 4, "37.500000", "127.000000");
        jdbc.update("UPDATE notice_complex SET coordinate_source = NULL WHERE id = 41");
        // 공고와 단지의 연결이 확인되지 않음
        notice(5, "SEOUL", "ACTIVE");
        complex(51, 5, "37.500000", "127.000000");
        jdbc.update("UPDATE notice_complex SET association_status = 'NOTICE_GROUP' WHERE id = 51");
        // 정정으로 대체됨(대체한 공고 1은 지도에 남음)
        notice(6, "SEOUL", "ACTIVE");
        complex(61, 6, "37.500000", "127.000000");
        jdbc.update("UPDATE announcement SET superseded_by_announcement_id = 1 WHERE id = 6");
        notice(7, "SEOUL", "MISSING_UNCONFIRMED");
        complex(71, 7, "37.500000", "127.000000");
        notice(8, "SEOUL", "CANCELED_CONFIRMED");
        complex(81, 8, "37.500000", "127.000000");

        assertThat(complexIds(pins(SEOUL_BOUNDS))).containsExactly("11");
        var list = send("/api/v1/announcements?size=50");
        assertThat(list.statusCode()).isEqualTo(200);
        // 목록은 기존 정책대로 취소 확정과 대체된 공고만 뺍니다.
        assertThat(JSON.readTree(list.body()).path("items")).extracting(item -> item.path("id").asString())
                .containsExactlyInAnyOrder("1", "2", "3", "4", "5", "7");
    }

    @Test
    void filtersByRegion() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        complex(11, 1, "37.500000", "127.000000");
        notice(2, "GYEONGGI", "ACTIVE");
        complex(21, 2, "37.500000", "127.000000");

        assertThat(complexIds(pins(SEOUL_BOUNDS))).containsExactly("11", "21");
        assertThat(complexIds(pins(SEOUL_BOUNDS + "&region=SEOUL"))).containsExactly("11");
        assertThat(complexIds(pins(SEOUL_BOUNDS + "&region=GYEONGGI"))).containsExactly("21");
    }

    @Test
    void returnsAllTwoHundredPinsWithoutTruncation() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        complexes(1, 200);

        var body = pins(SEOUL_BOUNDS);

        assertThat(body.path("items")).hasSize(200);
        assertThat(body.path("truncated").asBoolean()).isFalse();
    }

    @Test
    void cutsTwoHundredFirstPinAndReportsTruncation() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        complexes(1, 201);

        var body = pins(SEOUL_BOUNDS);

        assertThat(body.path("items")).hasSize(200);
        assertThat(body.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void returnsEmptyPinsWhenNothingIsInBounds() throws Exception {
        var body = pins(SEOUL_BOUNDS + "&region=SEOUL");

        assertThat(body.path("items")).isEmpty();
        assertThat(body.path("truncated").asBoolean()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "?bbox=127.1&bbox=37.4&bbox=126.9&bbox=37.6",
            "?bbox=126.9&bbox=37.6&bbox=127.1&bbox=37.4",
            "?bbox=127&bbox=37.4&bbox=127&bbox=37.6",
            "?bbox=-180.000001&bbox=37.4&bbox=127.1&bbox=37.6",
            "?bbox=126.9&bbox=-90.000001&bbox=127.1&bbox=37.6",
            "?bbox=126.9&bbox=37.4&bbox=180.000001&bbox=37.6",
            "?bbox=126.9&bbox=37.4&bbox=127.1&bbox=90.000001",
            "?bbox=NaN&bbox=37.4&bbox=127.1&bbox=37.6",
            "?bbox=126.9&bbox=37.4&bbox=Infinity&bbox=37.6",
            "?bbox=126.9&bbox=-Infinity&bbox=127.1&bbox=37.6",
            "?bbox=126.9&bbox=37.4&bbox=127.1&bbox="
    })
    void rejectsReversedOutOfRangeAndNonNumericBounds(String query) throws Exception {
        var response = send("/api/v1/announcements/map" + query);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_REQUEST");
    }

    /** 목록·지역별 건수에 없는 지도 전용 필터는 빈 결과로 오해하지 않게 501로 남깁니다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "keyword=a", "districtCode=11110", "housingType=PUBLIC_SALE", "recruitmentType=MAIN",
            "supplyType=GENERAL", "minExclusiveAreaM2=40", "maxExclusiveAreaM2=80", "receiptStatus=OPEN"
    })
    void keepsUnsupportedFiltersNotImplemented(String filter) throws Exception {
        var response = send("/api/v1/announcements/map" + SEOUL_BOUNDS + "&" + filter);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(501);
    }

    private void notice(long id, String region, String status) {
        jdbc.update("""
                INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, source_status,
                    revision, cancellation_evidence, notice_fingerprint, updated_at, last_seen_at)
                VALUES (?, 'FIXTURE', 'map-test', ?, '지도 검증 공고', ?, ?, 1,
                    CASE WHEN ? = 'CANCELED_CONFIRMED' THEN jsonb_build_object(
                        'key', jsonb_build_object('houseManageNo', 'map-test', 'noticeNo', ?),
                        'officialUrl', 'https://example.org/fixtures/cancellation', 'publishedOn', '2026-12-01',
                        'verifiedAt', '2026-12-01T00:00:00Z', 'entireNotice', true) END,
                    'fixture:map', now(), now())
                """, id, Long.toString(id), region, status, status, Long.toString(id));
    }

    private void complex(long id, long noticeId, String latitude, String longitude) {
        jdbc.update("""
                INSERT INTO notice_complex (id, announcement_id, complex_key, association_status,
                    latitude, longitude, coordinate_source, coordinate_verified_at)
                VALUES (?, ?, ?, 'VERIFIED', CAST(? AS numeric), CAST(? AS numeric), 'FIXTURE', now())
                """, id, noticeId, "complex-" + id, latitude, longitude);
    }

    private void complexes(long noticeId, int count) {
        for (int id = 1; id <= count; id++) {
            complex(id, noticeId, "37.500000", "127.000000");
        }
    }

    private static java.util.List<String> complexIds(JsonNode body) {
        return body.path("items").valueStream().map(item -> item.path("complexId").asString()).toList();
    }

    private JsonNode pins(String query) throws Exception {
        var response = send("/api/v1/announcements/map" + query);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> send(String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
