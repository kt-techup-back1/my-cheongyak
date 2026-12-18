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

    /** V3를 적용해도 기존 공고가 남고, 잘못된 정정 연결이 거부되는지 확인합니다. */
    @Test
    void upgradeKeepsExistingNoticeAndEnforcesLineageAndRecruitmentConstraints() {
        // Given: V2까지만 적용된 DB에 서울·경기 공고가 있습니다.
        var dataSource = dataSource("v3_upgrade");
        Flyway.configure().dataSource(dataSource).defaultSchema("v3_upgrade").target("2").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        insertNotice(jdbc, "seoul", "SEOUL");
        insertNotice(jdbc, "gyeonggi", "GYEONGGI");
        var baseChecksums = jdbc.queryForList(
                "select checksum from flyway_schema_history where version is not null order by installed_rank", Integer.class);


        // When: V3~V4를 적용하고 마이그레이션 이력을 검증합니다.
        var flyway = Flyway.configure().dataSource(dataSource).defaultSchema("v3_upgrade").target("4").load();
        flyway.migrate();
        flyway.validate();

        // Then: 기존 공고가 유지되고, 자기 참조·다른 지역 연결·세부 유형 누락은 거부됩니다.
        assertThat(jdbc.queryForList("""
                select version from flyway_schema_history where version is not null order by installed_rank
                """, String.class)).containsExactly("1", "2", "3", "4");
        assertThat(jdbc.queryForList("""
                select checksum from flyway_schema_history where version in ('1', '2') order by installed_rank
                """, Integer.class)).isEqualTo(baseChecksums);
        assertThat(jdbc.queryForObject("select count(*) from announcement", Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select count(*) from correction_incident_outbox", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from announcement_sync_stage", Long.class)).isZero();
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

    /** 남의 세대원을 내 프로필에 연결할 수 없고, 탈퇴해도 공개 공고는 남는지 확인합니다. */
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

    /** 같은 정정 사건을 여러 번 처리해도 알림이 한 번만 생기는지 확인합니다. */
    @Test
    void correctionEventInsertIsIdempotentForConcurrentWritersAndReplay() throws Exception {
        // Given: 정정 전후로 이어진 공고 A → B → C 중 이전 두 공고를 같은 회원이 즐겨찾기했습니다.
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

        String sharedKey = "a".repeat(64);
        var start = new CyclicBarrier(3);
        // When: 두 이전 공고에서 따라간 저장과, 같은 사건의 개정 기준 저장을 각각 실행합니다.
        try (var writers = Executors.newFixedThreadPool(3)) {
            var futures = List.of("superseded:3", "superseded:3", "revision:2").stream()
                    .map(key -> writers.submit(() -> {
                        start.await(5, TimeUnit.SECONDS);
                        return insertCorrection(jdbc, key, sharedKey);
                    })).toList();
            int inserted = 0;
            for (var future : futures) {
                inserted += future.get(10, TimeUnit.SECONDS);
            }
            assertThat(inserted).isEqualTo(1);
        }

        // Then: 재수집은 같은 사건을 만들지 않고, 같은 공고·revision의 별개 사건은 허용합니다.
        assertThat(insertCorrection(jdbc, "superseded:3", sharedKey)).isZero();
        assertThat(insertCorrection(jdbc, "revision:2", sharedKey)).isZero();
        assertThat(insertCorrection(jdbc, "superseded:3", "b".repeat(64))).isEqualTo(1);
        assertThat(insertCorrection(jdbc, "revision:2", "c".repeat(64))).isEqualTo(1);
        assertThat(jdbc.queryForList("select correction_incident_key from notification", String.class))
                .containsExactlyInAnyOrder(sharedKey, "b".repeat(64), "c".repeat(64));
        assertThatThrownBy(() -> insertCorrection(jdbc, "superseded:2", "d".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("notification_corrected_event_key_check");
        assertThatThrownBy(() -> insertCorrection(jdbc, "revision:2", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("notification_correction_incident_check");
        assertThatThrownBy(() -> insertCorrection(jdbc, "revision:2", "unconfirmed"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("notification_correction_incident_check");
    }

    /** 회원을 삭제하면 그 회원의 데이터가 어떤 테이블에도 남지 않는지 확인합니다. */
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

    /** 알림 목록·관심 공고·시설 검색이 전체를 훑지 않고 인덱스를 쓰는지 확인합니다. */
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
                select * from notification where member_id = 100 and in_app_visible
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

    private int insertCorrection(JdbcTemplate jdbc, String eventKey, String incidentKey) {
        return jdbc.update("""
                insert into notification (member_id, announcement_id, type, event_key, correction_incident_key, created_at)
                values (1, 3, 'CORRECTED', ?, ?, now())
                on conflict (member_id, correction_incident_key) where type = 'CORRECTED' do nothing
                """, eventKey, incidentKey);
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
