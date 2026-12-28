package kr.co.mycheongyak;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** 지역별 접수 상태 집계(#419)를 실제 PostgreSQL에서 확인합니다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementMapSummaryIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();
    /** UTC로는 12월 27일이지만 한국 날짜는 12월 28일입니다. */
    private static final Instant NOW = Instant.parse("2026-12-27T16:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 28);

    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory entityManagers;
    @LocalServerPort int port;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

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
    void returnsBothRegionsWithZeroWhenThereAreNoNotices() throws Exception {
        var body = summary();

        assertThat(body.path("asOf").asString()).isEqualTo("2026-12-28");
        assertThat(body.path("closingWithinDays").asInt()).isEqualTo(3);
        assertThat(body.path("regions")).extracting(region -> region.path("region").asString())
                .containsExactly("SEOUL", "GYEONGGI");
        assertCounts(body, "SEOUL", 0, 0, 0, 0);
        assertCounts(body, "GYEONGGI", 0, 0, 0, 0);
    }

    @Test
    void countsNoticesStartingOrEndingOnTheKoreanDateAsOpen() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        receipt(1, "RECEIPT", TODAY, TODAY.plusDays(10));
        notice(2, "SEOUL", "ACTIVE");
        receipt(2, "RECEIPT", TODAY.minusDays(10), TODAY);
        // UTC 날짜(12-27)로 계산하면 접수 중이지만 한국 날짜로는 어제 마감입니다.
        notice(3, "SEOUL", "ACTIVE");
        receipt(3, "RECEIPT", TODAY.minusDays(3), TODAY.minusDays(1));

        assertCounts(summary(), "SEOUL", 2, 0, 1, 0);
    }

    @Test
    void keepsNoticeWithRemainingPriorityReceiptOutOfClosed() throws Exception {
        notice(1, "GYEONGGI", "ACTIVE");
        receipt(1, "SPECIAL_RECEIPT", TODAY.minusDays(2), TODAY.minusDays(1));
        receipt(1, "PRIORITY_1_RECEIPT", TODAY.plusDays(1), TODAY.plusDays(1));

        assertCounts(summary(), "GYEONGGI", 0, 1, 0, 0);
    }

    @Test
    void countsAsClosingSoonOnlyWhenLastReceiptEndsWithinThreeDays() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        receipt(1, "RECEIPT", TODAY.minusDays(1), TODAY.plusDays(3));
        notice(2, "SEOUL", "ACTIVE");
        receipt(2, "RECEIPT", TODAY.minusDays(1), TODAY.plusDays(4));
        // 지금 접수는 곧 끝나도 뒤에 남은 접수가 있으면 마감 임박이 아닙니다.
        notice(3, "SEOUL", "ACTIVE");
        receipt(3, "SPECIAL_RECEIPT", TODAY, TODAY);
        receipt(3, "PRIORITY_1_RECEIPT", TODAY.plusDays(5), TODAY.plusDays(5));
        // 마지막 종료일을 알 수 없으면 마감 임박이라고 말하지 않습니다.
        notice(4, "SEOUL", "ACTIVE");
        receipt(4, "SPECIAL_RECEIPT", TODAY, TODAY);
        receipt(4, "PRIORITY_1_RECEIPT", TODAY.plusDays(1), null);

        assertCounts(summary(), "SEOUL", 4, 0, 1, 0);
    }

    @Test
    void countsNoticeWithSeveralSchedulesOnce() throws Exception {
        notice(1, "SEOUL", "ACTIVE");
        receipt(1, "SPECIAL_RECEIPT", TODAY, TODAY);
        receipt(1, "PRIORITY_1_RECEIPT", TODAY, TODAY.plusDays(1));
        receipt(1, "PRIORITY_2_RECEIPT", TODAY.plusDays(2), TODAY.plusDays(2));
        receipt(1, "WINNER", TODAY.plusDays(9), null);

        assertCounts(summary(), "SEOUL", 1, 0, 1, 0);
    }

    @Test
    void excludesCanceledAndSupersededButIncludesMissingUnconfirmed() throws Exception {
        notice(1, "SEOUL", "CANCELED_CONFIRMED");
        notice(2, "SEOUL", "ACTIVE");
        notice(3, "SEOUL", "MISSING_UNCONFIRMED");
        jdbc.update("UPDATE announcement SET superseded_by_announcement_id = 3 WHERE id = 2");
        for (long id : new long[]{1, 2, 3}) {
            receipt(id, "RECEIPT", TODAY, TODAY.plusDays(7));
        }

        assertCounts(summary(), "SEOUL", 1, 0, 0, 0);
    }

    @Test
    void countsNoticeWithoutReceiptScheduleAsUnknownOnly() throws Exception {
        notice(1, "GYEONGGI", "ACTIVE");
        notice(2, "GYEONGGI", "ACTIVE");
        // 당첨자 발표 일정은 접수 상태를 알려 주지 않습니다.
        receipt(2, "WINNER", TODAY.minusDays(1), TODAY.minusDays(1));

        assertCounts(summary(), "GYEONGGI", 0, 0, 0, 2);
    }

    @Test
    void usesSameNumberOfQueriesRegardlessOfNoticeCount() throws Exception {
        var statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        notice(1, "SEOUL", "ACTIVE");
        receipt(1, "RECEIPT", TODAY, TODAY);
        long before = statistics.getPrepareStatementCount();
        summary();
        long forOne = statistics.getPrepareStatementCount() - before;

        for (long id = 2; id <= 30; id++) {
            notice(id, id % 2 == 0 ? "SEOUL" : "GYEONGGI", "ACTIVE");
            receipt(id, "RECEIPT", TODAY, TODAY);
        }
        before = statistics.getPrepareStatementCount();
        summary();

        assertThat(forOne).isEqualTo(1);
        assertThat(statistics.getPrepareStatementCount() - before).isEqualTo(forOne);
    }

    @Test
    void allowsAnonymousReadAndRejectsParametersAndUnregisteredMethods() throws Exception {
        assertThat(send("GET", "").statusCode()).isEqualTo(200);
        assertThat(send("GET", "?region=SEOUL").statusCode()).isEqualTo(400);
        for (String method : new String[]{"POST", "PUT", "DELETE"}) {
            assertThat(send(method, "").statusCode()).as(method).isEqualTo(403);
        }
    }

    private void notice(long id, String region, String status) {
        jdbc.update("""
                INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, source_status,
                    revision, cancellation_evidence, notice_fingerprint, updated_at, last_seen_at)
                VALUES (?, 'FIXTURE', 'summary-test', ?, '집계 검증 공고', ?, ?, 1,
                    CASE WHEN ? = 'CANCELED_CONFIRMED' THEN jsonb_build_object(
                        'key', jsonb_build_object('houseManageNo', 'summary-test', 'noticeNo', ?),
                        'officialUrl', 'https://example.org/fixtures/cancellation', 'publishedOn', '2026-12-01',
                        'verifiedAt', '2026-12-01T00:00:00Z', 'entireNotice', true) END,
                    'fixture:summary', now(), now())
                """, id, Long.toString(id), region, status, status, Long.toString(id));
    }

    private void receipt(long noticeId, String type, LocalDate startsOn, LocalDate endsOn) {
        jdbc.update("""
                INSERT INTO announcement_schedule (announcement_id, event_key, type, starts_on, ends_on)
                VALUES (?, ?, ?, ?, ?)
                """, noticeId, type + startsOn, type, startsOn, endsOn);
    }

    private JsonNode summary() throws Exception {
        var response = send("GET", "");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> send(String method, String query) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/api/v1/announcements/map/summary" + query))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static void assertCounts(JsonNode body, String region, int open, int upcoming, int closingSoon,
                                     int unknown) {
        assertThat(body.path("regions")).filteredOn(item -> region.equals(item.path("region").asString()))
                .singleElement().satisfies(item -> {
                    assertThat(item.path("openCount").asInt()).as("openCount").isEqualTo(open);
                    assertThat(item.path("upcomingCount").asInt()).as("upcomingCount").isEqualTo(upcoming);
                    assertThat(item.path("closingSoonCount").asInt()).as("closingSoonCount").isEqualTo(closingSoon);
                    assertThat(item.path("unknownCount").asInt()).as("unknownCount").isEqualTo(unknown);
                });
    }
}
