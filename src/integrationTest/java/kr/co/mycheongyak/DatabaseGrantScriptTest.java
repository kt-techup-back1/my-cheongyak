package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DB 계정 권한 스크립트를 최신 마이그레이션을 적용한 새 PostgreSQL에 그대로 실행합니다(#121).
 * 새 테이블이 {@code scripts/prod/01-grants.sql} 목록에 없으면 여기서 실패합니다.
 */
@Testcontainers
class DatabaseGrantScriptTest {
    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17.12-alpine").withUsername("postgres");

    private static final String DEV_GRANTS = "shared-dev/01-grants.sql";
    private static final String DEV_VERIFY = "shared-dev/02-verify-admin.sql";
    private static final String DEV_VERIFY_AS_DEV = "shared-dev/03-verify-as-dev.sql";
    private static final String PROD_GRANTS = "prod/01-grants.sql";
    private static final String APP_ROLE = "my_cheongyak_app";

    private static final String APP_TABLES = """
            select tablename from pg_tables
            where schemaname = 'public' and tablename <> 'flyway_schema_history'
            order by tablename
            """;

    /** 역할은 데이터베이스가 아니라 서버 전체에 속하므로 한 번만 만듭니다. */
    @BeforeAll
    static void createRolesAndCopyScripts() {
        var jdbc = jdbc(POSTGRES.getDatabaseName());
        jdbc.execute("create role my_cheongyak_dev nologin");
        for (String developer : List.of("mc_dongyun", "mc_hanuk", "mc_minseung", "mc_sangmin", "mc_younghun")) {
            jdbc.execute("create role " + developer + " login");
            jdbc.execute("grant my_cheongyak_dev to " + developer + " with inherit true, set false");
        }
        for (String supabaseRole : List.of("anon", "authenticated", "service_role")) {
            jdbc.execute("create role " + supabaseRole + " nologin");
        }
        jdbc.execute("create role " + APP_ROLE + " login");
        POSTGRES.copyFileToContainer(MountableFile.forHostPath("scripts"), "/scripts");
    }

    @Test
    void developersGetDmlOnEveryAppTableAndRerunningKeepsIt() throws Exception {
        var jdbc = migratedDatabase("dev_grants");

        assertSucceeds(psql("dev_grants", "postgres", DEV_GRANTS));
        assertSucceeds(psql("dev_grants", "postgres", DEV_GRANTS));

        assertThat(jdbc.queryForList(APP_TABLES, String.class)).isNotEmpty().allSatisfy(table ->
                assertThat(privileges(jdbc, "mc_hanuk", table)).as(table)
                        .containsExactly("SELECT", "INSERT", "UPDATE", "DELETE"));
        assertThat(privileges(jdbc, "mc_hanuk", "flyway_schema_history")).isEmpty();
        assertSucceeds(psql("dev_grants", "postgres", DEV_VERIFY));
        assertSucceeds(psql("dev_grants", "mc_hanuk", DEV_VERIFY_AS_DEV));
    }

    @Test
    void developersGetDmlOnTablesCreatedAfterTheScript() throws Exception {
        var jdbc = migratedDatabase("dev_new_table");
        assertSucceeds(psql("dev_new_table", "postgres", DEV_GRANTS));

        jdbc.execute("create table added_later (id int)");

        assertThat(privileges(jdbc, "mc_hanuk", "added_later"))
                .containsExactly("SELECT", "INSERT", "UPDATE", "DELETE");
        assertSucceeds(psql("dev_new_table", "postgres", DEV_VERIFY));
    }

    /** 새 마이그레이션이 만든 테이블을 운영 목록에 넣지 않으면 이 테스트가 psql 오류를 보여 주며 실패합니다. */
    @Test
    void productionListMatchesMigrationTablesAndGrantsDmlOnly() throws Exception {
        var jdbc = migratedDatabase("prod_grants");

        assertSucceeds(psql("prod_grants", "postgres", PROD_GRANTS));
        assertSucceeds(psql("prod_grants", "postgres", PROD_GRANTS));

        assertThat(jdbc.queryForList(APP_TABLES, String.class)).isNotEmpty().allSatisfy(table ->
                assertThat(privileges(jdbc, APP_ROLE, table)).as(table)
                        .contains("SELECT")
                        .isSubsetOf("SELECT", "INSERT", "UPDATE", "DELETE"));
        assertThat(privileges(jdbc, APP_ROLE, "flyway_schema_history")).isEmpty();

        // 필요한 읽기·쓰기는 되고, 목록에서 뺀 DELETE와 DDL은 거부됩니다.
        assertSucceeds(run("prod_grants", APP_ROLE, """
                insert into guest_draft (token_hash, answers, created_at, expires_at)
                values (repeat('a', 64), '{}', now(), now() + interval '168 hours');
                update guest_draft set answers = '{"k":1}';
                delete from guest_draft;
                delete from member_one_time_token;
                delete from kakao_login_transaction;
                select count(*) from announcement;
                """));
        for (String denied : List.of("delete from announcement", "truncate guest_draft",
                "create table probe (id int)", "alter table guest_draft add column probe int",
                "drop table guest_draft", "select * from flyway_schema_history")) {
            var result = run("prod_grants", APP_ROLE, denied);
            assertThat(result.getExitCode()).as(denied).isNotZero();
            assertThat(result.getStderr()).as(denied)
                    .containsAnyOf("permission denied", "must be owner");
        }
    }

    @Test
    void productionScriptNamesUnlistedAndUnknownTablesWithoutChangingGrants() throws Exception {
        var jdbc = migratedDatabase("prod_mismatch");
        jdbc.execute("create table added_later (id int)");
        jdbc.execute("drop table walking_route_cache");

        var result = psql("prod_mismatch", "postgres", PROD_GRANTS);

        assertThat(result.getExitCode()).isNotZero();
        assertThat(result.getStderr()).contains("scripts/prod/01-grants.sql",
                "목록에 없는 테이블: added_later", "DB에 없는 테이블: walking_route_cache");
        assertThat(privileges(jdbc, APP_ROLE, "announcement")).isEmpty();
    }

    @Test
    void productionScriptRejectsAnAppRoleThatCanActAsTheOwner() throws Exception {
        var jdbc = migratedDatabase("prod_owner");
        jdbc.execute("grant pg_write_all_data to " + APP_ROLE);
        try {
            var result = psql("prod_owner", "postgres", PROD_GRANTS);

            assertThat(result.getExitCode()).isNotZero();
            assertThat(result.getStderr()).contains(APP_ROLE, "pg_write_all_data");
        } finally {
            jdbc.execute("revoke pg_write_all_data from " + APP_ROLE);
        }
    }

    private static JdbcTemplate migratedDatabase(String name) {
        jdbc(POSTGRES.getDatabaseName()).execute("create database " + name);
        var dataSource = dataSource(name);
        Flyway.configure().dataSource(dataSource).load().migrate();
        return new JdbcTemplate(dataSource);
    }

    private static DriverManagerDataSource dataSource(String database) {
        String url = "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
        return new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(dataSource(database));
    }

    private static List<String> privileges(JdbcTemplate jdbc, String role, String table) {
        return List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER").stream()
                .filter(privilege -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "select has_table_privilege(?, ?, ?)", Boolean.class, role, "public." + table, privilege)))
                .toList();
    }

    /** 컨테이너 안 로컬 접속은 비밀번호 없이 허용되므로 계정 이름만 바꿔 그 계정의 권한으로 실행합니다. */
    private static org.testcontainers.containers.Container.ExecResult psql(String database, String user, String script)
            throws IOException, InterruptedException {
        return POSTGRES.execInContainer("psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", user, "-d", database,
                "-f", "/scripts/" + script);
    }

    private static org.testcontainers.containers.Container.ExecResult run(String database, String user, String sql)
            throws IOException, InterruptedException {
        return POSTGRES.execInContainer("psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", user, "-d", database, "-c", sql);
    }

    private static void assertSucceeds(org.testcontainers.containers.Container.ExecResult result) {
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }
}
