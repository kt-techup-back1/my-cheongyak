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

import java.util.List;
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

    @Test
    void deletingMemberCascadesThroughEveryOwnedV3Table() {
        // Given: 가입·프로필·알림·이관 및 수집 요청 데이터를 가진 가상 회원입니다.
        var dataSource = dataSource("v3_withdrawal");
        Flyway.configure().dataSource(dataSource).defaultSchema("v3_withdrawal").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        insertNotice(jdbc, "withdrawal", "SEOUL");
        jdbc.execute("""
                insert into member (created_at, updated_at) values (now(), now());
                insert into member_external_account (member_id, provider, subject, linked_at)
                    values (1, 'KAKAO', 'fixture', now());
                insert into member_session (member_id, auth_method, refresh_hash, created_at, expires_at)
                    values (1, 'KAKAO', decode(repeat('00', 32), 'hex'), now(), now() + interval '1 day');
                insert into member_one_time_token (member_id, purpose, token_hash, created_at, expires_at)
                    values (1, 'EMAIL_VERIFICATION', decode(repeat('01', 32), 'hex'), now(), now() + interval '1 hour');
                insert into kakao_login_transaction (state_hash, browser_binding_hash, mode, status,
                    created_at, expires_at, kakao_subject, link_member_id)
                    values (decode(repeat('02', 32), 'hex'), decode(repeat('03', 32), 'hex'),
                    'LOGIN', 'LINK_PENDING', now(), now() + interval '10 minutes', 'fixture', 1);
                insert into member_profile (member_id, revision, updated_at) values (1, 0, now());
                insert into member_profile_spouse (member_id) values (1);
                insert into member_household_member (member_id, member_key, sort_order) values (1, 'key', 0);
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, household_member_id)
                    values (1, 'home', 0, 'HOUSEHOLD_MEMBER', 1);
                insert into member_winning_record (member_id, owner_role, household_member_id)
                    values (1, 'HOUSEHOLD_MEMBER', 1);
                insert into member_preference (member_id, updated_at) values (1, now());
                insert into member_preferred_region (member_id, region) values (1, 'SEOUL');
                insert into member_preferred_facility (member_id, category) values (1, 'PARK');
                insert into member_preferred_housing_type (member_id, housing_type) values (1, 'PRIVATE_APT');
                insert into profile_draft_import (member_id, idempotency_key, request_hash, completed_at)
                    values (1, 'fixture', decode(repeat('04', 32), 'hex'), now());
                insert into member_interest (member_id, announcement_id, status, updated_at)
                    values (1, 1, 'INTERESTED', now());
                insert into notification_setting (member_id, type, channel, enabled)
                    values (1, 'NEW_MATCH', 'IN_APP', true);
                insert into notification (member_id, announcement_id, type, event_key, created_at)
                    values (1, 1, 'CANCELED', 'canceled', now());
                insert into notification_email_delivery (notification_id, status, attempt_count)
                    values (1, 'PENDING', 0);
                insert into announcement_sync_request (source, requested_by, status, requested_at)
                    values ('MYHOME', 1, 'COMPLETED', now());
                """);

        // When: 서비스가 사용할 단일 회원 삭제를 실행합니다.
        assertThat(jdbc.update("delete from member where id = 1")).isEqualTo(1);

        // Then: 신규 회원 소유 테이블은 모두 0행이며 요청자와 분리된 공공 데이터는 유지됩니다.
        for (String table : List.of("member_external_account", "member_session", "member_one_time_token",
                "kakao_login_transaction", "member_profile", "member_profile_spouse", "member_household_member",
                "member_owned_home", "member_winning_record", "member_preference", "member_preferred_region",
                "member_preferred_facility", "member_preferred_housing_type", "profile_draft_import", "member_interest",
                "notification_setting", "notification", "notification_email_delivery")) {
            assertThat(jdbc.queryForObject("select count(*) from " + table, Long.class)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from announcement_sync_request where requested_by is null",
                Long.class)).isEqualTo(1L);
    }

    @Test
    void selectiveFeedInterestAndFacilitySearchesUseIndexes() {
        // Given: 여러 회원·공고의 활동과 다양한 시설 좌표가 있는 실제 PostgreSQL입니다.
        var dataSource = dataSource("v3_query_plans");
        Flyway.configure().dataSource(dataSource).defaultSchema("v3_query_plans").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        insertNotice(jdbc, "plan", "SEOUL");
        jdbc.update("""
                insert into member (created_at, updated_at)
                select now(), now() from generate_series(1, 5000)
                """);
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                select id, 1, 'INTERESTED', true, now() from member
                """);
        jdbc.update("""
                insert into notification (member_id, announcement_id, type, event_key, created_at)
                select id, 1, 'CANCELED', 'canceled', now() from member
                """);
        jdbc.update("""
                insert into facility (source, source_key, category, name, latitude, longitude, fetched_at)
                select 'TEST', sequence::text, 'PARK', '가상 시설',
                    33 + sequence / 1000.0, 126 + sequence / 10000.0, now()
                from generate_series(1, 10000) as sequence
                """);
        jdbc.execute("analyze");

        // When: 회원 단위 알림/관심과 공급 유형·좌표를 제한한 시설 조회의 쿼리 계획을 읽습니다.
        String feedPlan = plan(jdbc, """
                select * from notification where member_id = 100
                order by created_at desc, id desc limit 20
                """);
        String interestPlan = plan(jdbc, """
                select * from member_interest where member_id = 100
                order by updated_at desc, id desc limit 20
                """);
        String facilityPlan = plan(jdbc, """
                select * from facility where category = 'PARK'
                and latitude between 37.500 AND 37.510 and longitude between 126.400 AND 126.500
                """);

        // Then: 순차 스캔 강제 비활성화 없이 실제 통계에서 선택도가 있는 인덱스를 사용합니다.
        assertThat(feedPlan).contains("notification_member_feed_idx");
        assertThat(interestPlan).contains("member_interest_member_id_announcement_id_key");
        assertThat(facilityPlan).contains("facility_category_coordinates_idx");
    }

    private static String plan(JdbcTemplate jdbc, String query) {
        return String.join("\n", jdbc.queryForList("explain " + query, String.class));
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
