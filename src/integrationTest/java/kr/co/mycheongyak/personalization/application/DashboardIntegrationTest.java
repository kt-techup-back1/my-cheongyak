package kr.co.mycheongyak.personalization.application;

import jakarta.persistence.EntityManagerFactory;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

/**
 * 대시보드를 실제 PostgreSQL과 다른 도메인의 Service로 조합합니다(FR-12, #194).
 * 실패하면 다른 회원의 정보나 정정 전 공고가 보이거나, 한 조회의 장애가 전체 화면을 실패시킬 수 있습니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DashboardIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "set lock_timeout = '500ms'");
        registry.add("spring.flyway.enabled", () -> true);
    }

    @MockitoSpyBean Clock clock;
    @Autowired DashboardMvpService dashboard;
    @Autowired EntityManagerFactory entities;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired RequestSchemaValidator schemas;

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
    }

    /** 문래 공고의 접수 시작(11-23) 닷새 전입니다. 공고일(11-13)이 지났습니다. */
    @BeforeEach
    void today() {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), seoul)).when(clock).withZone(seoul);
    }

    @Test
    @Order(1)
    void membersSeeOnlyTheirOwnData() {
        long first = member();
        profile(first);
        jdbc.update("insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at) "
                + "values (?, 1024, 'INTERESTED', true, now())", first);
        newMatch(first);
        long second = member();

        var mine = validated(new AnalysisIdentity.Member(first));
        var other = validated(new AnalysisIdentity.Member(second));
        var anonymous = validated(new AnalysisIdentity.Anonymous());

        assertThat(mine.candidateCount()).isEqualTo(1);
        assertThat(mine.interestCount()).isEqualTo(1);
        assertThat(mine.newMatchCount()).isEqualTo(1);
        assertThat(mine.score()).isNotNull();
        assertThat(other.candidateCount()).isZero();
        assertThat(other.interestCount()).isZero();
        assertThat(other.newMatchCount()).isZero();
        assertThat(other.score()).isNull();
        assertThat(anonymous.interestCount()).isNull();
        assertThat(anonymous.score()).isNull();
        assertThat(anonymous.newMatchCount()).isZero();
        assertThat(mine.unavailableSections()).isEmpty();
        assertThat(anonymous.unavailableSections()).isEmpty();
        assertThat(other.unavailableSections()).isEmpty();
        assertThat(other.upcomingEvents()).isEmpty();
        // 문래 공고의 여러 날에 걸친 접수도 한 번만 표시하고, 별개의 순위별 일정은 남깁니다.
        assertThat(mine.upcomingEvents()).allSatisfy(event -> assertThat(event.announcementId()).isEqualTo("1024"))
                .extracting(event -> event.schedule().id()).containsExactly("4101", "4102", "4103", "4104", "4105");
        assertThat(anonymous.upcomingEvents()).isEqualTo(mine.upcomingEvents());
    }

    @Test
    @Order(2)
    void failedSubQueryLeavesTheOtherSectionsReadable() throws SQLException {
        long member = member();
        profile(member);
        try (var blocker = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword())) {
            blocker.setAutoCommit(false);
            blocker.createStatement().execute("lock table notification in access exclusive mode");

            var result = validated(new AnalysisIdentity.Member(member));

            assertThat(result.unavailableSections()).containsExactly(DashboardUnavailableSection.NEW_MATCH_COUNT);
            assertThat(result.upcomingEvents()).isEmpty();
            assertThat(result.newMatchCount()).isNull();
            assertThat(result.candidateCount()).isEqualTo(1);
            assertThat(result.closingSoon()).hasSize(1);
            assertThat(result.interestCount()).isZero();
            blocker.rollback();
        }
    }

    @Test
    @Order(3)
    void correctedNoticeReplacesTheOriginal() {
        long member = member();
        profile(member);
        copyNotice("-corrected", "정정 공고", 1);
        // 정정본이 원래 공고 키를 이어받고 접수 기간이 바뀐 상태입니다.
        jdbc.update("update announcement set house_manage_no = 'replaced', notice_no = 'replaced' where id = 1024");
        jdbc.update("update announcement set house_manage_no = '2026000560', notice_no = '2026000560', "
                + "notice_fingerprint = 'fixture:2026000560' where title = '정정 공고'");
        jdbc.update("update announcement set superseded_by_announcement_id = "
                + "(select id from announcement where title = '정정 공고') where id = 1024");

        var values = validated(new AnalysisIdentity.Member(member));

        assertThat(values.closingSoon()).extracting(PersonalizationMvpContract.AnnouncementSummary::title)
                .containsExactly("정정 공고");
        assertThat(values.candidateCount()).isEqualTo(1);
        assertThat(validated(new AnalysisIdentity.Anonymous()).upcomingEvents()).isNotEmpty()
                .allSatisfy(event -> assertThat(event.title()).isEqualTo("정정 공고"));
    }

    /** SQL 수가 공고 수에 비례하지 않는지 확인하고 소요 시간을 남깁니다. */
    @Test
    @Order(4)
    void sqlCountDoesNotGrowWithNotices() {
        long member = member();
        profile(member);
        var identity = new AnalysisIdentity.Member(member);
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            copyNotice("-few", "소량", 20);
            long start = statistics.getPrepareStatementCount();
            validated(identity);
            long few = statistics.getPrepareStatementCount() - start;

            copyNotice("-many", "다량", 150);
            start = statistics.getPrepareStatementCount();
            validated(identity);
            assertThat(statistics.getPrepareStatementCount() - start).isEqualTo(few);

            copyNotice("-bulk", "대량", 228);
            validated(identity);
            start = statistics.getPrepareStatementCount();
            long began = System.nanoTime();
            var result = validated(identity);
            long millis = (System.nanoTime() - began) / 1_000_000;
            System.out.printf("dashboard active=%d candidates=%d millis=%d sql=%d%n",
                    jdbc.queryForObject("select count(*) from announcement where source_status = 'ACTIVE' "
                            + "and superseded_by_announcement_id is null", Integer.class),
                    result.candidateCount(), millis, statistics.getPrepareStatementCount() - start);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    /** HTTP 응답과 같은 직렬화 결과가 OpenAPI 스키마를 지키는지 함께 확인합니다. */
    private Dashboard validated(AnalysisIdentity identity) {
        var result = dashboard.dashboard(identity);
        schemas.validateResponse("Dashboard", json.valueToTree(result));
        return result;
    }

    /** 문래 공고를 단지·주택형·공급·수량·일정까지 복제합니다. */
    private void copyNotice(String suffix, String title, int count) {
        jdbc.update("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    official_url, source_address, source_status, revision, notice_fingerprint, updated_at,
                    last_seen_at, housing_classification, housing_type)
                select source, house_manage_no || ? || g, notice_no || ? || g, ?, region, notice_date,
                    official_url, source_address, source_status, revision, notice_fingerprint || ? || g, updated_at,
                    last_seen_at, housing_classification, housing_type
                from announcement, generate_series(1, ?) g where id = 1024
                """, suffix, suffix, title, suffix, count);
        String copies = "(select id from announcement where house_manage_no like '2026000560" + suffix + "%') n";
        jdbc.update("insert into notice_complex (announcement_id, complex_key, association_status, name, address) "
                + "select n.id, c.complex_key, c.association_status, c.name, c.address from notice_complex c, "
                + copies + " where c.announcement_id = 1024");
        jdbc.update("insert into announcement_supply (announcement_id, type) "
                + "select n.id, s.type from announcement_supply s, " + copies + " where s.announcement_id = 1024");
        jdbc.update("insert into housing_model (announcement_id, notice_complex_id, model_key, model_no, name, "
                + "exclusive_area_m2, top_price_won, special_household_total, source_supply_counts) "
                + "select n.id, c.id, m.model_key, m.model_no, m.name, m.exclusive_area_m2, m.top_price_won, "
                + "m.special_household_total, m.source_supply_counts from housing_model m cross join " + copies
                + " join notice_complex c on c.announcement_id = n.id where m.announcement_id = 1024");
        jdbc.update("insert into housing_model_supply (announcement_id, housing_model_id, supply_id, "
                + "household_count, status) select n.id, m.id, s.id, q.household_count, q.status "
                + "from housing_model_supply q join housing_model om on om.id = q.housing_model_id "
                + "join announcement_supply os on os.id = q.supply_id cross join " + copies
                + " join housing_model m on m.announcement_id = n.id and m.model_key = om.model_key "
                + "join announcement_supply s on s.announcement_id = n.id and s.type = os.type "
                + "where q.announcement_id = 1024");
        jdbc.update("insert into announcement_schedule (announcement_id, event_key, supply_id, type, starts_on, "
                + "ends_on, area) select n.id, e.event_key, s.id, e.type, e.starts_on, e.ends_on, e.area "
                + "from announcement_schedule e cross join " + copies
                + " left join announcement_supply os on os.id = e.supply_id "
                + "left join announcement_supply s on s.announcement_id = n.id and s.type = os.type "
                + "where e.announcement_id = 1024");
    }

    private long member() {
        return jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
    }

    /** 문래 일반공급의 필수 조건을 갖춘 단독 신청 회원입니다. */
    private void profile(long id) {
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, current_sido_code, continuous_sido_code, continuous_sido_since,
                    overseas_stay_exceeded, account_has_account, account_type, account_qualifying_joined_on,
                    account_opened_on, account_deposit_won, account_was_used_for_winning, has_winning_history,
                    has_disqualified_win_cancellation, household_size, child_count, unborn_child_count)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        '2026-11-13', '2026-11-13', '2026-11-13', '11', '11', '2020-01-01', 'NO', true,
                        'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000, false, false, false,
                        1, 0, 0)
                """, id);
    }

    private void newMatch(long member) {
        jdbc.update("insert into notification (member_id, announcement_id, type, event_key, in_app_visible, "
                + "schedule_changed, created_at) values (?, 1024, 'NEW_MATCH', 'dashboard', true, false, now())",
                member);
    }
}
