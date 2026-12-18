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

/** V5가 기존 답변을 보존하고 두 프로필 테이블의 이력과 당첨일 조합을 검증하는지 확인합니다(#252). */
@Testcontainers
class ProfileDisqualifiedWinMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    /** 기존 회원의 이력은 미응답으로 남고, 당첨일에는 명시적인 취소 이력이 필요합니다. */
    @Test
    void upgradePreservesExistingAnswersAndEnforcesDisqualifiedWinDateChecks() {
        // Given: V4에 서로 다른 당첨 이력 답변을 저장한 본인·배우자가 있습니다.
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).target("4").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        long memberId = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
        jdbc.update("insert into member_profile (member_id, revision, updated_at, has_winning_history) "
                + "values (?, 0, now(), true)", memberId);
        jdbc.update("insert into member_profile_spouse (member_id, has_winning_history) values (?, false)", memberId);
        var originalProfile = jdbc.queryForMap("select * from member_profile where member_id = ?", memberId);
        var originalSpouse = jdbc.queryForMap("select * from member_profile_spouse where member_id = ?", memberId);

        // When: 기존 데이터가 있는 DB에 V5를 적용합니다.
        var flyway = Flyway.configure().dataSource(dataSource).target("5").load();
        flyway.migrate();
        flyway.validate();

        // Then: 기존 값은 보존되고 두 테이블의 신규 컬럼은 모두 NULL입니다.
        assertThat(jdbc.queryForMap("select * from member_profile where member_id = ?", memberId))
                .containsAllEntriesOf(originalProfile)
                .containsEntry("has_disqualified_win_cancellation", null).containsEntry("disqualified_won_on", null);
        assertThat(jdbc.queryForMap("select * from member_profile_spouse where member_id = ?", memberId))
                .containsAllEntriesOf(originalSpouse)
                .containsEntry("has_disqualified_win_cancellation", null).containsEntry("disqualified_won_on", null);

        // Then: 두 제약은 이력이 NULL 또는 FALSE인 날짜를 거부하고 TRUE이면 날짜 유무를 모두 허용합니다.
        for (String table : List.of("member_profile", "member_profile_spouse")) {
            String update = "update " + table + " set ";
            String dateAssignment = "disqualified_won_on = date '2026-01-01' where member_id = ?";
            assertThatThrownBy(() -> jdbc.update(update + dateAssignment, memberId))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(table + "_disqualified_win_date_check");
            assertThat(jdbc.update(update + "has_disqualified_win_cancellation = false where member_id = ?", memberId))
                    .isEqualTo(1);
            assertThatThrownBy(() -> jdbc.update(update + dateAssignment, memberId))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(table + "_disqualified_win_date_check");
            assertThat(jdbc.update(update + "has_disqualified_win_cancellation = true where member_id = ?", memberId))
                    .isEqualTo(1);
            assertThat(jdbc.update(update + dateAssignment, memberId)).isEqualTo(1);
        }
    }
}
