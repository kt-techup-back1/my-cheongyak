package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.FinanceEvidenceReader;
import kr.co.mycheongyak.location.application.LocationMvpService;
import kr.co.mycheongyak.location.application.LocationMvpContract;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.member.profile.application.ProfileDraftStorage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class PublicReadConsumerIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }

    @Autowired AnnouncementQueryService announcements;
    @Autowired FinanceEvidenceReader finance;
    @Autowired ProfileAnswerReader profiles;
    @Autowired ProfileDraftStorage profileWrites;
    @Autowired MemberProfileService preferences;
    @Autowired MemberInterestService interests;
    @Autowired MemberNotificationService notifications;
    @Autowired LocationMvpService location;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate fixtures;

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
    }

    /** 달력·대시보드·추천·자격 분석이 쓸 공고 데이터(일정 8건·주택형 3건)가 빠짐없이 읽히는지 확인합니다. */
    @Test
    void publicReadsComposeCalendarDashboardRecommendationAndEligibilityInputs() {
        var jdbc = fixtures;
        long member = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        var answers = new JsonMapper().readTree("""
                {"birthDate":"1990-01-01","maritalStatus":"SINGLE"}
                """);
        transaction.executeWithoutResult(status -> profileWrites.insert(member, answers, OffsetDateTime.now()));
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, 1024, 'INTERESTED', true, now())
                """, member);
        jdbc.update("""
                insert into member_preference (member_id, updated_at) values (?, now())
                """, member);
        jdbc.update("insert into member_preferred_region (member_id, region) values (?, 'SEOUL')", member);

        var bookmarks = interests.findBookmarkedAnnouncementIds(member);
        var candidates = announcements.findActiveCandidatesByIds(bookmarks);
        assertThat(candidates).singleElement().satisfies(candidate -> {
            assertThat(candidate.announcementId()).isEqualTo(1024L);
            assertThat(candidate.schedules()).hasSize(8);
            assertThat(candidate.models()).hasSize(3);
            assertThat(candidate.officialUrl()).startsWith("https://");
            assertThat(candidate.region()).isIn(preferences.readPreferences(member).preferredRegions());
        });
        assertThat(announcements.findOfficialSchedules(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 24)))
                .isNotEmpty().allSatisfy(row -> {
                    assertThat(row.announcementId()).isIn(bookmarks);
                    assertThat(row.title()).contains("문래");
                });
        assertThat(notifications.countUnreadNewMatches(member)).isZero();
        assertThat(profiles.findMemberAnswers(member).orElseThrow().applicant().birthDate())
                .isEqualTo(LocalDate.of(1990, 1, 1));
        assertThat(announcements.requireEligibilitySource(1024, 2050, 3101L).housingType())
                .isEqualTo(AnnouncementImportService.HousingType.PRIVATE_APT);
        // 8개 유형 분석(#192)은 단건 분석 데이터에서 공고의 실제 주택 유형을 받습니다.
        jdbc.update("update announcement set housing_type = 'HAPPY_RENTAL' where id = 1024");
        try {
            assertThat(announcements.requireEligibilitySource(1024, 2050, 3101L).housingType())
                    .isEqualTo(AnnouncementImportService.HousingType.HAPPY_RENTAL);
            // 확인하지 못한 주택 유형은 다른 값으로 바꾸지 않고 UNKNOWN으로 전달합니다.
            jdbc.update("update announcement set housing_type = 'UNKNOWN' where id = 1024");
            assertThat(announcements.requireEligibilitySource(1024, 2050, 3101L).housingType())
                    .isEqualTo(AnnouncementImportService.HousingType.UNKNOWN);
        } finally {
            jdbc.update("update announcement set housing_type = 'PRIVATE_APT' where id = 1024");
        }
        assertThatThrownBy(() -> announcements.requireEligibilitySource(1024, 2050, 9999L))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(404));
    }

    /** 지도에는 확인된 좌표만, 납부 금액에는 현재 개정의 회차만 나오는지 확인합니다. */
    @Test
    void mapAndFinanceUseVerifiedCoordinatesAndCurrentInstallments() {
        fixtures.update("""
                update notice_complex set latitude = 37.51, longitude = 126.90,
                    coordinate_source = 'FIXTURE', coordinate_verified_at = now() where id = 1101
                """);
        assertThat(announcements.findVerifiedComplexLocations(new BigDecimal("126"), new BigDecimal("37"),
                new BigDecimal("127"), new BigDecimal("38"))).singleElement()
                .satisfies(row -> assertThat(row.complexId()).isEqualTo(1101L));
        assertThat(location.findCandidates(LocationMvpContract.FacilityCategory.PARK, new BigDecimal("37"),
                new BigDecimal("38"), new BigDecimal("126"), new BigDecimal("127"))).isEmpty();

        fixtures.update("""
                insert into housing_model_payment_schedule (
                    announcement_id, housing_model_id, announcement_revision, installment_order, stage,
                    amount_won, amount_status, due_date_status, data_origin
                ) values (1024, 3101, 1, 1, 'CONTRACT', 100000, 'CONFIRMED', 'UNKNOWN', 'MANUAL_CURATED')
                """);
        try {
            assertThat(finance.read(1024, 3101).installments()).singleElement()
                    .satisfies(row -> assertThat(row.installment().amountWon()).isEqualTo(100000L));
            fixtures.update("update announcement set revision = 2 where id = 1024");
            assertThat(finance.read(1024, 3101).installments()).isEqualTo(List.of());
        } finally {
            fixtures.update("update announcement set revision = 1 where id = 1024");
        }
    }
}
