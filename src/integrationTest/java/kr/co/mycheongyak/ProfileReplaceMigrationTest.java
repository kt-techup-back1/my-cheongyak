package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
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

/** V4가 V3 데이터를 보존하고 정렬 제약만 완화하는지 실제 PostgreSQL에서 확인합니다(#246). */
@Testcontainers
class ProfileReplaceMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final String CONSTRAINTS = """
            select conrelid::regclass::text || ' ' || conname as name, pg_get_constraintdef(oid) as definition
            from pg_constraint
            where conrelid in ('member_household_member'::regclass, 'member_owned_home'::regclass)
              and contype <> 'n'
            order by 1
            """;

    /** V3에 저장된 세대원 값·소유 관계가 이름 변경 뒤에도 그대로이고 다른 제약은 바뀌지 않는지 확인합니다. */
    @Test
    void upgradeFromV3KeepsDataAndEveryOtherConstraint() {
        // Given: V3 DB에 true·false·null 값의 세대원 세 명과 그들이 연결된 주택이 있습니다.
        var dataSource = dataSource("v4_upgrade");
        Flyway.configure().dataSource(dataSource).defaultSchema("v4_upgrade").target("3").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("insert into member (created_at, updated_at) values (now(), now())");
        jdbc.update("""
                insert into member_household_member (member_id, member_key, sort_order, owned_home_previously)
                values (1, 'yes', 0, true), (1, 'no', 1, false), (1, 'unknown', 2, null)
                """);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, household_member_id,
                    ownership_needs_reconfirmation)
                values (1, 'joint', 0, 'JOINT_WITH_HOUSEHOLD', 1, true)
                """);
        jdbc.update("insert into member_profile (member_id, revision, updated_at, owned_home_previously) "
                + "values (1, 0, now(), true)");
        var v3Constraints = jdbc.queryForList(CONSTRAINTS);
        var baseChecksums = jdbc.queryForList(
                "select checksum from flyway_schema_history where version is not null order by installed_rank",
                Integer.class);

        // When: V4를 적용하고 이력을 검증합니다.
        var flyway = Flyway.configure().dataSource(dataSource).defaultSchema("v4_upgrade").target("4").load();
        flyway.migrate();
        flyway.validate();

        // Then: V1~V3 체크섬은 그대로이고 V4가 추가됩니다.
        assertThat(jdbc.queryForList("select version from flyway_schema_history where version is not null "
                + "order by installed_rank", String.class)).containsExactly("1", "2", "3", "4");
        assertThat(jdbc.queryForList("select checksum from flyway_schema_history where version in ('1','2','3') "
                + "order by installed_rank", Integer.class)).isEqualTo(baseChecksums);

        // Then: 세대원 컬럼만 새 이름이 되고 값·소유 관계는 같으며, 본인·배우자 컬럼 이름은 그대로입니다.
        assertThat(columns(jdbc, "member_household_member")).contains("owns_home_previously")
                .doesNotContain("owned_home_previously");
        assertThat(columns(jdbc, "member_profile")).contains("owned_home_previously");
        assertThat(columns(jdbc, "member_profile_spouse")).contains("owned_home_previously");
        assertThat(jdbc.queryForList("select owns_home_previously from member_household_member order by sort_order",
                Boolean.class)).containsExactly(true, false, null);
        assertThat(jdbc.queryForObject("select household_member_id from member_owned_home where home_key = 'joint'",
                Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select owned_home_previously from member_profile", Boolean.class)).isTrue();

        // Then: 정렬 UNIQUE 둘만 정의가 바뀌고(지연 가능, 기본은 즉시 검사) 나머지 제약은 같습니다.
        var v4Constraints = jdbc.queryForList(CONSTRAINTS);
        var changed = v4Constraints.stream().filter(row -> !v3Constraints.contains(row)).toList();
        assertThat(changed).extracting(row -> row.get("name"))
                .containsExactlyInAnyOrder("member_household_member member_household_member_member_id_sort_order_key",
                        "member_owned_home member_owned_home_member_id_sort_order_key");
        assertThat(changed).extracting(row -> row.get("definition")).allSatisfy(definition ->
                assertThat(definition.toString()).isEqualTo("UNIQUE (member_id, sort_order) DEFERRABLE"));
        assertThat(v4Constraints).hasSameSizeAs(v3Constraints);
        assertThat(jdbc.queryForList("""
                select condeferrable, condeferred from pg_constraint
                where conname in ('member_household_member_member_id_sort_order_key',
                                  'member_owned_home_member_id_sort_order_key')
                """)).allSatisfy(row -> assertThat(row).containsEntry("condeferrable", true)
                .containsEntry("condeferred", false));
    }

    /** 두 행의 순서를 한 문장으로 맞바꿀 수 있지만 중복 순서와 범위 밖 값은 여전히 즉시 거부되는지 확인합니다. */
    @Test
    void singleStatementSwapSucceedsWhileDuplicatesAndRangeStayRejected() {
        // Given: 최신 스키마의 빈 DB에 세대원·주택이 두 건씩 있습니다.
        var dataSource = dataSource("v4_fresh");
        Flyway.configure().dataSource(dataSource).defaultSchema("v4_fresh").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("insert into member (created_at, updated_at) values (now(), now())");
        jdbc.update("insert into member_household_member (member_id, member_key, sort_order) "
                + "values (1, 'a', 0), (1, 'b', 1)");
        jdbc.update("insert into member_owned_home (member_id, home_key, sort_order, owner_role) "
                + "values (1, 'x', 0, 'APPLICANT'), (1, 'y', 1, 'APPLICANT')");

        // When: 한 문장으로 0↔1을 교환합니다.
        jdbc.update("update member_household_member set sort_order = 1 - sort_order where member_id = 1");
        jdbc.update("update member_owned_home set sort_order = 1 - sort_order where member_id = 1");

        // Then: 교환되고 PK는 그대로입니다.
        assertThat(jdbc.queryForList("select member_key from member_household_member order by sort_order",
                String.class)).containsExactly("b", "a");
        assertThat(jdbc.queryForList("select id from member_owned_home order by sort_order", Long.class))
                .containsExactly(2L, 1L);

        // Then: 중복 순서와 범위 밖 순서는 문장이 끝나는 즉시 거부됩니다.
        assertThatThrownBy(() -> jdbc.update("update member_household_member set sort_order = 0 where member_key = 'a'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update member_owned_home set sort_order = 10 where home_key = 'x'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from member_household_member where sort_order in (0, 1)",
                Long.class)).isEqualTo(2L);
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
