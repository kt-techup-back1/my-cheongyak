package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DB 마이그레이션 V2가 기존(V1) 데이터를 안전하게 옮기는지 검사합니다.
 * <p>공용 개발 DB에는 이미 V1 데이터가 있습니다. V2가 그 데이터를 지우거나 반만 바꾼 채 실패하면 복구가 어렵습니다.
 * 새 마이그레이션이 기존 데이터를 바꾼다면 같은 방식의 테스트를 추가합니다(docs/LEARNING_GUIDE.md "DB 스키마 변경").
 */
@Testcontainers
class AnnouncementMigrationTest {
    private static final String VALID_EVIDENCE = """
            {"key":{"houseManageNo":"house-01","noticeNo":"notice-01"},
             "officialUrl":"https://example.org/fixtures/cancellation",
             "publishedOn":"2026-12-07","verifiedAt":"2026-12-07T15:00:00Z","entireNotice":true}
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /**
     * V2를 적용해도 기존 공고가 남는지, 공백만 있는 원천 키가 거부되는지,
     * "취소 확정" 상태는 같은 공고의 전체 취소 근거(URL·공고일·확인 시각)를 모두 갖춰야만 저장되는지 확인합니다.
     */
    @Test
    void v2KeepsV1DataAndRequiresMatchingCompleteCancellationEvidence() {
        var dataSource = dataSource("valid_upgrade");
        var before = Flyway.configure().dataSource(dataSource).defaultSchema("valid_upgrade").target("1").load();
        before.migrate();
        var jdbc = new JdbcTemplate(dataSource);
        insertExample(jdbc);

        var after = Flyway.configure().dataSource(dataSource).defaultSchema("valid_upgrade").target("2").load();
        after.migrate();
        after.validate();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where version is not null order by installed_rank",
                String.class)).containsExactly("1", "2");
        assertThat(jdbc.queryForObject("select source_status from announcement where id = 1", String.class))
                .isEqualTo("ACTIVE");

        for (String column : List.of("source", "house_manage_no", "notice_no")) {
            for (String blank : List.of("", " ", "\t\n")) {
                assertThatThrownBy(() -> jdbc.update("update announcement set " + column + " = ? where id = 1", blank))
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("announcement_source_key_not_blank");
            }
        }

        assertThatThrownBy(() -> confirmCancellation(jdbc, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_confirmed_cancellation_evidence");
        for (String evidence : List.of("null", "{}", "[]",
                VALID_EVIDENCE.replace("notice-01", "other-notice"),
                VALID_EVIDENCE.replace("house-01", "other-house"),
                VALID_EVIDENCE.replace("true", "false"),
                VALID_EVIDENCE.replace("https://example.org/fixtures/cancellation", "invalid:fixture"),
                VALID_EVIDENCE.replace("2026-12-07T15:00:00Z", "unknown"),
                VALID_EVIDENCE.replace("\"publishedOn\":\"2026-12-07\"", "\"publishedOn\":null"))) {
            assertThatThrownBy(() -> confirmCancellation(jdbc, evidence))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("announcement_confirmed_cancellation_evidence");
        }
        assertThat(jdbc.queryForObject("select source_status from announcement where id = 1", String.class))
                .isEqualTo("ACTIVE");
        assertThat(confirmCancellation(jdbc, VALID_EVIDENCE)).isEqualTo(1);
    }

    /** V2 규칙에 어긋나는 기존 행이 있으면 V2 전체가 취소되는지 확인합니다. DB가 반만 바뀐 상태로 남는 것을 막습니다. */
    @Test
    void v2FailsWithoutPartiallyMigratingOnAnInvalidV1Row() {
        var dataSource = dataSource("invalid_upgrade");
        Flyway.configure().dataSource(dataSource).defaultSchema("invalid_upgrade").target("1").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        insertExample(jdbc);
        confirmCancellation(jdbc, null);

        var after = Flyway.configure().dataSource(dataSource).defaultSchema("invalid_upgrade").target("2").load();
        assertThatThrownBy(after::migrate).isInstanceOf(FlywayException.class)
                .hasMessageContaining("announcement_confirmed_cancellation_evidence");
        assertThat(jdbc.queryForList("select version from flyway_schema_history where version is not null", String.class))
                .containsExactly("1");
        assertThat(jdbc.queryForObject("select source_status from announcement where id = 1", String.class))
                .isEqualTo("CANCELED_CONFIRMED");
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.table_constraints
                where constraint_schema = 'invalid_upgrade'
                  and constraint_name = 'announcement_source_key_not_blank'
                """, Long.class)).isZero();
    }

    private static DriverManagerDataSource dataSource(String schema) {
        String jdbcUrl = POSTGRES.getJdbcUrl();
        String delimiter = jdbcUrl.contains("?") ? "&" : "?";
        return new DriverManagerDataSource(jdbcUrl + delimiter + "currentSchema=" + schema,
                POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void insertExample(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into announcement (id, source, house_manage_no, notice_no, title, region, source_status,
                    revision, notice_fingerprint, updated_at, last_seen_at)
                values (1, 'FIXTURE', 'house-01', 'notice-01', 'Fixture', 'SEOUL', 'ACTIVE', 1,
                    'fixture:1', '2026-12-08T00:00:00+09:00', '2026-12-08T00:00:00+09:00')
                """);
    }

    private static int confirmCancellation(JdbcTemplate jdbc, String evidence) {
        return jdbc.update("""
                update announcement set source_status = 'CANCELED_CONFIRMED', cancellation_evidence = cast(? as jsonb)
                where id = 1
                """, evidence);
    }
}
