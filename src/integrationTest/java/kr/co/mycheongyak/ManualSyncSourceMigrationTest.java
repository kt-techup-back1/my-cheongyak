package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V8이 기존 수동 수집 기록을 보존한 채 LH 원천과 사전청약 단계를 허용하는지 확인합니다(#258). */
@Testcontainers
class ManualSyncSourceMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final String REQUESTS = """
            select concat_ws('|', id, source, status, requested_at, started_at, finished_at, execution_token)
            from announcement_sync_request order by id
            """;
    private static final String STAGES = """
            select concat_ws('|', sync_request_id, stage, write_token) from announcement_sync_stage
            order by sync_request_id, stage
            """;

    @Test
    void upgradeFromV7KeepsExistingRequestsAndAllowsLhSources() {
        // Given: V7 DB에 완료·실패한 MYHOME 기록과 진행 중인 MYHOME·APPLYHOME 요청이 있습니다.
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).target("7").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                insert into announcement_sync_request (source, status, requested_at, started_at, finished_at)
                    values ('MYHOME', 'COMPLETED', now(), now(), now()), ('MYHOME', 'FAILED', now(), now(), now());
                insert into announcement_sync_request (source, status, requested_at, started_at, execution_token)
                    values ('MYHOME', 'RUNNING', now(), now(), gen_random_uuid());
                insert into announcement_sync_request (source, status, requested_at)
                    values ('APPLYHOME', 'QUEUED', now());
                insert into announcement_sync_stage (sync_request_id, stage, write_token)
                    values (1, 'LH_NEW', gen_random_uuid()), (3, 'LH_NEW', null);
                """);
        var requests = jdbc.queryForList(REQUESTS, String.class);
        var stages = jdbc.queryForList(STAGES, String.class);

        // When: V8을 적용하고 이력을 검증합니다.
        var flyway = Flyway.configure().dataSource(dataSource).target("8").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        flyway.validate();

        // Then: 기존 요청과 단계는 그대로입니다.
        assertThat(jdbc.queryForList(REQUESTS, String.class)).isEqualTo(requests);
        assertThat(jdbc.queryForList(STAGES, String.class)).isEqualTo(stages);

        // Then: 사전청약은 새로 접수되고 진행 중 1건 제한을 받습니다.
        assertThat(insertQueued(jdbc, "LH_PRESUBSCRIPTION")).isEqualTo(1);
        assertActiveConflict(jdbc, "LH_PRESUBSCRIPTION");
        assertActiveConflict(jdbc, "APPLYHOME");

        // Then: 같은 LH 일반 수집을 실행하는 MYHOME이 진행 중이면 LH는 막히고, 끝나면 접수됩니다.
        assertActiveConflict(jdbc, "LH");
        jdbc.update("update announcement_sync_request set status = 'FAILED', finished_at = now() where id = 3");
        assertThat(insertQueued(jdbc, "LH")).isEqualTo(1);
        assertActiveConflict(jdbc, "LH");
        assertActiveConflict(jdbc, "MYHOME");

        // Then: 사전청약 단계를 저장할 수 있고 모르는 원천·단계는 계속 거부합니다.
        assertThat(insertStage(jdbc, "LH_PRESUBSCRIPTION")).isEqualTo(1);
        assertThatThrownBy(() -> insertStage(jdbc, "UNKNOWN"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_sync_stage_stage_check");
        assertThatThrownBy(() -> insertQueued(jdbc, "UNKNOWN"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_sync_request_source_check");
    }

    private static void assertActiveConflict(JdbcTemplate jdbc, String source) {
        assertThatThrownBy(() -> insertQueued(jdbc, source)).as(source)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_sync_request_active_source_key");
    }

    private static int insertQueued(JdbcTemplate jdbc, String source) {
        return jdbc.update("""
                insert into announcement_sync_request (source, status, requested_at) values (?, 'QUEUED', now())
                """, source);
    }

    private static int insertStage(JdbcTemplate jdbc, String stage) {
        return jdbc.update("insert into announcement_sync_stage (sync_request_id, stage) values (2, ?)", stage);
    }
}
