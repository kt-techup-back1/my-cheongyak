package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 문래 외 실제 공고 fixture(국민주택·임의공급·무순위·경기 민영)를 수집·저장한 뒤
 * 유형·분류·규제지역 저장, 목록·상세 API 조회, 가상 정정·취소 반영,
 * 규칙 세트({@code RuleSetCatalog})가 없는 국민주택·잔여세대 공고의 자격 판정 보류를
 * 실제 PostgreSQL(Testcontainers)에서 종단 검증합니다(#239).
 *
 * <p>민영 일반공급(2026000610)의 보류 동작은 PR #409에서 바뀔 수 있어 영구 정답으로 고정하지 않고,
 * 보류 검증은 국민주택과 잔여세대 공고로 수행합니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class RealNoticeFixtureIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
    }

    @Autowired
    AnnouncementImportService importService;

    @Autowired
    CheongyakHomeMapper mapper;

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    @BeforeEach
    void clearTables() {
        jdbc.update("delete from guest_draft");
        jdbc.update("delete from housing_model_supply");
        jdbc.update("delete from announcement_schedule");
        jdbc.update("delete from housing_model");
        jdbc.update("delete from announcement_supply");
        jdbc.update("delete from notice_complex");
        jdbc.update("delete from announcement");
        jdbc.update("delete from announcement_import_batch");
    }

    /**
     * 수원당수(국민·경기·PROVINCE), 남한산성입구역(경기 민영), 고촌(임의공급·경기), 천왕역(무순위·서울)을 수집한 뒤
     * 유형·분류·규제지역 저장과 지역별 목록·상세 조회 응답이 실제 원문 구조와 일치하는지 확인합니다.
     */
    @Test
    void storesTypesAndShowsListAndDetailsForNonMunraeRealNoticeFixtures() throws Exception {
        importAllRealFixtures();

        long suwonId = findAnnouncementId("CHEONGYAKHOME", "2026000648");
        assertThat(jdbc.queryForMap(
                "select housing_classification, housing_type, speculative_overheated, adjustment_area"
                        + " from announcement where id = ?", suwonId))
                .containsEntry("housing_classification", "NATIONAL")
                .containsEntry("housing_type", "UNKNOWN")
                .containsEntry("speculative_overheated", "N")
                .containsEntry("adjustment_area", "N");

        long seongnamId = findAnnouncementId("CHEONGYAKHOME", "2026000610");
        assertThat(jdbc.queryForMap(
                "select housing_classification, housing_type, speculative_overheated, adjustment_area"
                        + " from announcement where id = ?", seongnamId))
                .containsEntry("housing_classification", "PRIVATE")
                .containsEntry("housing_type", "PRIVATE_APT")
                .containsEntry("speculative_overheated", "Y")
                .containsEntry("adjustment_area", "Y");

        JsonNode gyeonggiList = getJson("/api/v1/announcements?region=GYEONGGI");
        assertThat(gyeonggiList.required("totalElements").asLong()).isEqualTo(3);
        List<String> gyeonggiTitles = new ArrayList<>();
        gyeonggiList.required("items").forEach(item -> gyeonggiTitles.add(item.required("title").asString()));
        assertThat(gyeonggiTitles).containsExactlyInAnyOrder(
                "수원당수지구 B-3블록 공공분양주택",
                "남한산성입구역 한신더휴 아르크엘",
                "고촌센트럴자이(15차)");

        JsonNode seoulList = getJson("/api/v1/announcements?region=SEOUL");
        assertThat(seoulList.required("totalElements").asLong()).isEqualTo(1);
        assertThat(seoulList.at("/items/0/title").asString()).isEqualTo("천왕역 모아엘가 트레뷰(12차)");

        // 국민주택(수원당수) 상세: 3개 주택형, PROVINCE 일정 포함, SPECIAL_RECEIPT 없음
        JsonNode suwonDetail = getJson("/api/v1/announcements/" + suwonId);
        assertThat(suwonDetail.required("region").asString()).isEqualTo("GYEONGGI");
        assertThat(countDetailModels(suwonDetail)).isEqualTo(3);
        List<String> suwonAreas = new ArrayList<>();
        suwonDetail.required("schedules").forEach(s -> suwonAreas.add(s.path("area").asString("")));
        assertThat(suwonAreas).contains("PROVINCE");
        List<String> suwonScheduleTypes = new ArrayList<>();
        suwonDetail.required("schedules").forEach(s -> suwonScheduleTypes.add(s.required("type").asString()));
        assertThat(suwonScheduleTypes).doesNotContain("SPECIAL_RECEIPT");

        // 임의공급(고촌센트럴자이 15차) 상세: 3개 주택형, 1일 접수 일정
        long gochonId = findAnnouncementId("CHEONGYAKHOME_OPTIONAL", "2026940275");
        JsonNode gochonDetail = getJson("/api/v1/announcements/" + gochonId);
        assertThat(gochonDetail.required("region").asString()).isEqualTo("GYEONGGI");
        assertThat(countDetailModels(gochonDetail)).isEqualTo(3);
        assertThat(gochonDetail.required("schedules")).hasSize(3);
    }

    /**
     * 규칙 세트({@code RuleSetCatalog})가 없는 국민주택·잔여세대 실제 공고는
     * 비회원 자격 분석에서 확정 {@code ELIGIBLE}/{@code INELIGIBLE}을 내지 않고
     * {@code UNSUPPORTED_SUPPLY}로 보류({@code NEEDS_REVIEW})하는지 확인합니다.
     */
    @Test
    void defersEligibilityForNationalAndRemainingRealNotices() throws Exception {
        importAllRealFixtures();
        String cookie = createGuestDraft();

        // 1) 국민주택(2026000648): UNSUPPORTED_SUPPLY 보류
        long suwonId = findAnnouncementId("CHEONGYAKHOME", "2026000648");
        long suwonGeneralSupplyId = findSupplyId(suwonId, "GENERAL");
        JsonNode suwonResult = postEligibility(suwonId, suwonGeneralSupplyId, cookie);
        assertDeferredWithoutConfirmedDecision(suwonResult, "UNSUPPORTED_SUPPLY");

        // 2) 임의공급(2026940275): 잔여세대 규칙 미지원(UNSUPPORTED_SUPPLY) 보류
        long gochonId = findAnnouncementId("CHEONGYAKHOME_OPTIONAL", "2026940275");
        long gochonSupplyId = findAnySupplyId(gochonId);
        JsonNode gochonResult = postEligibility(gochonId, gochonSupplyId, cookie);
        assertDeferredWithoutConfirmedDecision(gochonResult, "UNSUPPORTED_SUPPLY");

        // 3) 무순위(2026910314): 잔여세대 규칙 미지원(UNSUPPORTED_SUPPLY) 보류
        long cheonwangId = findAnnouncementId("CHEONGYAKHOME_REMAINING", "2026910314");
        long cheonwangSupplyId = findAnySupplyId(cheonwangId);
        JsonNode cheonwangResult = postEligibility(cheonwangId, cheonwangSupplyId, cookie);
        assertDeferredWithoutConfirmedDecision(cheonwangResult, "UNSUPPORTED_SUPPLY");
    }

    /**
     * 경기 민영 공고(남한산성입구역, 2026000610)에 가상 일정 정정과 가상 전체 취소를 적용했을 때
     * 상세 revision 증가 및 취소 후 목록 제외·자격 분석 NOTICE_CANCELED 보류가 동작하는지 확인합니다.
     *
     * <p>실제 정정공고(2026-12-16)는 중도금·대출 안내 변경이라 API 일정은 동일하므로,
     * 아래 일정 변경 날짜와 전체 취소 URL은 가상 시나리오 입력입니다.
     */
    @Test
    void reflectsSyntheticCorrectionAndCancellationInListDetailAndEligibility() throws Exception {
        JsonNode realRoot = loadJson("fixtures/real-notice-samples.json");
        JsonNode seongnamNode = realRoot.required("namhansanseongArkL");
        Scope gyeonggiScope = new Scope(
                "청약홈-성남-239", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("경기"));

        Notice initial = mapper.toNotice(seongnamNode.required("announcement"), toList(seongnamNode.required("models")));
        importService.apply(singleBatch("CHEONGYAKHOME", gyeonggiScope, initial,
                Instant.parse("2026-12-24T00:00:00Z"), List.of()));

        long id = findAnnouncementId("CHEONGYAKHOME", "2026000610");
        assertThat(getJson("/api/v1/announcements/" + id).required("announcementRevision").asLong()).isEqualTo(1L);

        // 가상 정정 입력: 1순위 기타지역 접수일이 하루 늦춰진 정정 배치를 반영한다.
        ObjectNode correctedAnn = (ObjectNode) seongnamNode.required("announcement").deepCopy();
        correctedAnn.put("GNRL_RNK1_ETC_AREA_RCPTDE", "2026-12-24");
        correctedAnn.put("GNRL_RNK1_ETC_AREA_ENDDE", "2026-12-24");
        Notice corrected = mapper.toNotice(correctedAnn, toList(seongnamNode.required("models")));
        importService.apply(singleBatch("CHEONGYAKHOME", gyeonggiScope, corrected,
                Instant.parse("2026-12-24T01:00:00Z"), List.of()));

        assertThat(getJson("/api/v1/announcements/" + id).required("announcementRevision").asLong()).isEqualTo(2L);

        // 가상 전체 취소 입력(실제 전체 취소 공고문 미확보로 example.org 사용)
        Cancellation cancel = new Cancellation(
                new SourceKey("2026000610", "2026000610"),
                "https://example.org/fixtures/synthetic-cancellation/2026000610",
                LocalDate.of(2026, 12, 24),
                Instant.parse("2026-12-24T02:00:00Z"),
                true);
        importService.apply(singleBatch("CHEONGYAKHOME", gyeonggiScope, corrected,
                Instant.parse("2026-12-24T02:00:00Z"), List.of(cancel)));

        // 취소 확정 공고는 목록에서 제외되고, 자격 분석은 NOTICE_CANCELED로 보류된다.
        JsonNode listAfterCancel = getJson("/api/v1/announcements?region=GYEONGGI");
        assertThat(listAfterCancel.required("totalElements").asLong()).isZero();

        String cookie = createGuestDraft();
        long supplyId = findSupplyId(id, "GENERAL");
        JsonNode canceledEligibility = postEligibility(id, supplyId, cookie);
        assertDeferredWithoutConfirmedDecision(canceledEligibility, "NOTICE_CANCELED");
    }

    private void importAllRealFixtures() throws Exception {
        JsonNode realRoot = loadJson("fixtures/real-notice-samples.json");
        JsonNode remRoot = loadJson("fixtures/cheongyakhome-remaining-optional-sample.json");

        Notice suwon = mapper.toNotice(
                realRoot.required("suwonDangsuB3").required("announcement"),
                toList(realRoot.required("suwonDangsuB3").required("models")));
        Notice seongnam = mapper.toNotice(
                realRoot.required("namhansanseongArkL").required("announcement"),
                toList(realRoot.required("namhansanseongArkL").required("models")));
        Scope aptScope = new Scope(
                "청약홈-경기-239", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("경기"));
        importService.apply(new AnnouncementBatch(
                "CHEONGYAKHOME", aptScope, Instant.parse("2026-12-26T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 2, 2, 2, "matchCount", List.of(new PageEvidence(1, 2, true))),
                List.of(suwon, seongnam), List.of()));

        Notice gochon = mapper.toNotice(
                remRoot.required("optionalSupply").required("announcement"),
                toList(remRoot.required("optionalSupply").required("models")),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.OPTIONAL_SUPPLY, null, null));
        importService.apply(singleBatch("CHEONGYAKHOME_OPTIONAL", aptScope, gochon,
                Instant.parse("2026-12-23T00:10:00Z"), List.of()));

        Notice cheonwang = mapper.toNotice(
                remRoot.required("remainingPost").required("announcement"),
                toList(remRoot.required("remainingPost").required("models")),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.POST_UNRANKED, null, null));
        Scope seoulScope = new Scope(
                "청약홈-서울-239", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
        importService.apply(singleBatch("CHEONGYAKHOME_REMAINING", seoulScope, cheonwang,
                Instant.parse("2026-12-23T00:00:00Z"), List.of()));
    }

    private static AnnouncementBatch singleBatch(String source, Scope scope, Notice notice,
                                                 Instant observedAt, List<Cancellation> cancellations) {
        return new AnnouncementBatch(
                source, scope, observedAt,
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(notice), cancellations);
    }

    private long findAnnouncementId(String source, String houseManageNo) {
        return jdbc.queryForObject(
                "select id from announcement where source = ? and house_manage_no = ?",
                Long.class, source, houseManageNo);
    }

    private long findSupplyId(long announcementId, String type) {
        return jdbc.queryForObject(
                "select id from announcement_supply where announcement_id = ? and type = ?",
                Long.class, announcementId, type);
    }

    private long findAnySupplyId(long announcementId) {
        return jdbc.queryForObject(
                "select id from announcement_supply where announcement_id = ? order by id limit 1",
                Long.class, announcementId);
    }

    private String createGuestDraft() throws IOException, InterruptedException {
        String answers = answersFor("seoulAtBoundary");
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/guest/draft"))
                        .header("Origin", ORIGIN)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(answers))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(201);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private JsonNode postEligibility(long announcementId, long supplyId, String cookie)
            throws IOException, InterruptedException {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port
                                + "/api/v1/announcements/" + announcementId
                                + "/supplies/" + supplyId + "/eligibility"))
                        .header("Origin", ORIGIN)
                        .header("Cookie", cookie)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private JsonNode getJson(String path) throws IOException, InterruptedException {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).as("GET %s", path).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static int countDetailModels(JsonNode detail) {
        int count = detail.required("unassignedHousingModels").size();
        for (JsonNode complex : detail.required("complexes")) {
            count += complex.required("housingModels").size();
        }
        return count;
    }

    private static void assertDeferredWithoutConfirmedDecision(JsonNode result, String expectedReason) {
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("rankGroup").asString()).isEqualTo("UNKNOWN");
        assertThat(result.required("reason").asString()).isEqualTo(expectedReason);
        assertThat(result.required("score").isNull()).isTrue();
    }

    private static String answersFor(String caseName) throws IOException {
        try (var input = new ClassPathResource("fixtures/s03.json").getInputStream()) {
            for (var scenario : JSON.readTree(input).path("scenarios")) {
                if (caseName.equals(scenario.path("case").asString())) {
                    return JSON.writeValueAsString(scenario.required("answers"));
                }
            }
        }
        throw new AssertionError("fixtures/s03.json에 " + caseName + " 시나리오가 없습니다.");
    }

    private static JsonNode loadJson(String relativePath) throws Exception {
        return JSON.readTree(Files.readString(Path.of(relativePath)));
    }

    private static List<JsonNode> toList(JsonNode arrayNode) {
        List<JsonNode> list = new ArrayList<>();
        arrayNode.forEach(list::add);
        return list;
    }
}
