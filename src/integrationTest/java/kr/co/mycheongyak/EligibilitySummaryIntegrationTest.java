package kr.co.mycheongyak;

import jakarta.persistence.EntityManagerFactory;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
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
import tools.jackson.dataformat.yaml.YAMLMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class EligibilitySummaryIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        FirstIntegrationTest.configure(registry, POSTGRES, true);
    }

    @MockitoSpyBean Clock clock;
    @Autowired MemberEligibilityService eligibility;
    @Autowired AnnouncementQueryService announcements;
    @Autowired ProfileAnswerReader profiles;

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
    }

    private void atSeoulTime(String instant) {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse(instant), seoul)).when(clock).withZone(seoul);
    }

    @Test
    void batchOnlyExecutesProfileQueries(@Autowired JdbcTemplate jdbc, @Autowired EntityManagerFactory entities) {
        var member = generalSupplyApplicant(jdbc);
        var candidates = announcements.findActiveCandidatesByIds(List.of(1024L));
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long start = statistics.getPrepareStatementCount();
            assertThat(profiles.findMemberAnswers(member.memberId())).isPresent();
            long profileQueries = statistics.getPrepareStatementCount() - start;
            assertThat(profileQueries).isPositive();

            start = statistics.getPrepareStatementCount();
            var results = eligibility.analyzeNotices(member, candidates);
            assertThat(results.get(1024L)).hasSizeGreaterThan(1);
            assertThat(statistics.getPrepareStatementCount() - start).isEqualTo(profileQueries);
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void batchMatchesIndividualSupplyAcrossModelsAndReferenceDates(@Autowired JdbcTemplate jdbc) {
        var member = generalSupplyApplicant(jdbc);
        var candidates = announcements.findActiveCandidatesByIds(List.of(1024L, Long.MAX_VALUE));
        for (var instant : List.of("2026-11-12T15:00:00Z", "2026-11-12T14:59:59Z")) {
            atSeoulTime(instant);
            var results = eligibility.analyzeNotices(member, candidates);
            assertThat(results).containsOnlyKeys(1024L);
            var general = results.get(1024L).stream().filter(row -> row.supplyId() == 2050L
                    && row.applicant() == SupplyEligibilityResult.Applicant.SELF).toList();
            assertThat(general).hasSize(3);
            assertThat(general).extracting(SupplyEligibilityResult::housingModelId).doesNotHaveDuplicates();
            for (var row : general) {
                var single = eligibility.analyzeSupply(member, 1024, 2050, row.housingModelId());
                assertThat(row.status()).isEqualTo(single.status());
                assertThat(row.reason()).isEqualTo(single.reason());
                assertThat(row.referenceDate()).isEqualTo(single.referenceDate());
                assertThat(row.evaluationBasis()).isEqualTo(single.evaluationBasis());
                assertThat(row.deferralCauses()).isEqualTo(single.deferralCauses());
                assertThat(row.assumedCurrentStateGroups()).isEqualTo(single.assumedCurrentStateGroups());
                assertThat(row.checks()).isNotEmpty().usingRecursiveComparison()
                        .ignoringFieldsMatchingRegexes(".*evidenceUrl").isEqualTo(single.checks());
            }
        }
    }

    @Test
    void missingProfileKeepsIndividualDecisionAndMissingNoticeIsAbsent() {
        atSeoulTime("2026-11-12T15:00:00Z");
        var member = new AnalysisIdentity.Member(Long.MAX_VALUE);
        var candidates = announcements.findActiveCandidatesByIds(List.of(1024L, Long.MAX_VALUE));
        var results = eligibility.analyzeNotices(member, candidates);
        assertThat(results).containsOnlyKeys(1024L);
        var single = eligibility.analyzeSupply(member, 1024, 2050, 3101L);
        assertThat(results.get(1024L))
                .filteredOn(row -> row.supplyId() == 2050L && Long.valueOf(3101).equals(row.housingModelId()))
                .singleElement().satisfies(row -> {
                    assertThat(row.status()).isEqualTo("NEEDS_REVIEW");
                    assertThat(row.reason()).isEqualTo(single.reason());
                    assertThat(row.deferralCauses()).isEqualTo(single.deferralCauses());
                });
    }

    @Test
    void countsFutureNoticeOnceWithoutAddingConfirmedCandidates(@Autowired JdbcTemplate jdbc) {
        // Given: 문래 공고일 전날 한국 시각 23:59:59, 활성 본청약 한 건에 여러 공급이 있다.
        atSeoulTime("2026-11-12T14:59:59Z"); // 2026-11-12 23:59:59 KST, approved summary sample input
        var member = insertMember(jdbc);
        assertThat(profiles.findMemberAnswers(member.memberId())).isPresent();
        assertThat(announcements.findActiveCandidates(0, 10)).singleElement().satisfies(candidate -> {
            assertThat(candidate.announcementId()).isEqualTo(1024L);
            assertThat(candidate.noticeDate()).isEqualTo(LocalDate.of(2026, 11, 13));
            assertThat(candidate.supplies()).hasSizeGreaterThan(1);
            assertThat(candidate.eligibilitySources()).contains(announcements.requireEligibilitySource(1024, 2050, 3101L));
        });

        // When: 실제 회원 프로필과 활성 공고로 모집 유형별 자격을 요약한다.
        var summary = eligibility.summarize(member);

        // Then: 06-1 미래 기준일 규칙에 따라 공급 수와 무관하게 검토 필요 공고 한 건으로 집계한다.
        assertThat(summary.groups()).filteredOn(group -> group.type() == AnalysisGroupType.MAIN)
                .singleElement().satisfies(main -> {
                    assertThat(main.total()).isEqualTo(1);
                    assertThat(main.met()).isZero();
                    assertThat(main.needsReview()).isEqualTo(1);
                    assertThat(main.notMet()).isZero();
                });
        assertThat(summary.groups()).allSatisfy(group -> assertThat(group.met()).isZero());
    }

    @Test
    void countsEligibleGeneralSupplyOnceAcrossModels(@Autowired JdbcTemplate jdbc) {
        // Given: 공고일에 필수 요건을 충족하고 부적격 당첨 취소 이력이 없는 회원이다.
        var member = generalSupplyApplicant(jdbc);

        // When
        var summary = summarizeGeneralSupply(jdbc, member);

        // Then: 세 주택형이 모두 충족돼도 본청약 공고는 한 번만 집계한다.
        assertThat(summary.groups()).filteredOn(group -> group.type() == AnalysisGroupType.MAIN)
                .singleElement().satisfies(main -> {
                    assertThat(main.total()).isOne();
                    assertThat(main.met()).isOne();
                    assertThat(main.needsReview()).isZero();
                    assertThat(main.notMet()).isZero();
                });
    }

    @Test
    void countsIneligibleGeneralSupplyOnceAcrossModels(@Autowired JdbcTemplate jdbc) {
        // Given: 공고일 당일까지 재당첨 제한이 적용되어 모든 주택형에서 신청이 불가능하다.
        var member = generalSupplyApplicant(jdbc);
        jdbc.update("update member_profile set has_winning_history=true where member_id=?", member.memberId());
        jdbc.update("""
                insert into member_winning_record (member_id, owner_role, won_on, supply_category,
                    special_supply_exemption_type, rewinning_restriction_until)
                values (?, 'APPLICANT', '2020-11-13', 'GENERAL_LOTTERY', 'NONE', '2026-11-13')
                """, member.memberId());

        // When
        var summary = summarizeGeneralSupply(jdbc, member);

        // Then
        assertThat(summary.groups()).filteredOn(group -> group.type() == AnalysisGroupType.MAIN)
                .singleElement().satisfies(main -> {
                    assertThat(main.total()).isOne();
                    assertThat(main.met()).isZero();
                    assertThat(main.needsReview()).isZero();
                    assertThat(main.notMet()).isOne();
                });
    }

    @Test
    void appliesDisqualifiedWinSavedThroughProfilePut(@Autowired JdbcTemplate jdbc,
                                                     @LocalServerPort int port) throws Exception {
        // Given: 문래 공고일 기준으로 일반공급 요건을 갖춘 회원이 취소 이력을 직접 입력한다.
        atSeoulTime("2026-11-12T15:00:00Z");
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var body = """
                {
                  "clientSchemaVersion": 2,
                  "birthDate": "1990-01-01", "maritalStatus": "SINGLE", "applyingWith": "ALONE",
                  "isHouseholder": true, "householdSize": 1, "childCount": 0,
                  "household": [], "householdMembersComplete": true,
                  "ownsHome": false, "ownedHomePreviously": false, "householdOwnedHomeCount": 0,
                  "ownedHomes": [], "ownedHomesComplete": true, "hasWinningHistory": false,
                  "hasDisqualifiedWinCancellation": true, "disqualifiedWonOn": "2026-11-01",
                  "factConfirmationDates": {
                    "householdConfirmedOn": "2026-11-13", "housingConfirmedOn": "2026-11-13",
                    "subscriptionConfirmedOn": "2026-11-13"
                  },
                  "residence": {
                    "current": {"sidoCode": "11", "sigunguCode": "11560"},
                    "continuousSince": [{"level": "SIDO", "regionCode": "11", "since": "2020-01-01"}],
                    "overseasStayExceeded": "NO"
                  },
                  "subscriptionAccount": {
                    "hasAccount": true, "type": "SUBSCRIPTION_DEPOSIT",
                    "qualifyingJoinedOn": "2020-01-01", "openedOn": "2020-01-01",
                    "depositWon": 3000000, "wasUsedForWinning": false
                  }
                }
                """;

        // When: 프로필 저장 요청이 끝난 뒤 별도 조회로 저장된 답변을 읽는다.
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile"))
                .header("Origin", "http://localhost:8080").header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var applicant = profiles.findMemberAnswers(id).orElseThrow().applicant();

        // Then: 일반 당첨 이력과 별개로 제58조 제한이 적용되어 본청약 한 건이 미충족이다.
        assertThat(applicant.hasWinningHistory()).isFalse();
        assertThat(applicant.hasDisqualifiedWinCancellation()).isTrue();
        assertThat(applicant.disqualifiedWonOn()).isEqualTo(LocalDate.of(2026, 11, 1));
        var summary = summarizeGeneralSupply(jdbc, new AnalysisIdentity.Member(id));
        assertThat(summary.groups()).filteredOn(group -> group.type() == AnalysisGroupType.MAIN)
                .singleElement().satisfies(main -> {
                    assertThat(main.total()).isOne();
                    assertThat(main.met()).isZero();
                    assertThat(main.needsReview()).isZero();
                    assertThat(main.notMet()).isOne();
                });
    }

    private AnalysisIdentity.Member generalSupplyApplicant(JdbcTemplate jdbc) {
        atSeoulTime("2026-11-12T15:00:00Z");
        var member = insertMember(jdbc);
        jdbc.update("""
                update member_profile set household_confirmed_on='2026-11-13', housing_confirmed_on='2026-11-13',
                    subscription_confirmed_on='2026-11-13', has_disqualified_win_cancellation=false where member_id=?
                """, member.memberId());
        return member;
    }

    private AnalysisCounts summarizeGeneralSupply(JdbcTemplate jdbc, AnalysisIdentity.Member member) {
        // 공고 조회는 별도 트랜잭션이므로 특별공급 수량을 일시적으로 0으로 설정하고 직접 복원한다.
        var quantities = jdbc.queryForList("""
                select housing_model_id, supply_id, household_count from housing_model_supply
                where announcement_id=1024 and supply_id<>2050
                """);
        jdbc.update("update housing_model_supply set household_count=0 where announcement_id=1024 and supply_id<>2050");
        try {
            assertThat(announcements.findActiveCandidates(0, 10)).singleElement().satisfies(candidate ->
                    assertThat(candidate.eligibilitySources()).hasSize(3)
                            .allSatisfy(source -> assertThat(source.supplyId()).isEqualTo(2050L)));
            return eligibility.summarize(member);
        } finally {
            for (var row : quantities) {
                jdbc.update("""
                        update housing_model_supply set household_count=?
                        where announcement_id=1024 and housing_model_id=? and supply_id=?
                        """, row.get("household_count"), row.get("housing_model_id"), row.get("supply_id"));
            }
        }
    }

    @Test
    void excludesNoticeAfterLastReceiptDay(@Autowired JdbcTemplate jdbc) {
        var member = insertMember(jdbc);
        atSeoulTime("2026-11-26T14:59:59Z");
        assertThat(eligibility.summarize(member).groups()).filteredOn(group -> group.type() == AnalysisGroupType.MAIN)
                .singleElement().satisfies(group -> assertThat(group.total()).isOne());

        atSeoulTime("2026-11-26T15:00:00Z");
        assertThat(eligibility.summarize(member).groups()).hasSize(3)
                .allSatisfy(group -> assertThat(group.total()).isZero());
    }

    @Test
    void returnsSummaryForAuthenticatedMember(@Autowired JdbcTemplate jdbc, @LocalServerPort int port) throws Exception {
        atSeoulTime("2026-11-12T14:59:59Z");
        var member = insertMember(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, member.memberId(), "USER");
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/eligibility/summary"))
                .header("Origin", "http://localhost:8080").header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var mapper = new JsonMapper();
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        var expected = mapper.writeValueAsString(eligibility.summarize(member));
        var actual = mapper.readTree(response.body());
        assertThat(actual).isEqualTo(mapper.readTree(expected));
        assertApprovedExample(actual);
    }

    @Test
    void keepsIncompleteGuestDraftUnderReview(@Autowired GuestAnswersValidator validator) {
        atSeoulTime("2026-11-12T15:00:00Z");
        var guest = new AnalysisIdentity.Guest(validator.validate(new JsonMapper().readTree("{}")));

        var summary = eligibility.summarize(guest);

        assertThat(summary.groups()).filteredOn(group -> group.type() == AnalysisGroupType.MAIN)
                .singleElement().satisfies(main -> {
                    assertThat(main.needsReview()).isOne();
                    assertThat(main.met()).isZero();
                });
    }

    @Test
    void rejectsMissingMemberAndGuestCredentials(@LocalServerPort int port) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/eligibility/summary"))
                .header("Origin", "http://localhost:8080").POST(HttpRequest.BodyPublishers.noBody()).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(401);
    }

    private static AnalysisIdentity.Member insertMember(JdbcTemplate jdbc) {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, current_sido_code, continuous_sido_code, continuous_sido_since,
                    overseas_stay_exceeded, account_has_account, account_type, account_qualifying_joined_on,
                    account_opened_on, account_deposit_won, account_was_used_for_winning, has_winning_history,
                    household_size, child_count, unborn_child_count)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        '2026-11-12', '2026-11-12', '2026-11-12', '11', '11', '2020-01-01', 'NO', true,
                        'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000, false, false, 1, 0, 0)
                """, id);
        return new AnalysisIdentity.Member(id);
    }

    private void assertApprovedExample(tools.jackson.databind.JsonNode actual) throws Exception {
        var resource = new ClassPathResource("contracts/openapi.yaml");
        tools.jackson.databind.JsonNode yaml;
        try (var input = resource.getInputStream()) {
            yaml = new YAMLMapper().readTree(input);
        }
        var pointer = "/paths/~1eligibility~1summary/post/responses/200/content/application~1json/example";
        var approved = yaml.at(pointer);
        var mapper = new JsonMapper();
        var jsonApproved = mapper.readTree(mapper.writeValueAsString(approved));
        assertThat(actual).isEqualTo(jsonApproved);
    }
}
