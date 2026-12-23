package kr.co.mycheongyak;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import org.junit.jupiter.api.BeforeEach;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 공고 목록과, 자격 분석이 읽는 공고 데이터의 테스트입니다(담당: 김동윤). 빈 테스트용 PostgreSQL에 표본을 넣고 확인합니다.
 * 근거: docs/TEAM_PREPARATION.md "공고 목록", OpenAPI listAnnouncements.
 * <p>HTTP 호출·표본 넣기는 {@code FirstIntegrationTest}의 request·setupFixture를 참고합니다.
 * 테스트끼리 DB를 함께 쓰므로 시작할 때 announcement를 CASCADE로 비우고 필요한 표본만 넣습니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementListTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired AnnouncementQueryService announcementQueryService;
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

    /** 지역을 고르면 그 지역 공고만 나오고, 취소가 확정된 공고가 목록에 섞이지 않는지 확인합니다. */
    @Test
    void filtersByRegionAndExcludesCanceledNotices() throws Exception {
        // Given: 서울 공고 표본과 원천 누락이 확정되지 않은 경기 공고.
        loadFixtures();
        insertNotice(1028, "GYEONGGI", LocalDate.of(2026, 11, 14), "MISSING_UNCONFIRMED");

        // When: 서울, 경기, 전체 목록을 각각 조회한다.
        var seoul = get("?region=SEOUL");
        var gyeonggi = get("?region=GYEONGGI");
        var all = get("");

        // Then: 취소 확정 공고만 제외하고 지역별 건수를 반환한다.
        assertIds(seoul, "1026", "1024", "1027");
        assertThat(seoul.path("totalElements").asLong()).isEqualTo(3);
        assertIds(gyeonggi, "1028");
        assertThat(gyeonggi.path("totalElements").asLong()).isEqualTo(1);
        assertThat(gyeonggi.at("/items/0/officialUrl").isNull()).isTrue();
        assertIds(all, "1026", "1028", "1024", "1027");
        assertThat(all.path("totalElements").asLong()).isEqualTo(4);
    }

    /** 목록 응답과 잘못된 지역 오류가 API 명세(OpenAPI)의 예시와 같은지 확인합니다. 필드 이름·형식이 명세와 어긋나는 것을 막습니다. */
    @Test
    void matchesOpenApiExamplesForListAndInvalidRegion() throws Exception {
        loadFixtures();
        var page = get("?region=SEOUL&page=1&size=1");
        var invalidRegion = get("?region=INCHEON", 400);

        try (var input = new ClassPathResource("contracts/openapi-first-integration.yaml").getInputStream()) {
            var contract = new YAMLMapper().readTree(input);
            var pageExample = contract.at("/paths/~1announcements/get/responses/200/content/application~1json/example");
            var invalidExample = contract.at("/components/responses/FirstBadRequest/content/application~1json/example");
            assertThat(page).isEqualTo(JSON.readTree(JSON.writeValueAsString(pageExample)));
            assertThat(invalidRegion).isEqualTo(JSON.readTree(JSON.writeValueAsString(invalidExample)));
        }
    }

    /** 최신 공고일이 먼저, 같은 날짜면 ID가 큰 공고가 먼저, 공고일이 없으면 맨 뒤에 나오는지 확인합니다. 페이지를 넘길 때 순서가 뒤섞이는 것을 막습니다. */
    @Test
    void ordersByNoticeDateThenIdWithNullDatesLast() throws Exception {
        // Given: 날짜 순서와 ID 순서가 다른 공고들.
        var latest = LocalDate.of(2026, 11, 15);
        insertNotice(100, "SEOUL", latest, "ACTIVE");
        insertNotice(200, "SEOUL", latest, "ACTIVE");
        insertNotice(300, "SEOUL", latest.minusDays(1), "ACTIVE");
        insertNotice(400, "SEOUL", null, "ACTIVE");

        // When: 정렬된 목록을 두 페이지로 조회한다.
        var first = get("?page=0&size=2");
        var second = get("?page=1&size=2");

        // Then: 최신 날짜, 같은 날짜에서는 큰 ID가 먼저이고 null 날짜가 마지막이다.
        assertIds(first, "200", "100");
        assertIds(second, "300", "400");
        assertThat(second.at("/items/1/noticeDate").isNull()).isTrue();
        assertThat(second.path("page").asInt()).isEqualTo(1);
        assertThat(second.path("totalElements").asLong()).isEqualTo(4);
    }

    /** 마지막 페이지를 넘겨 요청해도 오류 없이 빈 목록을 주고, 전체 건수는 0이 아닌 실제 값인지 확인합니다. */
    @Test
    void returnsEmptyPageWithRealTotalBeyondRange() throws Exception {
        // Given: 공급 7종인 문래와 공급 행이 없는 서울 공고.
        loadFixtures();

        // When / Then: 범위를 넘은 페이지도 요청 정보와 필터 전체 건수를 돌려준다.
        for (int page : new int[]{99, Integer.MAX_VALUE}) {
            var empty = get("?page=" + page + "&size=20");
            assertIds(empty);
            assertThat(empty.path("page").asInt()).isEqualTo(page);
            assertThat(empty.path("size").asInt()).isEqualTo(20);
            assertThat(empty.path("totalElements").asLong()).isEqualTo(3);
        }

        var defaults = get("");
        assertThat(defaults.path("page").asInt()).isZero();
        assertThat(defaults.path("size").asInt()).isEqualTo(20);
        assertThat(defaults.at("/items/0/supplyTypes").isArray()).isTrue();
        assertThat(defaults.at("/items/0/supplyTypes").size()).isZero();
        assertThat(defaults.at("/items/1/supplyTypes").size()).isEqualTo(7);
    }

    /** 취소 확정 공고 ID만 ID 오름차순으로, 커서 다음부터 요청한 개수만큼 주는지 확인합니다(#187 취소 알림). */
    @Test
    void pagesCanceledNoticeIdsInIdOrder() {
        // Given: 상태가 섞인 공고. 취소 확정 303은 정정본 304로 대체됐습니다.
        var date = LocalDate.of(2026, 11, 15);
        insertCanceledNotice(303);
        insertNotice(302, "SEOUL", date, "ACTIVE");
        insertCanceledNotice(301);
        insertNotice(304, "SEOUL", date, "MISSING_UNCONFIRMED");
        insertCanceledNotice(305);
        jdbc.update("UPDATE announcement SET superseded_by_announcement_id = 304 WHERE id = 303");

        // When / Then: 0에서 시작해 마지막 ID를 다음 커서로 쓰면 빠짐없이 한 번씩 읽고 빈 목록으로 끝난다.
        assertThat(announcementQueryService.findCanceledAnnouncementIds(0, 2)).containsExactly(301L, 303L);
        assertThat(announcementQueryService.findCanceledAnnouncementIds(303, 2)).containsExactly(305L);
        assertThat(announcementQueryService.findCanceledAnnouncementIds(305, 2)).isEmpty();
    }

    private void insertCanceledNotice(long id) {
        jdbc.update("""
                INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region,
                    source_status, revision, cancellation_evidence, notice_fingerprint, updated_at, last_seen_at)
                VALUES (?, 'FIXTURE', 'list-test', ?, '취소 검증 공고', 'SEOUL', 'CANCELED_CONFIRMED', 1,
                    jsonb_build_object('key', jsonb_build_object('houseManageNo', 'list-test', 'noticeNo', ?),
                        'officialUrl', 'https://example.org/fixtures/cancellation', 'publishedOn', '2026-11-16',
                        'verifiedAt', '2026-11-16T00:00:00Z', 'entireNotice', true),
                    'fixture:canceled', now(), now())
                """, id, Long.toString(id), Long.toString(id));
    }

    private void loadFixtures() {
        var munrae = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        munrae.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        munrae.execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(dataSource);
    }

    private void insertNotice(long id, String region, LocalDate date, String status) {
        jdbc.update("""
                INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, notice_date,
                    official_url, source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                VALUES (?, 'FIXTURE', 'list-test', ?, '목록 검증 공고', ?, ?, 'javascript:invalid', ?, 1,
                    'fixture:list', now(), now())
                """, id, Long.toString(id), region, date, status);
    }

    private JsonNode get(String pathSuffix) throws Exception {
        return get(pathSuffix, 200);
    }

    private JsonNode get(String pathSuffix, int expectedStatus) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/api/v1/announcements" + pathSuffix)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
            return JSON.readTree(response.body());
        }
    }

    private static void assertIds(JsonNode body, String... ids) {
        var items = body.path("items");
        assertThat(items.isArray()).isTrue();
        assertThat(items).extracting(item -> item.path("id").asString()).containsExactly(ids);
    }

    /** 자격 분석이 읽는 공고·공급·주택형이 상세 화면과 같은 개정(revision)이고, 다른 공급의 접수 일정이 섞이지 않는지 확인합니다. */
    @Test
    void returnsEligibilitySourceFromOneRevision() throws Exception {
        // Given: 문래 표본과 선택 공급의 당첨 일정, 다른 공급의 접수 일정.
        loadFixtures();
        jdbc.update("UPDATE announcement SET revision = 7 WHERE id = 1024");
        jdbc.update("""
                INSERT INTO announcement_schedule
                    (id, announcement_id, event_key, type, supply_id, starts_on)
                VALUES (4201, 1024, 'test-winner', 'WINNER', 2050, DATE '2026-12-02'),
                       (4202, 1024, 'test-other-supply', 'SPECIAL_RECEIPT', 2051, DATE '2026-11-23')
                """);

        // When: 자격 분석용 데이터와 공고 상세를 같은 표본에서 읽는다.
        var source = announcementQueryService.requireEligibilitySource(1024, 2050, 3101L);
        var detail = get("/1024");

        // Then: 같은 개정의 공고·공급·주택형과 해당 공급의 접수 일정만 반환한다.
        assertThat(source.announcementId()).isEqualTo(1024);
        assertThat(source.revision()).isEqualTo(7).isEqualTo(detail.path("announcementRevision").asLong());
        assertThat(source.noticeDate()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(source.officialUrl()).isEqualTo(detail.path("officialUrl").asString());
        assertThat(source.region()).isEqualTo("SEOUL");
        assertThat(source.sourceStatus()).isEqualTo("ACTIVE");
        assertThat(source.housingClassification()).isEqualTo("PRIVATE");
        assertThat(source.noticeFingerprint()).isEqualTo("fixture:2026000560");
        assertThat(source.housingAreaCodes()).isNull();
        assertThat(source.supplyId()).isEqualTo(2050);
        assertThat(source.supplyType()).isEqualTo("GENERAL");
        assertThat(source.model().id()).isEqualTo(3101);
        assertThat(source.model().exclusiveAreaM2()).isEqualByComparingTo("84.9409");
        assertThat(source.model().householdCount()).isEqualTo(51);
        assertThat(source.model().quantityStatus()).isEqualTo("CONFIRMED");
        assertThat(source.schedules()).extracting(EligibilitySource.Schedule::id)
                .containsExactly(4103L, 4104L, 4105L, 4106L);
        assertThat(source.schedules().getFirst()).isEqualTo(new EligibilitySource.Schedule(
                4103, "PRIORITY_1_RECEIPT", LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24), "LOCAL"));

        var withoutModel = announcementQueryService.requireEligibilitySource(1024, 2050, null);
        assertThat(withoutModel.model()).isNull();
        assertThat(withoutModel.revision()).isEqualTo(source.revision());
        assertThat(withoutModel.schedules()).isEqualTo(source.schedules());

        var withoutQuantity = announcementQueryService.requireEligibilitySource(1025, 2059, 3109L);
        assertThat(withoutQuantity.model().householdCount()).isNull();
        assertThat(withoutQuantity.model().quantityStatus()).isEqualTo("SOURCE_EMPTY");
        assertThat(withoutQuantity.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(withoutQuantity.officialUrl()).isNull();
    }

    /** 다른 공고의 공급·주택형을 섞어 요청하면 404인지 확인합니다. 남의 공고 조건으로 자격을 분석하는 것을 막습니다. */
    @Test
    void rejectsSupplyOrModelOfAnotherNotice() {
        // Given: 다른 공고에 속한 공급·주택형과 연결이 없는 문래 주택형.
        loadFixtures();
        jdbc.update("""
                INSERT INTO housing_model (id, announcement_id, model_key, model_no, name, source_supply_counts)
                VALUES (3190, 1024, 'unlinked-test', '90', '연결 검증용', '{}')
                """);

        // When / Then: 공고·공급·주택형이 없거나 연결을 확인할 수 없으면 404를 반환한다.
        assertEligibilityNotFound(9999, 2050, null);
        assertEligibilityNotFound(1024, 2059, null);
        assertEligibilityNotFound(1024, 9999, null);
        assertEligibilityNotFound(1024, 2050, 3109L);
        assertEligibilityNotFound(1024, 2050, 3190L);
        assertEligibilityNotFound(1025, 2060, 3109L);
    }

    private void assertEligibilityNotFound(long announcementId, long supplyId, Long modelId) {
        assertThatThrownBy(() -> announcementQueryService.requireEligibilitySource(announcementId, supplyId, modelId))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(404);
                    assertThat(error.error().code()).isEqualTo("RESOURCE_NOT_FOUND");
                });
    }
}
