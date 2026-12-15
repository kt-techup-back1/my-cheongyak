package kr.co.mycheongyak;

import kr.co.mycheongyak.member.notification.application.CorrectionEventKey;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V3를 실제 PostgreSQL에 적용해 기존 공고 보존과 신규 저장 제약을 검사합니다. */
@Testcontainers
class MvpFoundationMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @Test
    void upgradeKeepsExistingNoticeAndEnforcesLineageAndRecruitmentConstraints() {
        // Given: V2까지만 적용된 DB에 서울·경기 공고가 있습니다.
        var dataSource = dataSource("v3_upgrade");
        Flyway.configure().dataSource(dataSource).defaultSchema("v3_upgrade").target("2").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        insertNotice(jdbc, "seoul", "SEOUL");
        insertNotice(jdbc, "gyeonggi", "GYEONGGI");

        // When: V3를 적용하고 마이그레이션 이력을 검증합니다.
        var flyway = Flyway.configure().dataSource(dataSource).defaultSchema("v3_upgrade").load();
        flyway.migrate();
        flyway.validate();

        // Then: 기존 공고가 유지되고, 자기 참조·다른 지역 연결·세부 유형 누락은 거부됩니다.
        assertThat(jdbc.queryForList("""
                select version from flyway_schema_history where version is not null order by installed_rank
                """, String.class)).containsExactly("1", "2", "3");
        assertThat(jdbc.queryForObject("select recruitment_type from announcement where id = 1", String.class))
                .isEqualTo("MAIN");
        assertThatThrownBy(() -> jdbc.update("update announcement set superseded_by_announcement_id = 1 where id = 1"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_superseded_not_self_check");
        assertThatThrownBy(() -> jdbc.update("update announcement set superseded_by_announcement_id = 2 where id = 1"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_superseded_same_region_fk");
        assertThatThrownBy(() -> jdbc.update("update announcement set recruitment_type = 'REMAINING' where id = 1"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("announcement_remaining_kind_check");
        assertThat(jdbc.update("""
                update announcement set recruitment_type = 'REMAINING', remaining_supply_kind = 'OPTIONAL_SUPPLY'
                where id = 1
                """)).isEqualTo(1);
    }

    @Test
    void freshInstallEnforcesProfileOwnershipAndPreservesPublicNoticeOnWithdrawal() {
        // Given: 빈 DB에 V1부터 적용한 뒤 회원 2명과 공고, 세대원을 저장합니다.
        var dataSource = dataSource("v3_fresh");
        Flyway.configure().dataSource(dataSource).defaultSchema("v3_fresh").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("insert into member (created_at, updated_at) values (now(), now()), (now(), now())");
        insertNotice(jdbc, "seoul", "SEOUL");
        jdbc.update("insert into member_household_member (member_id, member_key, sort_order) values (1, 'fixture', 0)");
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, asset_kind, housing_kind)
                values (1, 'fixture-home', 0, 'APPLICANT', 'HOUSE', 'MULTI_USER')
                """);
        jdbc.update("insert into member_interest (member_id, announcement_id, status, updated_at) "
                + "values (1, 1, 'INTERESTED', now())");

        // When/Then: 잘못된 혼인 조합과 다른 회원의 세대원 참조를 DB가 거부합니다.
        assertThatThrownBy(() -> jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with)
                values (1, 0, now(), 'PRE_MARRIED', 'SPOUSE')
                """)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("member_profile_marital_applying_check");
        assertThatThrownBy(() -> jdbc.update("""
                insert into member_winning_record (member_id, owner_role, household_member_id)
                values (2, 'HOUSEHOLD_MEMBER', 1)
                """)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("""
                insert into member_winning_record (member_id, owner_role, household_member_id)
                values (1, 'HOUSEHOLD_MEMBER', 1)
                """)).isEqualTo(1);

        // When: 회원을 실제 삭제합니다.
        jdbc.update("delete from member where id = 1");

        // Then: 회원 소유 행은 모두 제거되고 공고는 유지됩니다.
        assertThat(jdbc.queryForObject("select count(*) from member_household_member", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from member_winning_record", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from member_interest", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from member_owned_home", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(1L);
    }

    @Test
    void correctionEventInsertIsIdempotentForConcurrentWritersAndReplay() throws Exception {
        // Given: A → B → C 계보의 두 이전 공고를 같은 회원이 즐겨찾습니다.
        var dataSource = dataSource("v3_corrections");
        Flyway.configure().dataSource(dataSource).defaultSchema("v3_corrections").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("insert into member (created_at, updated_at) values (now(), now())");
        insertNotice(jdbc, "original", "SEOUL");
        insertNotice(jdbc, "intermediate", "SEOUL");
        insertNotice(jdbc, "latest", "SEOUL");
        jdbc.update("update announcement set superseded_by_announcement_id = id + 1 where id in (1, 2)");
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (1, 1, 'INTERESTED', true, now()), (1, 2, 'INTERESTED', true, now())
                """);

        jdbc.update("update announcement set revision = 2 where id = 3");

        // When: 서로 다른 이전 공고에서 발견된 동일 사건을 두 연결이 같은 키로 동시에 저장합니다.
        var start = new CyclicBarrier(2);
        try (var writers = Executors.newFixedThreadPool(2)) {
            var fromOriginal = writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return insertCorrection(jdbc, CorrectionEventKey.forCorrection(3, 2, true));
            });
            var fromIntermediate = writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return insertCorrection(jdbc, CorrectionEventKey.forCorrection(3, 2, true));
            });

            // Then: 하나만 커밋되고 재수집에서도 같은 알림을 만들지 않습니다.
            assertThat(fromOriginal.get(10, TimeUnit.SECONDS) + fromIntermediate.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(insertCorrection(jdbc, CorrectionEventKey.forCorrection(3, 2, true))).isZero();
        assertThat(jdbc.queryForList("select event_key from notification", String.class)).containsExactly("superseded:3");
        assertThatThrownBy(() -> insertCorrection(jdbc, "superseded:2"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("notification_corrected_event_key_check");

        // 별도 인플레이스 개정은 같은 공고에 revision 키로 한 번 저장할 수 있습니다.
        jdbc.update("update announcement set revision = 3 where id = 3");
        String laterRevision = CorrectionEventKey.forCorrection(3, 3, false);
        assertThat(insertCorrection(jdbc, laterRevision)).isEqualTo(1);
        assertThat(insertCorrection(jdbc, laterRevision)).isZero();
        assertThat(jdbc.queryForList("select event_key from notification", String.class))
                .containsExactlyInAnyOrder("superseded:3", "revision:3");
    }

    private int insertCorrection(JdbcTemplate jdbc, String eventKey) {
        return jdbc.update("""
                insert into notification (member_id, announcement_id, type, event_key, created_at)
                values (1, 3, 'CORRECTED', ?, now())
                on conflict on constraint notification_event_key_unique do nothing
                """, eventKey);
    }

    private DriverManagerDataSource dataSource(String schema) {
        String jdbcUrl = POSTGRES.getJdbcUrl();
        String delimiter = jdbcUrl.contains("?") ? "&" : "?";
        return new DriverManagerDataSource(jdbcUrl + delimiter + "currentSchema=" + schema,
                POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insertNotice(JdbcTemplate jdbc, String key, String region) {
        jdbc.update("""
                insert into announcement (source, house_manage_no, notice_no, title, region, source_status,
                    revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MIGRATION_TEST', ?, ?, '표본 공고', ?, 'ACTIVE', 1, 'fixture', now(), now())
                """, key, key, region);
    }
}
