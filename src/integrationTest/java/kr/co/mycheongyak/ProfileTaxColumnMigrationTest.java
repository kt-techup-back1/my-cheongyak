package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** V7이 소득세 납부 답변을 보존한 채 컬럼 이름만 API에 맞추는지 확인합니다(#242). */
@Testcontainers
class ProfileTaxColumnMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final String OLD = "paid_income_tax_five_years";
    private static final String NEW = "paid_income_tax_for_five_years";

    @Test
    void upgradeFromV6KeepsTrueFalseAndUnansweredValues() {
        // Given: V6 DB에 true·false·null 답변을 가진 본인과 배우자가 있습니다.
        var dataSource = dataSource("v7_upgrade");
        Flyway.configure().dataSource(dataSource).defaultSchema("v7_upgrade").target("6").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        for (Boolean value : new Boolean[]{true, false, null}) {
            long id = jdbc.queryForObject(
                    "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
            jdbc.update("insert into member_profile (member_id, revision, updated_at, " + OLD + ") "
                    + "values (?, 0, now(), ?)", id, value);
            jdbc.update("insert into member_profile_spouse (member_id, " + OLD + ") values (?, ?)", id, value);
        }

        // When: 최신 버전까지 적용하고 이력을 검증합니다.
        var flyway = Flyway.configure().dataSource(dataSource).defaultSchema("v7_upgrade").load();
        flyway.migrate();
        flyway.validate();

        // Then: 두 테이블 모두 새 컬럼 이름에 값이 그대로 남습니다.
        for (String table : List.of("member_profile", "member_profile_spouse")) {
            assertThat(columns(jdbc, table)).contains(NEW).doesNotContain(OLD);
            assertThat(jdbc.queryForList("select " + NEW + " from " + table + " order by member_id", Boolean.class))
                    .containsExactly(true, false, null);
        }
    }

    @Test
    void emptyDatabaseMigratesToTheLatestColumnNames() {
        // Given: 빈 DB입니다.
        var dataSource = dataSource("v7_fresh");
        var flyway = Flyway.configure().dataSource(dataSource).defaultSchema("v7_fresh").load();

        // When: 전체 마이그레이션을 적용합니다.
        flyway.migrate();
        flyway.validate();

        // Then: 새 컬럼 이름만 있습니다.
        var jdbc = new JdbcTemplate(dataSource);
        for (String table : List.of("member_profile", "member_profile_spouse")) {
            assertThat(columns(jdbc, table)).contains(NEW).doesNotContain(OLD);
        }
    }

    private static List<String> columns(JdbcTemplate jdbc, String table) {
        return jdbc.queryForList("select column_name from information_schema.columns "
                + "where table_schema = current_schema() and table_name = ?", String.class, table);
    }

    private DriverManagerDataSource dataSource(String schema) {
        String jdbcUrl = POSTGRES.getJdbcUrl();
        String delimiter = jdbcUrl.contains("?") ? "&" : "?";
        return new DriverManagerDataSource(jdbcUrl + delimiter + "currentSchema=" + schema,
                POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
