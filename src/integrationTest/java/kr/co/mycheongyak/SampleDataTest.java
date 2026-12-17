package kr.co.mycheongyak;

import kr.co.mycheongyak.common.dev.SampleDataLoader;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * local 프로필로 서버를 켜면 표본 데이터가 자동으로 들어가는지 검증합니다.
 * 스키마가 바뀌어 표본 SQL이 깨지면 팀원 PC에서 서버가 켜지지 않으므로, 이 테스트가 CI에서 먼저 잡아야 합니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@Testcontainers
class SampleDataTest {
    private static final String TODAY = "(now() at time zone 'Asia/Seoul')::date";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SampleDataLoader loader;

    @LocalServerPort
    int port;

    /** 로컬 서버를 켜면 지역별로 페이지를 넘겨 볼 만큼의 표본 60건이 들어가는지 확인합니다. */
    @Test
    void startupLoadsSixtyAnnouncementsAcrossRegions() {
        assertThat(count("select count(*) from announcement")).isEqualTo(60);
        assertThat(count("select count(*) from announcement where source = 'SAMPLE' and title like '[샘플]%'"))
                .isEqualTo(59);
        // 목록 API는 취소 공고를 빼므로, 최대 크기(50)로도 2페이지, 지역별로도 기본 크기(20) 2페이지가 나와야 합니다.
        assertThat(count("select count(*) from announcement where source_status <> 'CANCELED_CONFIRMED'"))
                .isGreaterThan(50);
        for (String region : List.of("SEOUL", "GYEONGGI")) {
            assertThat(count("select count(*) from announcement where source_status <> 'CANCELED_CONFIRMED' "
                    + "and region = '" + region + "'")).isGreaterThan(20);
        }
    }

    /** 표본에 접수 전·접수 중·마감, 취소, 공고일 없음 같은 상태가 모두 있는지 확인합니다. */
    @Test
    void samplesCoverReceiptPhasesAndSpecialCases() {
        String receipt = "select count(*) from announcement_schedule s join announcement a on a.id = s.announcement_id "
                + "where a.source = 'SAMPLE' and s.type = 'RECEIPT' and ";
        assertThat(count(receipt + "s.starts_on > " + TODAY)).isPositive();
        assertThat(count(receipt + TODAY + " between s.starts_on and s.ends_on")).isPositive();
        assertThat(count(receipt + "s.ends_on < " + TODAY)).isPositive();
        assertThat(jdbc.queryForList("select distinct source_status from announcement", String.class))
                .containsExactlyInAnyOrder("ACTIVE", "MISSING_UNCONFIRMED", "CANCELED_CONFIRMED");
        assertThat(jdbc.queryForList("select distinct housing_classification from announcement", String.class))
                .contains("PRIVATE", "NATIONAL");
        assertThat(jdbc.queryForList("select distinct status from housing_model_supply", String.class))
                .containsExactlyInAnyOrder("CONFIRMED", "SOURCE_EMPTY", "UNVERIFIED_MAPPING");
        assertThat(count("select count(*) from announcement where notice_date is null")).isPositive();
        assertThat(count("select count(*) from housing_model_supply where household_count = 0")).isPositive();
    }

    /** 표본 60건 모두 상세 API가 정상 응답하는지 확인합니다. */
    @Test
    void everySampleSatisfiesTheDetailContract() throws Exception {
        var json = new JsonMapper();
        try (var client = HttpClient.newHttpClient()) {
            var ids = jdbc.queryForList("select id from announcement order by id", Long.class);
            assertThat(ids).hasSize(60);
            for (Long id : ids) {
                var request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/announcements/" + id)).build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).as("announcement %d", id).isEqualTo(200);
                AnnouncementResponseContract.verify(json.readTree(response.body()));
            }
        }
    }

    /** 서버를 다시 켜도 표본이 중복되지 않고, 팀원이 고친 값을 덮어쓰지 않는지 확인합니다. */
    @Test
    void restartDoesNotDuplicateOrOverwrite() throws Exception {
        int rows = totalRows();
        String title = jdbc.queryForObject("select title from announcement where id = 9001", String.class);
        jdbc.update("update announcement set title = '팀원이 바꾼 제목' where id = 9001");
        // 수집·정정이 문래 표본을 갱신해 지문이 달라진 상태에서도 시작이 실패하면 안 됩니다.
        jdbc.update("update announcement set notice_fingerprint = 'collected' where id = 1024");
        try {
            loader.run(new DefaultApplicationArguments());

            assertThat(totalRows()).isEqualTo(rows);
            assertThat(jdbc.queryForObject("select title from announcement where id = 9001", String.class))
                    .isEqualTo("팀원이 바꾼 제목");
        } finally {
            // 같은 DB를 쓰는 다른 테스트에 영향이 없게 되돌립니다.
            jdbc.update("update announcement set title = ? where id = 9001", title);
            jdbc.update("update announcement set notice_fingerprint = 'fixture:2026000560' where id = 1024");
        }
    }

    /** 수집으로 이미 들어온 문래 공고가 있으면 표본 문래를 중복해서 넣지 않는지 확인합니다. */
    @Test
    void skipsMunraeWhenTheSameSourceNoticeAlreadyExists() throws Exception {
        for (String table : List.of("announcement_schedule", "housing_model_supply", "housing_model",
                "announcement_supply", "notice_complex")) {
            jdbc.update("delete from " + table + " where announcement_id = 1024");
        }
        jdbc.update("delete from announcement where id = 1024");
        jdbc.update("""
                insert into announcement (id, source, house_manage_no, notice_no, title, region, source_status,
                    revision, notice_fingerprint, updated_at, last_seen_at)
                values (8000, 'CHEONGYAKHOME', '2026000560', '2026000560', '수집한 문래', 'SEOUL', 'ACTIVE',
                    1, 'collected', now(), now())""");
        try {
            loader.run(new DefaultApplicationArguments());

            assertThat(count("select count(*) from announcement where id = 1024")).isZero();
        } finally {
            jdbc.update("delete from announcement where id = 8000");
            loader.run(new DefaultApplicationArguments());
        }
        assertThat(count("select count(*) from announcement where id = 1024")).isOne();
    }

    private int totalRows() {
        return count("""
                select (select count(*) from announcement) + (select count(*) from notice_complex)
                    + (select count(*) from announcement_supply) + (select count(*) from housing_model)
                    + (select count(*) from housing_model_supply) + (select count(*) from announcement_schedule)""");
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }
}
