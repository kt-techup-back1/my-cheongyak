package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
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

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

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
        new JdbcTemplate(dataSource).update("update announcement set housing_type = 'PRIVATE_APT' where id = 1024");
    }

    private void atSeoulTime(String instant) {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse(instant), seoul)).when(clock).withZone(seoul);
    }

    @Test
    void countsFutureNoticeOnceWithoutAddingConfirmedCandidates(@Autowired JdbcTemplate jdbc) {
        // Given: 문래 공고일 전날 한국 시각 23:59:59, 활성 본청약 한 건에 여러 공급이 있다.
        atSeoulTime("2026-11-12T14:59:59Z");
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
        assertThat(mapper.readTree(response.body())).isEqualTo(mapper.readTree(expected));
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
}
