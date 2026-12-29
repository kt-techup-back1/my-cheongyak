package kr.co.mycheongyak.personalization.application;

import jakarta.persistence.EntityManagerFactory;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemLivingEnvironmentStatus;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 공고 3,000건에서 추천 검색의 SQL 수·페이지·회원 분리를 실제 PostgreSQL로 확인합니다(#195).
 * 복사한 공고도 검증된 문래 규칙과 지문이 같아 모든 공급·주택형의 조건을 실제로 판정합니다(판정 비용이 가장 큰 경우).
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@Testcontainers
class RecommendationSearchIntegrationTest {
    private static final int NOTICES = 3_000;
    private static final int BATCHES = NOTICES / 200 + 1;
    private static final JsonMapper JSON = new JsonMapper();
    /** 부부가 각각 신청해 공급·주택형마다 두 명의를 판정합니다. */
    private static final String PROFILE = """
            {"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
             "birthDate":"1990-01-01","isHouseholder":true,"ownsHome":false,"ownedHomePreviously":false,
             "householdSize":2,"childCount":0,"householdMembersComplete":true,"householdOwnedHomeCount":0,
             "ownedHomesComplete":true,"hasWinningHistory":false,"hasDisqualifiedWinCancellation":false,
             "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
             "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                "recognizedPaymentCount":24,"recognizedPaymentWon":2400000,"openedOn":"2020-01-01",
                "qualifyingJoinedOn":"2020-01-01","depositWon":3000000,"wasUsedForWinning":false},
             "spouse":{"marriedOn":"2023-11-13","sameResidentRegisterAsApplicant":true,
                "birthDate":"1991-01-01","isHouseholder":false,"ownsHome":false,"ownedHomePreviously":false,
                "hasWinningHistory":false,"hasDisqualifiedWinCancellation":false,
                "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                    "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                    "recognizedPaymentCount":24,"recognizedPaymentWon":2400000,"openedOn":"2020-01-01",
                    "qualifyingJoinedOn":"2020-01-01","depositWon":3000000,"wasUsedForWinning":false}}}
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }

    @MockitoBean WalkingRouteProvider routes;
    @Autowired MemberProfileService profiles;
    @Autowired RecommendationSearch search;
    @Autowired PersonalizationMvpService recommendations;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory entities;

    /** 문래 공고(공급 7종 × 주택형 3개, 일정 8건)를 접수 예정으로 옮겨 3,000건으로 늘립니다. */
    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        var jdbc = new JdbcTemplate(dataSource);
        int copies = NOTICES - 1;
        int days = (int) (LocalDate.now(ZoneId.of("Asia/Seoul")).toEpochDay() - LocalDate.of(2026, 11, 13).toEpochDay());
        jdbc.update("""
                insert into announcement (id, source, house_manage_no, notice_no, title, region, notice_date, official_url,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at, housing_classification, housing_type)
                select 100000 + n, source, 'copy-' || n, 'copy-' || n, title || n, region, notice_date, official_url,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at, housing_classification, housing_type
                from announcement, generate_series(1, ?) n where id = 1024""", copies);
        jdbc.update("""
                insert into notice_complex (id, announcement_id, complex_key, association_status, name, latitude, longitude,
                    coordinate_source, coordinate_verified_at)
                select 100000 + n, 100000 + n, 'copy-' || n, 'VERIFIED', name, 37.5 + n * 0.0001, 126.9, 'FIXTURE', now()
                from notice_complex, generate_series(1, ?) n where id = 1101""", copies);
        jdbc.update("""
                insert into announcement_supply (id, announcement_id, type)
                select 1000000 + n * 10 + (id - 2050), 100000 + n, type
                from announcement_supply, generate_series(1, ?) n where announcement_id = 1024""", copies);
        jdbc.update("""
                insert into housing_model (id, announcement_id, notice_complex_id, model_key, model_no, name,
                    exclusive_area_m2, top_price_won, special_household_total, source_supply_counts)
                select 1000000 + n * 10 + (id - 3101), 100000 + n, 100000 + n, model_key, model_no, name,
                    exclusive_area_m2, top_price_won, special_household_total, source_supply_counts
                from housing_model, generate_series(1, ?) n where announcement_id = 1024""", copies);
        jdbc.update("""
                insert into housing_model_supply (announcement_id, housing_model_id, supply_id, household_count, status)
                select 100000 + n, 1000000 + n * 10 + (housing_model_id - 3101), 1000000 + n * 10 + (supply_id - 2050),
                    household_count, status
                from housing_model_supply, generate_series(1, ?) n where announcement_id = 1024""", copies);
        jdbc.update("""
                insert into announcement_schedule (id, announcement_id, event_key, supply_id, type, starts_on, ends_on, area)
                select 1000000 + n * 10 + (id - 4101), 100000 + n, event_key,
                    1000000 + n * 10 + (supply_id - 2050), type, starts_on + ?, ends_on + ?, area
                from announcement_schedule, generate_series(1, ?) n where announcement_id = 1024""", days, days, copies);
        jdbc.execute("analyze");
    }

    @BeforeEach
    void resetWalking() {
        when(routes.findRoute(any(), any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("외부 호출 중 DB 트랜잭션").isFalse();
            return new Result.Route(400, 300);
        });
        jdbc.update("delete from walking_route_cache");
        jdbc.update("delete from facility");
    }

    @Test
    void sqlCountFollowsBatchesNotNotices(TestReporter report) {
        // Given: 선호 시설 유형 3개와 단지 주변 시설이 있는 회원이다.
        var member = member("PARK", "SUBWAY", "MEDICAL");
        for (String category : List.of("PARK", "SUBWAY", "MEDICAL")) {
            jdbc.update("""
                    insert into facility (source, source_key, category, name, latitude, longitude, fetched_at)
                    select 'FIXTURE', ? || n, ?, '시설', 37.5 + n * 0.001, 126.9, now() from generate_series(1, 300) n
                    """, category, category);
        }
        query(member, 0);

        // When: 캐시가 있는 상태에서 같은 검색을 다섯 번 반복한다.
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        var millis = new ArrayList<Long>();
        long statements = 0;
        for (int run = 0; run < 5; run++) {
            statistics.clear();
            long started = System.nanoTime();
            var page = query(member, 0);
            millis.add(Duration.ofNanos(System.nanoTime() - started).toMillis());
            statements = statements(statistics);
            assertThat(page.totalElements()).isEqualTo(NOTICES - 1);
            assertThat(page.walkingEvaluation().truncated()).isTrue();
            assertThat(page.walkingEvaluation().evaluatedAnnouncementCount()).isEqualTo(10);
        }
        report.publishEntry(Map.of("notices", "" + NOTICES, "sql", "" + statements, "millis", millis.toString()));

        // Then: 공고 배치당 6개, 프로필·선호는 고정, 도보는 요청 상한(단지 20·경로 30) 안이다.
        assertThat(statements).isLessThanOrEqualTo(BATCHES * 6L + 15 + 20 * 3 + 30 * 5);
    }

    @Test
    void searchWithoutFacilityPreferenceReadsOnlyNoticesAndProfile(TestReporter report) {
        var member = member();
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        long started = System.nanoTime();

        var page = query(member, 0);

        long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        report.publishEntry(Map.of("sql", "" + statements(statistics), "millis", "" + millis));
        assertThat(page.walkingEvaluation()).isNull();
        // 문래 원본 한 건은 접수가 끝나 후보에서 빠진다.
        assertThat(page.totalElements()).isEqualTo(NOTICES - 1);
        assertThat(statements(statistics)).isLessThanOrEqualTo(BATCHES * 6L + 15);
    }

    @Test
    void pagesHaveNoGapsOrDuplicates() {
        // Given: 제목이 '문래29'로 시작하는 111건(29, 290~299, 2900~2999)은 서로 다른 조회 배치에 흩어져 있다.
        var member = member();
        var seen = new HashSet<String>();
        int read = 0;
        for (int page = 0; page < 3; page++) {
            var items = search.search(member, JSON.readValue("""
                    {"scope":"CANDIDATE","keyword":"문래29","size":50,"page":%d}""".formatted(page),
                    DiscoveryQuery.class)).items();
            read += items.size();
            items.stream().map(MatchItem::id).forEach(seen::add);
        }

        assertThat(read).isEqualTo(111);
        assertThat(seen).hasSize(111);
    }

    @Test
    void usesOnlyTheCallersPreferences() {
        // Given: 다른 회원만 시설 선호를 저장했다. 시설 데이터는 아직 없다(#257).
        var other = member("PARK");
        var member = member();

        assertThat(query(member, 0).walkingEvaluation()).isNull();
        assertThat(query(other, 0).items()).first().satisfies(item ->
                assertThat(item.livingEnvironmentStatus()).isEqualTo(MatchItemLivingEnvironmentStatus.NOT_EVALUATED));
    }

    @Test
    void candidateIdsUseBatchedSqlWithoutWalking(TestReporter report) {
        // Given: 시설 선호가 있는 회원이 접수가 끝난 원본(1024)까지 3,000건을 요청한다.
        var member = member("PARK", "SUBWAY", "MEDICAL");
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        long started = System.nanoTime();

        var found = recommendations.findCandidateAnnouncementIds(member, allIds());

        long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        report.publishEntry(Map.of("sql", "" + statements(statistics), "millis", "" + millis));
        assertThat(found).isEqualTo(allIds());
        // Then: 공고 배치(15개)당 6개와 고정 조회뿐이며 도보 경로는 조회하지 않는다.
        assertThat(statements(statistics)).isLessThanOrEqualTo(NOTICES / 200 * 6L + 15);
        verifyNoInteractions(routes);
    }

    @Test
    void candidateIdsExcludeInactiveAndSupersededNotices() {
        // Given: 프로필이 없는 회원과, 원천에서 사라진 비활성 공고(100001)·정정으로 대체된 공고(100002)다.
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        jdbc.update("update announcement set source_status = 'MISSING_UNCONFIRMED' where id = 100001");
        jdbc.update("update announcement set superseded_by_announcement_id = 100003 where id = 100002");
        try {
            var found = recommendations.findCandidateAnnouncementIds(new AnalysisIdentity.Member(id),
                    Set.of(100001L, 100002L, 100003L, 999999L));

            // Then: 판단 보류인 활성 공고만 남고 요청하지 않은 공고는 없다.
            assertThat(found).containsExactly(100003L);
        } finally {
            jdbc.update("update announcement set source_status = 'ACTIVE' where id = 100001");
            jdbc.update("update announcement set superseded_by_announcement_id = null where id = 100002");
        }
    }

    private static Set<Long> allIds() {
        return Stream.concat(Stream.of(1024L), LongStream.range(1, NOTICES).mapToObj(n -> 100000 + n))
                .collect(Collectors.toSet());
    }

    private DiscoveryPage query(AnalysisIdentity member, int page) {
        return search.search(member, JSON.readValue(
                "{\"scope\":\"CANDIDATE\",\"size\":50,\"page\":" + page + "}", DiscoveryQuery.class));
    }

    private AnalysisIdentity member(String... facilities) {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        profiles.replaceProfile(id, new MemberProfileService.ProfileUpdate(null, 2, false, JSON.readTree(PROFILE)));
        profiles.replacePreferences(id, new MemberProfileService.Preferences(List.of(), List.of(facilities), List.of()));
        return new AnalysisIdentity.Member(id);
    }

    private static long statements(Statistics statistics) {
        return statistics.getPrepareStatementCount();
    }
}
