package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.EligibilityResult;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

// 테스트 전체가 한 IP로 300회 넘게 요청해 전체 한도(분당 300회)에 걸립니다(#391). 요청 제한은 검사 대상이 아니라 이 값만 높입니다.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "my-cheongyak.rate-limit.policies.global.requests=1000")
@ActiveProfiles("test")
@Testcontainers
class HouseholdEligibilityIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String GENERAL = "1024/supplies/2050/eligibility";
    private static final String BEFORE_NOTICE = "2026-11-12T14:59:59Z";
    private static final String NOTICE_MIDNIGHT = "2026-11-12T15:00:00Z";

    @MockitoSpyBean
    Clock clock;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        FirstIntegrationTest.configure(properties, POSTGRES, true);
    }

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
    }

    @LocalServerPort
    int port;

    @Test
    void sameNonHeadRanksSecondOnlyInRegulatedGeneralSupply(@Autowired JdbcTemplate jdbc) throws Exception {
        var profile = generalProfile("2026-11-13").put("isHouseholder", false);
        String token = saveGeneralProfile(jdbc, profile);
        String regulatedPath = generalSupplyPath(jdbc, 33101, "Y");
        String unregulatedPath = generalSupplyPath(jdbc, 33102, "N");

        var regulated = MemberEligibilityResponseContract.success(post(token, regulatedPath, ORIGIN));
        var unregulated = MemberEligibilityResponseContract.success(post(token, unregulatedPath, ORIGIN));

        for (var result : java.util.List.of(regulated, unregulated)) {
            assertThat(result.required("applicant").asString()).isEqualTo("SELF");
            assertThat(result.required("noticeRuleSetKey").isNull()).isTrue();
            assertThat(status(result, "SUBSCRIPTION_ACCOUNT_PERIOD")).isEqualTo("MET");
            assertThat(status(result, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
            assertThat(status(result, "DISQUALIFIED_WIN")).isEqualTo("MET");
        }
        assertThat(status(regulated, "HOUSEHOLDER")).isEqualTo("NOT_MET");
        assertThat(status(regulated, "HOUSEHOLD_UNDER_TWO_HOMES")).isEqualTo("MET");
        assertThat(status(regulated, "NO_RECENT_WIN")).isEqualTo("MET");
        assertThat(regulated.required("rankGroup").asString()).isEqualTo("SECOND");
        assertThat(unregulated.required("rankGroup").asString()).isEqualTo("FIRST");
        for (var check : unregulated.required("checks")) {
            assertThat(check.required("conditionCode").asString())
                    .isNotIn("HOUSEHOLDER", "HOUSEHOLD_UNDER_TWO_HOMES", "NO_RECENT_WIN");
        }
    }

    // 문래와 같은 공고일·면적을 쓰되 별도 지문으로 공고별 규칙이 선택되지 않게 한다.
    private static String generalSupplyPath(JdbcTemplate jdbc, long notice, String overheated) {
        String key = "rank-" + notice;
        long complex = notice + 10;
        long supply = notice + 20;
        long model = notice + 30;
        jdbc.update("""
                insert into announcement (id, source, house_manage_no, notice_no, title, region, notice_date,
                    official_url, source_status, revision, notice_fingerprint, updated_at, last_seen_at,
                    housing_classification, housing_type, speculative_overheated, adjustment_area)
                select ?, source, ?, ?, '일반공급 순위 테스트', region, notice_date, official_url, source_status,
                    1, ?, now(), now(), housing_classification, housing_type, ?, 'N'
                from announcement where id = 1024
                """, notice, key, key, "fixture:" + key, overheated);
        jdbc.update("""
                insert into notice_complex (id, announcement_id, complex_key, association_status, name, address)
                select ?, ?, ?, association_status, name, address from notice_complex where announcement_id = 1024
                """, complex, notice, key);
        jdbc.update("insert into announcement_supply (id, announcement_id, type) values (?, ?, 'GENERAL')", supply, notice);
        jdbc.update("""
                insert into housing_model (id, announcement_id, notice_complex_id, model_key, model_no, name,
                    exclusive_area_m2, top_price_won, special_household_total, source_supply_counts)
                select ?, ?, ?, model_key, model_no, name, exclusive_area_m2, top_price_won,
                    special_household_total, source_supply_counts from housing_model where id = 3101
                """, model, notice, complex);
        jdbc.update("""
                insert into housing_model_supply (announcement_id, housing_model_id, supply_id, household_count, status)
                values (?, ?, ?, 51, 'CONFIRMED')
                """, notice, model, supply);
        return notice + "/supplies/" + supply + "/eligibility?housingModelId=" + model;
    }

    @Test
    void incompleteApplicantProfileCanAnalyzeAllSpecialSupplies(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        profileRequest(token, "{\"revision\":null,\"maritalStatus\":\"SINGLE\",\"applyingWith\":\"ALONE\"}", 200);

        for (long supplyId = 2052; supplyId <= 2056; supplyId++) {
            var result = analysisResponse(token, supplyId, "");
            assertThat(result.path("status").asString()).isEqualTo("NEEDS_REVIEW");
        }
    }

    @Test
    void familyOwnerBlocksConfirmedHomelessCondition(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, owns_home,
                    owned_home_previously, household_members_complete, household_owned_home_count, owned_homes_complete,
                    household_confirmed_on, housing_confirmed_on, household_size)
                values (?, 0, now(), 'SINGLE', false, false, true, 1, true, '2026-11-13', '2026-11-13', 2)
                """, id);
        long parent = jdbc.queryForObject("""
                insert into member_household_member (member_id, member_key, sort_order, relationship, birth_date,
                    owns_home, owns_home_previously, joined_household_on, same_resident_register, registered_with, actually_residing_together, is_unmarried)
                values (?, 'parent', 0, 'LINEAL_ASCENDANT', '1966-11-14', true, false, '2020-01-01', true, 'APPLICANT', true, true)
                returning id
                """, Long.class, id);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, household_member_id,
                    asset_kind, housing_kind, exclusive_area_m2, acquisition_reason, acquired_on)
                values (?, 'parent-home', 0, 'HOUSEHOLD_MEMBER', ?, 'HOUSE', 'APARTMENT', 90, 'PURCHASE', '2020-01-01')
                """, id, parent);

        assertThat(status(token)).isEqualTo("NOT_MET");
        jdbc.update("update member_profile set household_members_complete=false where member_id=?", id);
        assertThat(status(token)).isEqualTo("NOT_ANSWERED");
        jdbc.update("update member_profile set household_members_complete=true where member_id=?", id);
        jdbc.update("update member_household_member set birth_date='1966-11-13' where id=?", parent);
        assertThat(status(token)).isEqualTo("MET");
    }

    @Test
    void sameFamilyIsEvaluatedAgainstEachSupply(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, owns_home, is_householder,
                    owned_home_previously, household_members_complete, household_owned_home_count, owned_homes_complete,
                    household_confirmed_on, housing_confirmed_on, household_size, child_count)
                values (?, 0, now(), 'SINGLE', false, true, false, true, 1, true, '2026-11-13', '2026-11-13', 4, 2)
                """, id);
        jdbc.update("""
                insert into member_household_member (member_id, member_key, sort_order, relationship, birth_date,
                    owns_home, owns_home_previously, joined_household_on, same_resident_register, registered_with,
                    actually_residing_together, is_unmarried, spouse_owns_home, is_adopted)
                values (?, 'parent', 0, 'LINEAL_ASCENDANT', '1961-11-13', true, false, '2023-11-13',
                        true, 'APPLICANT', true, true, false, null),
                       (?, 'older', 1, 'LINEAL_DESCENDANT', '2007-11-14', false, false, '2010-01-01',
                        true, 'APPLICANT', true, true, null, false),
                       (?, 'younger', 2, 'LINEAL_DESCENDANT', '2024-11-13', false, false, '2024-11-13',
                        true, 'APPLICANT', true, true, null, false)
                """, id, id, id);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, household_member_id,
                    asset_kind, housing_kind, exclusive_area_m2, acquisition_reason, acquired_on)
                select member_id, 'home', 0, 'HOUSEHOLD_MEMBER', id, 'HOUSE', 'APARTMENT', 90, 'PURCHASE', '2020-01-01'
                from member_household_member where member_id=? and member_key='parent'
                """, id);

        var elder = analyze(token, 2054, "", "NOT_MET");
        assertThat(status(elder, "SP-ELDER")).isEqualTo("MET");
        assertThat(status(elder, "HOUSEHOLDER")).isEqualTo("MET");
        assertThat(status(elder, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");

        var multiple = analyze(token, 2052);
        assertThat(status(multiple, "SP-MULTI")).isEqualTo("MET");
        assertThat(status(multiple, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
        assertThat(multiple.path("checks").size()).isEqualTo(11);
        assertThat(status(multiple, "SUBSCRIPTION_ACCOUNT_AVAILABLE")).isEqualTo("NOT_ANSWERED");
        assertThat(status(multiple, "SUBSCRIPTION_ACCOUNT_PERIOD")).isEqualTo("NOT_ANSWERED");

        var newborn = analyze(token, 2056);
        assertThat(status(newborn, "SP-NEW")).isEqualTo("MET");
        assertThat(status(newborn, "HOUSEHOLDER")).isEqualTo("MET");
        assertThat(status(newborn, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
        assertThat(newborn.path("noticeRuleSetKey").asString()).contains("NEWBORN");
    }

    @Test
    void separatedApplicantsUseTheirOwnAccountsAndShareLegalOwnership(@Autowired JdbcTemplate jdbc,
                                                                       @Autowired MemberEligibilityService service) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, current_sido_code, continuous_sido_code, continuous_sido_since,
                    overseas_stay_exceeded, account_has_account, account_type, account_qualifying_joined_on,
                    account_opened_on, account_deposit_won)
                values (?, 0, now(), 'MARRIED', 'ALONE', '1990-01-01', true, false, false, true, 1, true,
                        '2026-11-13', '2026-11-13', '2026-11-13', '11', '11', '2020-01-01', 'NO', true,
                        'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000)
                """, id);
        jdbc.update("""
                insert into member_profile_spouse (member_id, married_on, same_resident_register_as_applicant,
                    birth_date, is_householder, owns_home, owned_home_previously, current_sido_code,
                    continuous_sido_code, continuous_sido_since, overseas_stay_exceeded, account_has_account,
                    account_type, account_qualifying_joined_on, account_opened_on, account_deposit_won)
                values (?, '2020-01-01', false, '1991-01-01', false, true, false, '11', '11', '2026-01-01',
                        'NO', true, 'HOUSING_SUBSCRIPTION_SAVINGS', '2026-01-01', '2026-01-01', 2999999)
                """, id);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, asset_kind, housing_kind,
                    exclusive_area_m2, acquisition_reason, acquired_on)
                values (?, 'partner-home', 0, 'SPOUSE', 'HOUSE', 'APARTMENT', 90, 'PURCHASE', '2023-01-01')
                """, id);

        var results = service.analyzeByApplicant(new AnalysisIdentity.Member(id), 1024, 2050, 3101L);
        var self = results.get(ApplicantRole.SELF);
        var spouse = results.get(ApplicantRole.SPOUSE);
        for (String code : java.util.List.of("HOUSEHOLDER", "SUBSCRIPTION_ACCOUNT_PERIOD", "SUBSCRIPTION_ACCOUNT_AMOUNT")) {
            assertThat(status(self, code)).as(code).isEqualTo("MET");
            assertThat(status(spouse, code)).as(code).isEqualTo("NOT_MET");
        }
        assertThat(status(self, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(status(spouse, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(self.priorityGroup()).isEqualTo("LOCAL");
        assertThat(spouse.priorityGroup()).isEqualTo("METROPOLITAN_OTHER");

        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var defaultResult = analyze(token, 2050);
        var explicitSelf = analyze(token, 2050, "&applicant=SELF");
        var partner = analyze(token, 2050, "&applicant=SPOUSE");
        assertThat(defaultResult).isEqualTo(explicitSelf);
        assertThat(defaultResult.path("applicant").asString()).isEqualTo("SELF");
        assertThat(partner.path("applicant").asString()).isEqualTo("SPOUSE");
        assertThat(status(explicitSelf, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
        assertThat(status(partner, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
        assertThat(analyze(token, 2050)).isEqualTo(explicitSelf);

        jdbc.update("""
                insert into member_household_member (member_id, member_key, sort_order, relationship, birth_date,
                    owns_home, owns_home_previously, joined_household_on, same_resident_register, registered_with,
                    actually_residing_together, is_unmarried, spouse_owns_home)
                values (?, 'relative', 0, 'SPOUSE_LINEAL_ASCENDANT', '1955-01-01', false, false, '2020-01-01',
                        false, 'SPOUSE', true, true, false)
                """, id);
        var selfNewlywed = analyze(token, 2053, "&applicant=SELF", "NOT_MET");
        assertThat(status(selfNewlywed, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(selfNewlywed.required("reason").asString()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
        var spouseNewlywed = analyze(token, 2053, "&applicant=SPOUSE", "NOT_MET");
        assertThat(status(selfNewlywed, "SP-MARRY")).isEqualTo("MET");
        assertThat(status(spouseNewlywed, "SP-MARRY")).isEqualTo("MET");
        assertThat(status(spouseNewlywed, "SUBSCRIPTION_ACCOUNT_PERIOD")).isEqualTo("MET");
        assertThat(status(selfNewlywed, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
        assertThat(status(spouseNewlywed, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");

        var selfElder = analyze(token, 2054, "&applicant=SELF", "NOT_MET");
        var spouseElder = analyze(token, 2054, "&applicant=SPOUSE", "NOT_MET");
        assertThat(status(spouseElder, "SUBSCRIPTION_ACCOUNT_PERIOD")).isEqualTo("NOT_MET");
        assertThat(status(spouseElder, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
        assertThat(status(selfElder, "SP-ELDER")).isEqualTo("NOT_MET");
        assertThat(status(spouseElder, "SP-ELDER")).isEqualTo("UNKNOWN");
        assertThat(status(spouseElder, "HOUSEHOLDER")).isEqualTo("NOT_MET");
    }

    @Test
    void firstPurchaseUsesApplicantsTaxAndOnlyPartnersPremaritalException(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    income_asset_confirmed_on, paid_income_tax_for_five_years, has_winning_history)
                values (?, 0, now(), 'MARRIED', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        '2026-11-13', '2026-11-13', '2026-11-13', true, false)
                """, id);
        jdbc.update("""
                insert into member_profile_spouse (member_id, married_on, same_resident_register_as_applicant,
                    birth_date, is_householder, owns_home, owned_home_previously, disposed_home_on,
                    paid_income_tax_for_five_years, has_winning_history)
                values (?, '2023-11-13', false, '1991-01-01', true, false, true, '2023-11-12', false, false)
                """, id);

        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var self = analyze(token, 2055);
        assertThat(status(self, "SP-FIRST")).isEqualTo("MET");
        assertThat(status(self, "FIRST_INCOME_TAX")).isEqualTo("MET");
        var spouse = analyze(token, 2055, "&applicant=SPOUSE", "NOT_MET");
        assertThat(status(spouse, "SP-FIRST")).isEqualTo("NOT_MET");
        assertThat(status(spouse, "FIRST_INCOME_TAX")).isEqualTo("NOT_MET");

        jdbc.update("update member_profile_spouse set disposed_home_on=married_on where member_id=?", id);
        var onWedding = analyze(token, 2055, "", "NOT_MET");
        assertThat(status(onWedding, "SP-FIRST")).isEqualTo("NOT_MET");
        assertThat(status(onWedding, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
    }

    @Test
    void newlywedAssetCeilingIsSharedByBothApplicants(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    household_size, monthly_household_income_won, dual_income, real_estate_assets_won,
                    income_reference_year, asset_reference_year, income_asset_confirmed_on)
                values (?, 0, now(), 'MARRIED', 'ALONE', 2, 10622606, false, 331000000, 2025, 2026, '2026-11-13')
                """, id);
        jdbc.update("insert into member_profile_spouse (member_id, married_on) values (?, '2023-11-13')", id);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        for (String role : java.util.List.of("SELF", "SPOUSE")) {
            assertThat(status(analyze(token, 2053, "&applicant=" + role), "INCOME_OR_REAL_ESTATE")).isEqualTo("MET");
        }
        jdbc.update("update member_profile set real_estate_assets_won=331000001 where member_id=?", id);
        var failed = analyze(token, 2053, "", "NOT_MET");
        assertThat(status(failed, "INCOME_OR_REAL_ESTATE")).isEqualTo("NOT_MET");
        assertThat(failed.path("reason").asString()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    void specialSupplyChecksWinningRecordEndAndCategoryIndependently(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    household_members_complete, household_confirmed_on, has_winning_history, is_householder)
                values (?, 0, now(), 'SINGLE', 'ALONE', true, '2026-11-13', true, true)
                """, id);
        jdbc.update("""
                insert into member_winning_record (member_id, owner_role, won_on, supply_category,
                    special_supply_exemption_type, rewinning_restriction_until)
                values (?, 'APPLICANT', '2020-11-13', 'GENERAL_LOTTERY', 'NONE', '2026-11-13')
                """, id);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var general = analyze(token, 2050, "", "NOT_MET");
        assertThat(status(general, "REWINNING_RESTRICTION")).isEqualTo("NOT_MET");
        assertThat(general.path("reason").asString()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
        assertThat(general.path("deferralCauses").size()).isZero();
        var active = analyze(token, 2055, "", "NOT_MET");
        assertThat(status(active, "REWINNING_RESTRICTION")).isEqualTo("NOT_MET");
        assertThat(status(active, "SPECIAL_SUPPLY_ONCE")).isEqualTo("MET");
        jdbc.update("update member_winning_record set rewinning_restriction_until='2026-11-12' where member_id=?", id);
        var generalExpired = analyze(token, 2050);
        assertThat(status(generalExpired, "REWINNING_RESTRICTION")).isEqualTo("MET");
        assertThat(status(generalExpired, "DISQUALIFIED_WIN")).isEqualTo("NOT_ANSWERED");
        assertThat(generalExpired.path("reason").asString()).isEqualTo("MORE_INPUT_REQUIRED");
        var expired = analyze(token, 2055);
        assertThat(status(expired, "REWINNING_RESTRICTION")).isEqualTo("MET");
        assertThat(status(expired, "DISQUALIFIED_WIN")).isEqualTo("NOT_ANSWERED");
        jdbc.update("update member_winning_record set supply_category='SP_MULTI' where member_id=?", id);
        var prior = analyze(token, 2055, "", "NOT_MET");
        assertThat(status(prior, "SPECIAL_SUPPLY_ONCE")).isEqualTo("NOT_MET");
    }

    @Test
    void generalRankAndPriorityFollowApplicantWithoutChangingDefault(@Autowired JdbcTemplate jdbc) throws Exception {
        String token = confirmedCoupleToken(jdbc);
        var implicit = analyze(token, 2050, "", "MET");
        var spouse = analyze(token, 2050, "&applicant=SPOUSE", "MET");
        var self = analyze(token, 2050, "&applicant=SELF", "MET");

        assertThat(self).isEqualTo(implicit);
        for (var result : java.util.List.of(self, spouse)) {
            assertThat(status(result, "SUBSCRIPTION_ACCOUNT_AVAILABLE")).isEqualTo("MET");
            assertThat(status(result, "REWINNING_RESTRICTION")).isEqualTo("MET");
        }
        assertFinal(self, "SELF", "ALL_REQUIRED_CONDITIONS_MET", "FIRST", "LOCAL");
        assertFinal(spouse, "SPOUSE", "ALL_REQUIRED_CONDITIONS_MET", "SECOND", "METROPOLITAN_OTHER");
        assertThat(self.required("receiptRouteScheduleIds").toString()).isEqualTo("[\"4103\"]");
        assertThat(spouse.required("receiptRouteScheduleIds").toString()).isEqualTo("[\"4106\"]");
        assertThat(status(self, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
        assertThat(status(spouse, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
        assertThat(status(self, "DISQUALIFIED_WIN")).isEqualTo("MET");
        assertThat(status(spouse, "DISQUALIFIED_WIN")).isEqualTo("MET");
    }

    @Test
    void newlywedDepositFailureOnlyBlocksSpouse(@Autowired JdbcTemplate jdbc) throws Exception {
        String token = coupleToken(jdbc);
        var spouse = analyze(token, 2053, "&applicant=SPOUSE", "NOT_MET");
        var self = analyze(token, 2053, "&applicant=SELF");

        assertFinal(spouse, "SPOUSE", "REQUIRED_CONDITION_NOT_MET", "UNKNOWN", "UNKNOWN");
        assertFinal(self, "SELF", "MORE_INPUT_REQUIRED", "UNKNOWN", "UNKNOWN", "USER_INPUT_MISSING");
        for (var result : java.util.List.of(self, spouse)) {
            assertThat(status(result, "SP-MARRY")).isEqualTo("MET");
            assertThat(status(result, "INCOME_OR_REAL_ESTATE")).isEqualTo("NOT_ANSWERED");
        }
        assertThat(status(spouse, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
        assertThat(status(self, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
    }

    @Test
    void newbornMissingEvidenceAndIncomeAreRetainedOnlyForDeferredApplicant(@Autowired JdbcTemplate jdbc) throws Exception {
        String token = coupleToken(jdbc);
        var self = analyze(token, 2056, "&applicant=SELF");
        var spouse = analyze(token, 2056, "&applicant=SPOUSE", "NOT_MET");

        assertFinal(self, "SELF", "RULE_NOT_VERIFIED", "UNKNOWN", "UNKNOWN",
                "USER_INPUT_MISSING", "RULE_UNVERIFIED");
        assertFinal(spouse, "SPOUSE", "REQUIRED_CONDITION_NOT_MET", "UNKNOWN", "UNKNOWN");
        assertThat(status(self, "SP-NEW")).isEqualTo("UNKNOWN");
        assertThat(condition(self, "SP-NEW").required("reason").asString())
                .contains("임신진단서").doesNotContain("청약통장", "제53조");
        assertThat(status(self, "INCOME_OR_REAL_ESTATE")).isEqualTo("NOT_ANSWERED");
        assertThat(status(spouse, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
        assertThat(analyze(token, 2056)).isEqualTo(self);
    }

    // 분리 세대의 두 세대주가 같은 가족·소득 정보를 공유하되 예치금과 전입일은 다르다.
    private static String confirmedCoupleToken(JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        jdbc.update("update member_profile set applying_with='SPOUSE', has_disqualified_win_cancellation=false where member_id=?", id);
        jdbc.update("update member_profile_spouse set has_disqualified_win_cancellation=false where member_id=?", id);
        return FirstIntegrationTest.sessionToken(jdbc, id, "USER");
    }

    private static String coupleToken(JdbcTemplate jdbc) throws Exception {
        return FirstIntegrationTest.sessionToken(jdbc, insertCouple(jdbc), "USER");
    }

    private static long insertCouple(JdbcTemplate jdbc) {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, current_sido_code, continuous_sido_code, continuous_sido_since,
                    overseas_stay_exceeded, account_has_account, account_type, account_qualifying_joined_on,
                    account_opened_on, account_deposit_won, account_was_used_for_winning, has_winning_history, unborn_child_count)
                values (?, 0, now(), 'MARRIED', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        '2026-11-13', '2026-11-13', '2026-11-13', '11', '11', '2020-01-01', 'NO', true,
                        'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000, false, false, 1)
                """, id);
        jdbc.update("""
                insert into member_profile_spouse (member_id, married_on, same_resident_register_as_applicant,
                    birth_date, is_householder, owns_home, owned_home_previously, current_sido_code,
                    continuous_sido_code, continuous_sido_since, overseas_stay_exceeded, account_has_account,
                    account_type, account_qualifying_joined_on, account_opened_on, account_deposit_won, account_was_used_for_winning, has_winning_history)
                values (?, '2023-11-13', false, '1991-01-01', true, false, false, '11', '11', '2024-11-14',
                        'NO', true, 'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 2999999, false, false)
                """, id);
        return id;
    }

    // 서울 기준일만 고정하고 JWT와 세션 만료 검증에는 실제 시각을 사용한다.
    private void atSeoulTime(String instant) {
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse(instant), seoul)).when(clock).withZone(seoul);
    }

    private static void assertProjected(JsonNode result) {
        assertThat(result.required("referenceDate").asString()).isEqualTo("2026-11-13");
        assertThat(result.required("evaluationBasis").asString()).isEqualTo("PROJECTED_FUTURE");
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("receiptRouteScheduleIds").toString()).isEqualTo("[]");
    }

    @Test
    void receiptCandidatesAppearForEachApplicantAtSeoulNoticeMidnight(@Autowired JdbcTemplate jdbc) throws Exception {
        var token = confirmedCoupleToken(jdbc);
        atSeoulTime(BEFORE_NOTICE);
        for (var role : ApplicantRole.values()) {
            var future = analyze(token, 2050, "&applicant=" + role);
            assertProjected(future);
            assertFinal(future, role.name(), "FUTURE_REFERENCE_DATE", "UNKNOWN",
                    role == ApplicantRole.SELF ? "LOCAL" : "METROPOLITAN_OTHER", "FUTURE_REFERENCE_DATE");
            assertThat(future.required("assumedCurrentStateGroups").toString()).isEqualTo("[]");
        }

        atSeoulTime(NOTICE_MIDNIGHT);
        var self = analyze(token, 2050, "", "MET");
        var spouse = analyze(token, 2050, "&applicant=SPOUSE", "MET");
        for (var current : java.util.List.of(self, spouse)) {
            assertThat(current.required("evaluationBasis").asString()).isEqualTo("CONFIRMED");
            assertThat(current.required("deferralCauses").toString()).isEqualTo("[]");
        }
        assertThat(self.required("receiptRouteScheduleIds").toString()).isEqualTo("[\"4103\"]");
        assertThat(spouse.required("receiptRouteScheduleIds").toString()).isEqualTo("[\"4106\"]");
    }

    @Test
    void futureNoticeKeepsMissingProfileAndUnsupportedSupplyCauses(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        atSeoulTime(BEFORE_NOTICE);
        var general = analyze(token, 2050);
        assertProjected(general);
        assertFinal(general, "SELF", "MORE_INPUT_REQUIRED", "UNKNOWN", "UNKNOWN",
                "USER_INPUT_MISSING", "FUTURE_REFERENCE_DATE");
        var unsupported = analyze(token, 2051, "&applicant=SPOUSE");
        assertProjected(unsupported);
        assertFinal(unsupported, "SPOUSE", "UNSUPPORTED_SUPPLY", "UNKNOWN", "UNKNOWN",
                "UNSUPPORTED_SUPPLY", "USER_INPUT_MISSING", "FUTURE_REFERENCE_DATE");
    }

    // P01~P04는 저장된 프로필 상태에 따른 회원 분석 응답을 비교한다.
    @Test
    void p01NewSpouseProfileDoesNotReuseFormerSpousesWin(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        atSeoulTime(NOTICE_MIDNIGHT);
        jdbc.update("update member_profile_spouse set has_winning_history = true where member_id = ?", id);
        jdbc.update("""
                insert into member_winning_record (member_id, owner_role, won_on, supply_category,
                    special_supply_exemption_type, rewinning_restriction_until)
                values (?, 'SPOUSE', '2024-11-13', 'GENERAL_LOTTERY', 'NONE', '2027-11-13')
                """, id);
        for (var query : java.util.List.of("", "&applicant=SPOUSE")) {
            var before = analyze(token, 2050, query, "NOT_MET");
            assertThat(status(before, "REWINNING_RESTRICTION")).isEqualTo("NOT_MET");
            assertThat(status(before, "NO_RECENT_WIN")).isEqualTo("NOT_MET");
        }

        jdbc.update("delete from member_winning_record where member_id = ? and owner_role = 'SPOUSE'", id);
        jdbc.update("""
                update member_profile_spouse set married_on = '2026-01-01', birth_date = '1993-01-01',
                    has_winning_history = false where member_id = ?
                """, id);
        for (var query : java.util.List.of("", "&applicant=SPOUSE")) {
            var after = analyze(token, 2050, query);
            assertThat(status(after, "REWINNING_RESTRICTION")).isEqualTo("MET");
            assertThat(status(after, "NO_RECENT_WIN")).isEqualTo("MET");
        }
    }

    @Test
    void p02MarriedAloneKeepsSpousesHomeButSeparatesAccounts(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        atSeoulTime(NOTICE_MIDNIGHT);
        jdbc.update("update member_profile set household_owned_home_count = 1 where member_id = ?", id);
        jdbc.update("update member_profile_spouse set owns_home = true where member_id = ?", id);
        insertProfileHome(jdbc, id, "SPOUSE");

        var self = analyze(token, 2050);
        var spouse = analyze(token, 2050, "&applicant=SPOUSE");
        assertThat(status(self, "APPLICANT_HOMELESS")).isEqualTo("MET");
        assertThat(status(self, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(status(spouse, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(status(self, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
        assertThat(status(spouse, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
    }

    @Test
    void p03DivorceLeavesJointHomePendingUntilSoleOwnershipIsConfirmed(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        atSeoulTime(NOTICE_MIDNIGHT);
        jdbc.update("update member_profile set owns_home = true, household_owned_home_count = 1 where member_id = ?", id);
        jdbc.update("update member_profile_spouse set owns_home = true where member_id = ?", id);
        insertProfileHome(jdbc, id, "JOINT_APPLICANT_SPOUSE");
        assertThat(status(analyze(token, 2050), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");

        // 배우자가 없을 때의 보류와 구분하기 위해 재확인 플래그만 먼저 바꾼다.
        jdbc.update("update member_owned_home set ownership_needs_reconfirmation = true where member_id = ?", id);
        assertThat(status(analyze(token, 2050), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_ANSWERED");

        assertThat(jdbc.update("delete from member_profile_spouse where member_id = ?", id)).isEqualTo(1);
        assertThat(jdbc.update("update member_profile set marital_status = 'DIVORCED' where member_id = ?", id))
                .isEqualTo(1);
        assertThat(status(analyze(token, 2050), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_ANSWERED");

        jdbc.update("""
                update member_owned_home set owner_role = 'APPLICANT', ownership_needs_reconfirmation = false
                where member_id = ? and home_key = 'profile-home'
                """, id);
        assertThat(status(analyze(token, 2050), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
    }

    private static void insertProfileHome(JdbcTemplate jdbc, long id, String owner) {
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, asset_kind, housing_kind,
                    exclusive_area_m2, acquisition_reason, acquired_on, ownership_needs_reconfirmation,
                    has_differing_co_owner_terms)
                values (?, 'profile-home', 0, ?, 'HOUSE', 'APARTMENT', 90, 'PURCHASE', '2023-01-01', false, false)
                """, id, owner);
    }

    @Test
    void p04DisposalDoesNotProveInventoryCompleteness(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        atSeoulTime("2026-11-15T00:00:00Z");
        jdbc.update("""
                update member_profile set owned_home_previously = true, disposed_home_on = '2026-11-12',
                    owned_homes_complete = false, housing_confirmed_on = '2026-11-15' where member_id = ?
                """, id);
        var incomplete = analyze(token, 2055, "", "NOT_MET");
        assertThat(status(incomplete, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_ANSWERED");
        assertThat(status(incomplete, "SP-FIRST")).isEqualTo("NOT_MET");

        jdbc.update("update member_profile set owned_homes_complete = true where member_id = ?", id);
        var complete = analyze(token, 2055, "", "NOT_MET");
        assertThat(status(complete, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
        assertThat(status(complete, "SP-FIRST")).isEqualTo("NOT_MET");

        jdbc.update("update member_profile set disposed_home_on = '2026-11-14' where member_id = ?", id);
        var later = analyze(token, 2055);
        for (var code : java.util.List.of("HOUSEHOLD_HOMELESS", "SP-FIRST")) {
            assertThat(status(later, code)).as(code).isEqualTo("UNKNOWN");
            assertThat(condition(later, code).required("unknownCause").asString())
                    .isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        }
    }

    @Test
    void usedAccountGuidanceIsLimitedToItsOwner(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        jdbc.update("update member_profile set account_was_used_for_winning = true where member_id = ?", id);
        atSeoulTime(NOTICE_MIDNIGHT);

        var self = analyze(token, 2050);
        var spouse = analyze(token, 2050, "&applicant=SPOUSE");
        String code = "SUBSCRIPTION_ACCOUNT_AVAILABLE";
        assertThat(status(self, code)).isEqualTo("UNKNOWN");
        assertThat(condition(self, code).required("unknownCause").asString()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(condition(self, code).required("reason").asString()).contains("청약통장", "재사용")
                .doesNotContain("자녀");
        assertThat(status(spouse, code)).isEqualTo("MET");
    }

    @Test
    void missingHomePriceKeepsExemptionGuidance(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        jdbc.update("update member_profile set owns_home = true, household_owned_home_count = 1 where member_id = ?", id);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, asset_kind, housing_kind,
                    exclusive_area_m2, acquisition_reason, acquired_on)
                values (?, 'small', 0, 'APPLICANT', 'HOUSE', 'APARTMENT', 59, 'PURCHASE', '2023-01-01')
                """, id);
        atSeoulTime(NOTICE_MIDNIGHT);

        var result = analyze(token, 2050);
        assertThat(status(result, "HOUSEHOLD_HOMELESS")).isEqualTo("UNKNOWN");
        var home = condition(result, "HOUSEHOLD_HOMELESS");
        assertThat(home.required("unknownCause").asString()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(home.required("reason").asString()).contains("제53조").doesNotContain("자녀");
        // 공시가격은 제53조 예외에 필요하지만 완전한 한 채 목록은 2주택 미만이다.
        assertThat(status(result, "HOUSEHOLD_UNDER_TWO_HOMES")).isEqualTo("MET");
        assertThat(condition(result, "HOUSEHOLD_UNDER_TWO_HOMES").required("unknownCause").isNull()).isTrue();
    }

    @Test
    void assumedGroupsSurviveProjectionAndClearWhenConfirmed(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        jdbc.update("""
                update member_profile set household_confirmed_on = '2026-11-12',
                    subscription_confirmed_on = '2026-11-12' where member_id = ?
                """, id);
        for (String time : java.util.List.of(BEFORE_NOTICE, NOTICE_MIDNIGHT)) {
            atSeoulTime(time);
            var result = analyze(token, 2050);
            assertThat(result.required("assumedCurrentStateGroups").values()).extracting(n -> n.asString())
                    .containsExactlyInAnyOrder("HOUSEHOLD", "SUBSCRIPTION");
            for (String code : java.util.List.of("HOUSEHOLDER", "SUBSCRIPTION_ACCOUNT_AMOUNT")) {
                var assumed = condition(result, code);
                assertThat(assumed.required("status").asString()).isEqualTo("MET");
                assertThat(assumed.required("assumedCurrentState").asBoolean()).isTrue();
            }
            assertThat(condition(result, "APPLICANT_HOMELESS").required("assumedCurrentState").asBoolean()).isFalse();
            assertThat(result.required("rankGroup").asString()).isEqualTo("UNKNOWN");
            assertThat(result.required("receiptRouteScheduleIds").toString()).isEqualTo("[]");
            if (time.equals(BEFORE_NOTICE)) {
                assertProjected(result);
            } else {
                assertThat(result.required("evaluationBasis").asString()).isEqualTo("CONFIRMED");
            }
        }
        jdbc.update("""
                update member_profile set household_confirmed_on = '2026-11-13',
                    subscription_confirmed_on = '2026-11-13' where member_id = ?
                """, id);
        var confirmed = analyze(token, 2050);
        assertThat(confirmed.required("assumedCurrentStateGroups").toString()).isEqualTo("[]");
        assertThat(confirmed.required("rankGroup").asString()).isEqualTo("FIRST");
    }

    @Test
    void disposalAfterNoticeDefersOnlyAffectedFacts(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        jdbc.update("""
                update member_profile set owned_home_previously = true, disposed_home_on = '2026-11-14',
                    housing_confirmed_on = '2026-11-15' where member_id = ?
                """, id);
        atSeoulTime("2026-11-15T00:00:00Z");
        var result = analyze(FirstIntegrationTest.sessionToken(jdbc, id, "USER"), 2050);
        var home = condition(result, "APPLICANT_HOMELESS");
        assertThat(home.required("status").asString()).isEqualTo("UNKNOWN");
        assertThat(home.required("unknownCause").asString()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        assertThat(home.required("assumedCurrentState").asBoolean()).isFalse();
        assertThat(status(result, "HOUSEHOLDER")).isEqualTo("MET");
        assertThat(status(result, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
    }

    @Test
    void confirmedSpouseHomeOutweighsUnresolvedDisposalForSpecialSupply(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        jdbc.update("""
                update member_profile set owned_home_previously = true, disposed_home_on = '2026-11-14',
                    housing_confirmed_on = '2026-11-15', household_owned_home_count = 1 where member_id = ?
                """, id);
        jdbc.update("update member_profile_spouse set owns_home = true where member_id = ?", id);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, asset_kind, housing_kind,
                    exclusive_area_m2, acquisition_reason, acquired_on)
                values (?, 'partner-home', 0, 'SPOUSE', 'HOUSE', 'APARTMENT', 90, 'PURCHASE', '2023-01-01')
                """, id);
        atSeoulTime("2026-11-15T00:00:00Z");
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        for (var role : ApplicantRole.values()) {
            var result = analyze(token, 2053, "&applicant=" + role, "NOT_MET");
            assertFinal(result, role.name(), "REQUIRED_CONDITION_NOT_MET", "UNKNOWN", "UNKNOWN");
            var household = condition(result, "HOUSEHOLD_HOMELESS");
            assertThat(household.required("status").asString()).isEqualTo("NOT_MET");
            assertThat(household.required("assumedCurrentState").asBoolean()).isFalse();
            assertThat(status(result, "DISQUALIFIED_WIN")).isEqualTo("NOT_ANSWERED");
            assertThat(result.required("receiptRouteScheduleIds").toString()).isEqualTo("[]");
        }
    }

    private static void assertFinal(JsonNode result, String applicant, String reason, String rank,
                                    String priority, String... causes) {
        assertThat(result.path("applicant").asString()).isEqualTo(applicant);
        assertThat(result.path("reason").asString()).as(applicant).isEqualTo(reason);
        assertThat(result.path("rankGroup").asString()).as(applicant).isEqualTo(rank);
        assertThat(result.path("priorityGroup").asString()).as(applicant).isEqualTo(priority);
        var actual = result.path("deferralCauses");
        assertThat(actual.isArray()).as(applicant).isTrue();
        assertThat(actual.values()).extracting(node -> node.asString()).containsExactlyInAnyOrder(causes);
    }

    @Test
    void recommendationLinksToPublishedNoticeWithoutUsingEitherApplicantsAccount(@Autowired JdbcTemplate jdbc)
            throws Exception {
        String token = coupleToken(jdbc);
        String url = jdbc.queryForObject("select official_url from announcement where id = 1024", String.class);
        assertThat(url).isNotBlank();
        for (var role : ApplicantRole.values()) {
            var result = analyze(token, 2051, "&applicant=" + role);
            assertFinal(result, role.name(), "UNSUPPORTED_SUPPLY", "UNKNOWN", "UNKNOWN", "UNSUPPORTED_SUPPLY");
            assertThat(result.path("officialUrl").asString()).isEqualTo(url);
            assertThat(result.path("supplyId").asString()).isEqualTo("2051");
            for (String field : java.util.List.of("checks", "receiptRouteScheduleIds")) {
                assertThat(result.path(field).isArray()).as(field).isTrue();
                assertThat(result.path(field).size()).as(field).isZero();
            }
        }
    }

    @Test
    void profilePutClearsOnlySpouseCancellationWhenSwitchingToAlone(
            @Autowired JdbcTemplate jdbc, @Autowired ProfileAnswerReader profiles) throws Exception {
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        atSeoulTime(NOTICE_MIDNIGHT);
        putProfile(token, """
                {"clientSchemaVersion":2,"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
                 "ownsHome":false,"ownedHomePreviously":false,"householdOwnedHomeCount":0,"hasWinningHistory":false,
                 "hasDisqualifiedWinCancellation":false,
                 "spouse":{"marriedOn":"2020-01-01","ownsHome":false,"hasDisqualifiedWinCancellation":true,
                           "disqualifiedWonOn":"2026-03-10"},
                 "factConfirmationDates":{"housingConfirmedOn":"2026-11-13"}}
                """, 200);
        var before = analyze(token, 2050, "&applicant=SPOUSE", "NOT_MET");
        assertThat(status(before, "DISQUALIFIED_WIN")).isEqualTo("NOT_MET");
        assertThat(status(analyze(token, 2050), "DISQUALIFIED_WIN")).isEqualTo("MET");

        putProfile(token, """
                {"revision":0,"clientSchemaVersion":1,"applyingWith":"ALONE",
                 "maritalStatus":"MARRIED","ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":false,
                 "spouse":{"hasDisqualifiedWinCancellation":false}}
                """, 400);
        assertThat(analyze(token, 2050, "&applicant=SPOUSE", "NOT_MET")).isEqualTo(before);

        putProfile(token, """
                {"revision":0,"clientSchemaVersion":1,"applyingWith":"ALONE",
                 "maritalStatus":"MARRIED","ownsHome":false,"ownedHomePreviously":false,"hasWinningHistory":false}
                """, 200);
        var saved = profiles.findMemberAnswers(id).orElseThrow();
        assertThat(saved.applicant().hasDisqualifiedWinCancellation()).isFalse();
        var partner = saved.spouse().facts();
        assertThat(partner.ownsHome()).isFalse();
        assertThat(partner.hasDisqualifiedWinCancellation()).isNull();
        assertThat(partner.disqualifiedWonOn()).isNull();

        var self = condition(analyze(token, 2050), "DISQUALIFIED_WIN");
        assertThat(self.required("status").asString()).isEqualTo("MET");
        assertThat(self.required("assumedCurrentState").toString()).isEqualTo("false");
        var spouse = analyze(token, 2050, "&applicant=SPOUSE");
        assertThat(status(spouse, "DISQUALIFIED_WIN")).isEqualTo("NOT_ANSWERED");
        assertThat(spouse.required("reason").asString()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(spouse.required("receiptRouteScheduleIds").size()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"2026-11-13, false", "2026-11-12, true", "2026-11-14, true", ", true"})
    void profileHousingDateOnlyChangesCancellationAssumption(String date, boolean assumed,
            @Autowired JdbcTemplate jdbc) throws Exception {
        var body = generalProfile(date);
        var token = saveGeneralProfile(jdbc, body);
        var self = analyze(token, 2050, "&applicant=SELF", "MET");
        var spouse = analyze(token, 2050, "&applicant=SPOUSE", "MET");
        assertEligibleRoute(self, assumed, "SELF", "FIRST", "LOCAL", "4103");
        assertEligibleRoute(spouse, assumed, "SPOUSE", "SECOND", "METROPOLITAN_OTHER", "4106");
    }

    @Test
    void profileHousingAssumptionKeepsOtherFirstAndLocalSecond(@Autowired JdbcTemplate jdbc) throws Exception {
        var body = generalProfile("2026-11-12");
        body.withObject("/subscriptionAccount").put("depositWon", 2999999);
        body.withObject("/spouse/subscriptionAccount").put("depositWon", 3000000);
        var token = saveGeneralProfile(jdbc, body);
        assertEligibleRoute(analyze(token, 2050, "", "MET"), true, "SELF", "SECOND", "LOCAL", "4105");
        assertEligibleRoute(analyze(token, 2050, "&applicant=SPOUSE", "MET"), true,
                "SPOUSE", "FIRST", "METROPOLITAN_OTHER", "4104");
    }

    @ParameterizedTest
    @CsvSource({"false, NOT_ANSWERED, MORE_INPUT_REQUIRED, USER_INPUT_MISSING",
            "true, UNKNOWN, RULE_NOT_VERIFIED, RULE_UNVERIFIED"})
    void profileHousingAssumptionDoesNotLeakToUnresolvedSpouse(boolean cancelled, String status, String reason,
            String cause, @Autowired JdbcTemplate jdbc) throws Exception {
        var body = generalProfile("2026-11-14");
        var partner = body.withObject("/spouse");
        if (cancelled) {
            partner.put("hasDisqualifiedWinCancellation", true).put("disqualifiedWonOn", "2026-03-10");
        } else {
            partner.remove("hasDisqualifiedWinCancellation");
        }
        var token = saveGeneralProfile(jdbc, body);
        assertEligibleRoute(analyze(token, 2050, "", "MET"), true, "SELF", "FIRST", "LOCAL", "4103");
        var spouse = analyze(token, 2050, "&applicant=SPOUSE");
        assertFinal(spouse, "SPOUSE", reason, "SECOND", "METROPOLITAN_OTHER", cause);
        assertThat(status(spouse, "DISQUALIFIED_WIN")).isEqualTo(status);
        assertThat(spouse.required("assumedCurrentStateGroups").size()).isZero();
        assertThat(spouse.required("receiptRouteScheduleIds").size()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"3000000, UNKNOWN,", "2999999, SECOND, 4106"})
    void profileHousingGroupOccursOnceWhenOwnershipIsAlsoAssumed(int deposit, String rank, String route,
            @Autowired JdbcTemplate jdbc) throws Exception {
        // 본인의 주택 그룹 확인 요건은 유지하고 배우자의 과거 주택 소유 여부만 비운다.
        var body = generalProfile("2026-11-12");
        body.withObject("/spouse").remove("ownedHomePreviously");
        // 예치금이 1원 부족하면 주택 수 추정과 무관하게 2순위가 확정된다.
        body.withObject("/spouse/subscriptionAccount").put("depositWon", deposit);
        var result = analyze(saveGeneralProfile(jdbc, body), 2050, "&applicant=SPOUSE", "MET");
        for (String code : java.util.List.of("DISQUALIFIED_WIN", "APPLICANT_HOMELESS", "HOUSEHOLD_HOMELESS")) {
            assertThat(status(result, code)).as(code).isEqualTo("MET");
            assertThat(condition(result, code).required("assumedCurrentState").asBoolean()).as(code).isTrue();
        }
        assertThat(result.required("assumedCurrentStateGroups").values()).extracting(n -> n.asString())
                .containsExactly("HOUSING");
        assertFinal(result, "SPOUSE", "ALL_REQUIRED_CONDITIONS_MET", rank, "METROPOLITAN_OTHER");
        assertThat(result.required("receiptRouteScheduleIds").values()).extracting(n -> n.asString())
                .containsExactlyElementsOf(route == null ? java.util.List.of() : java.util.List.of(route));
    }

    private static void assertEligibleRoute(JsonNode result, boolean assumed, String role, String rank,
                                            String priority, String route) {
        assertFinal(result, role, "ALL_REQUIRED_CONDITIONS_MET", rank, priority);
        var check = condition(result, "DISQUALIFIED_WIN");
        assertThat(check.required("status").asString()).isEqualTo("MET");
        assertThat(check.required("assumedCurrentState").toString()).isEqualTo(Boolean.toString(assumed));
        assertThat(result.required("assumedCurrentStateGroups").values()).extracting(n -> n.asString())
                .containsExactlyElementsOf(assumed ? java.util.List.of("HOUSING") : java.util.List.of());
        assertThat(result.required("receiptRouteScheduleIds").values()).extracting(n -> n.asString())
                .containsExactly(route);
    }

    @Test
    void legacyDateConfirmsBothApplicantsAndSurvivesUnchangedV1Put(
            @Autowired JdbcTemplate jdbc, @Autowired ProfileAnswerReader profiles) throws Exception {
        var body = legacyProfile();
        var member = createGeneralProfile(jdbc, body);
        assertLegacyRoutes(member, profiles);

        body.remove("factAsOfDate");
        body.put("revision", 0);
        putProfile(member.token(), body.toString(), 200);
        assertLegacyRoutes(member, profiles);
    }

    private void assertLegacyRoutes(SavedProfile member, ProfileAnswerReader profiles) throws Exception {
        var dates = profiles.findMemberAnswers(member.id()).orElseThrow().confirmationDates();
        assertThat(dates.factAsOfDate()).isEqualTo("2026-11-13");
        assertThat(dates.housingConfirmedOn()).isNull();
        assertThat(dates.householdConfirmedOn()).isNull();
        assertThat(dates.subscriptionConfirmedOn()).isNull();
        assertEligibleRoute(analyze(member.token(), 2050, "", "MET"), false, "SELF", "FIRST", "LOCAL", "4103");
        assertEligibleRoute(analyze(member.token(), 2050, "&applicant=SPOUSE", "MET"), false,
                "SPOUSE", "SECOND", "METROPOLITAN_OTHER", "4106");
    }

    @ParameterizedTest
    @CsvSource({"CLEAR_LEGACY", "CLEAR_ALL", "CLEAR_HOUSING", "CHANGE_SPOUSE"})
    void legacyDateCannotReturnAfterClearOrChangedAnswer(String change,
            @Autowired JdbcTemplate jdbc, @Autowired ProfileAnswerReader profiles) throws Exception {
        var body = legacyProfile();
        var member = createGeneralProfile(jdbc, body);
        assertLegacyRoutes(member, profiles);

        body.put("revision", 0);
        if ("CLEAR_LEGACY".equals(change)) {
            body.putNull("factAsOfDate");
        } else if ("CLEAR_ALL".equals(change)) {
            body.putNull("factConfirmationDates");
        } else if ("CLEAR_HOUSING".equals(change)) {
            body.putObject("factConfirmationDates").putNull("housingConfirmedOn");
        } else {
            body.withObject("/spouse").put("hasDisqualifiedWinCancellation", true)
                    .put("disqualifiedWonOn", "2026-03-10");
        }
        putProfile(member.token(), body.toString(), 200);
        var saved = profiles.findMemberAnswers(member.id()).orElseThrow();
        var dates = saved.confirmationDates();
        if (dates != null) {
            assertThat(dates.factAsOfDate()).isNull();
            assertThat(dates.housingConfirmedOn()).isNull();
        }
        assertThat(saved.applicant().hasDisqualifiedWinCancellation()).isFalse();
        var self = analyze(member.token(), 2050);
        var check = condition(self, "DISQUALIFIED_WIN");
        assertThat(check.required("status").asString()).isEqualTo("MET");
        assertThat(check.required("assumedCurrentState").asBoolean()).isTrue();
        assertThat(self.required("assumedCurrentStateGroups").values()).extracting(n -> n.asString())
                .containsExactly("HOUSING");
        assertThat(self.required("rankGroup").asString()).isEqualTo("UNKNOWN");
        assertThat(self.required("receiptRouteScheduleIds").size()).isZero();
        if ("CHANGE_SPOUSE".equals(change)) {
            assertThat(saved.spouse().facts().hasDisqualifiedWinCancellation()).isTrue();
            var spouse = analyze(member.token(), 2050, "&applicant=SPOUSE");
            assertThat(status(spouse, "DISQUALIFIED_WIN")).isEqualTo("UNKNOWN");
            assertThat(condition(spouse, "DISQUALIFIED_WIN").required("unknownCause").asString())
                    .isEqualTo("RULE_NOT_VERIFIED");
        }
    }

    @ParameterizedTest
    @CsvSource({"SELF", "SPOUSE"})
    void legacyMigrationKeepsOtherGroupsWhenCancellationChanges(ApplicantRole changed,
            @Autowired JdbcTemplate jdbc, @Autowired ProfileAnswerReader profiles) throws Exception {
        var member = createGeneralProfile(jdbc, legacyProfile());
        assertLegacyRoutes(member, profiles);
        var body = generalProfile("2026-11-13").put("revision", 0);
        putProfile(member.token(), body.toString(), 200);
        var dates = profiles.findMemberAnswers(member.id()).orElseThrow().confirmationDates();
        assertThat(dates.factAsOfDate()).isNull();
        assertThat(dates.housingConfirmedOn()).isEqualTo("2026-11-13");

        // 같은 확인일을 재전송해도 답변이 바뀌면 새 확인으로 인정하지 않는다.
        var owner = changed == ApplicantRole.SELF ? body : body.withObject("/spouse");
        owner.put("hasDisqualifiedWinCancellation", true).put("disqualifiedWonOn", "2026-03-10");
        body.put("revision", 1);
        putProfile(member.token(), body.toString(), 200);
        var updated = profiles.findMemberAnswers(member.id()).orElseThrow().confirmationDates();
        assertThat(updated.factAsOfDate()).isNull();
        assertThat(updated.housingConfirmedOn()).isNull();
        assertThat(updated.householdConfirmedOn()).isEqualTo("2026-11-13");
        assertThat(updated.subscriptionConfirmedOn()).isEqualTo("2026-11-13");

        var pending = analyze(member.token(), 2050, "&applicant=" + changed);
        assertThat(status(pending, "DISQUALIFIED_WIN")).isEqualTo("UNKNOWN");
        assertThat(pending.required("reason").asString()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(pending.required("assumedCurrentStateGroups").size()).isZero();
        assertThat(pending.required("receiptRouteScheduleIds").size()).isZero();
        if (changed == ApplicantRole.SELF) {
            assertEligibleRoute(analyze(member.token(), 2050, "&applicant=SPOUSE", "MET"), true,
                    "SPOUSE", "SECOND", "METROPOLITAN_OTHER", "4106");
        } else {
            assertEligibleRoute(analyze(member.token(), 2050, "", "MET"), true, "SELF", "FIRST", "LOCAL", "4103");
        }
    }

    @Test
    void legacyMigrationDistinguishesOmittedAndClearedHousingDate(
            @Autowired JdbcTemplate jdbc, @Autowired ProfileAnswerReader profiles) throws Exception {
        var member = createGeneralProfile(jdbc, legacyProfile());
        var body = generalProfile("2026-11-13").put("revision", 0);
        putProfile(member.token(), body.toString(), 200);

        var dates = body.withObject("/factConfirmationDates");
        dates.remove("housingConfirmedOn");
        body.put("revision", 1);
        putProfile(member.token(), body.toString(), 200);
        var retained = profiles.findMemberAnswers(member.id()).orElseThrow().confirmationDates();
        assertThat(retained.factAsOfDate()).isNull();
        assertThat(retained.housingConfirmedOn()).isEqualTo("2026-11-13");
        assertEligibleRoute(analyze(member.token(), 2050, "", "MET"), false, "SELF", "FIRST", "LOCAL", "4103");

        dates.putNull("housingConfirmedOn");
        body.put("revision", 2);
        putProfile(member.token(), body.toString(), 200);
        var cleared = profiles.findMemberAnswers(member.id()).orElseThrow().confirmationDates();
        assertThat(cleared.factAsOfDate()).isNull();
        assertThat(cleared.housingConfirmedOn()).isNull();
        assertEligibleRoute(analyze(member.token(), 2050, "", "MET"), true, "SELF", "FIRST", "LOCAL", "4103");
        assertEligibleRoute(analyze(member.token(), 2050, "&applicant=SPOUSE", "MET"), true,
                "SPOUSE", "SECOND", "METROPOLITAN_OTHER", "4106");
    }

    @ParameterizedTest
    @CsvSource({"true, false, MET, NOT_MET", "false, true, NOT_MET, MET",
            ", true, NOT_ANSWERED, MET", "true, , MET, NOT_ANSWERED"})
    void firstTaxUsesOnlyTheSelectedApplicantsDeclaration(Boolean self, Boolean spouse,
            String selfStatus, String spouseStatus, @Autowired JdbcTemplate jdbc,
            @Autowired ProfileAnswerReader profiles) throws Exception {
        var member = createGeneralProfile(jdbc, firstTaxProfile(self, spouse, "2026-11-13"));
        assertTaxSnapshot(member, profiles, self, spouse, "2026-11-13");
        assertTaxResult(member, ApplicantRole.SELF, selfStatus);
        assertTaxResult(member, ApplicantRole.SPOUSE, spouseStatus);
    }

    @ParameterizedTest
    @CsvSource({"2026-11-12", "2026-11-14"})
    void firstTaxRequiresTheExactNoticeDate(String date, @Autowired JdbcTemplate jdbc,
            @Autowired ProfileAnswerReader profiles) throws Exception {
        var member = createGeneralProfile(jdbc, firstTaxProfile(true, false, date));
        assertTaxSnapshot(member, profiles, true, false, date);
        assertTaxResult(member, ApplicantRole.SELF, "NOT_ANSWERED");
        assertTaxResult(member, ApplicantRole.SPOUSE, "NOT_ANSWERED");
    }

    @Test
    void firstTaxClearAndReconfirmPreservesBothAnswers(@Autowired JdbcTemplate jdbc,
            @Autowired ProfileAnswerReader profiles) throws Exception {
        var body = firstTaxProfile(false, true, "2026-11-13");
        var member = createGeneralProfile(jdbc, body);
        assertTaxResult(member, ApplicantRole.SELF, "NOT_MET");
        assertTaxResult(member, ApplicantRole.SPOUSE, "MET");

        body.put("revision", 0);
        body.withObject("/factConfirmationDates").putNull("incomeAssetConfirmedOn");
        putProfile(member.token(), body.toString(), 200);
        assertTaxSnapshot(member, profiles, false, true, null);
        assertClearedIncome(member);

        body.put("revision", 1);
        body.withObject("/factConfirmationDates").put("incomeAssetConfirmedOn", "2026-11-13");
        putProfile(member.token(), body.toString(), 200);
        assertTaxSnapshot(member, profiles, false, true, "2026-11-13");
        assertTaxResult(member, ApplicantRole.SELF, "NOT_MET");
        assertTaxResult(member, ApplicantRole.SPOUSE, "MET");
    }

    @ParameterizedTest
    @CsvSource({"SELF", "SPOUSE"})
    void firstTaxChangeInvalidatesSharedConfirmation(ApplicantRole changed, @Autowired JdbcTemplate jdbc,
            @Autowired ProfileAnswerReader profiles) throws Exception {
        var body = firstTaxProfile(true, true, "2026-11-13");
        var member = createGeneralProfile(jdbc, body);
        assertTaxSnapshot(member, profiles, true, true, "2026-11-13");

        // 납세 답변은 명의별로 저장하지만 소득 확인일은 두 명의가 공유한다.
        body.put("revision", 0);
        var owner = changed == ApplicantRole.SELF ? body : body.withObject("/spouse");
        owner.put("paidIncomeTaxForFiveYears", false);
        putProfile(member.token(), body.toString(), 200);
        assertTaxSnapshot(member, profiles, changed != ApplicantRole.SELF, changed != ApplicantRole.SPOUSE, null);
        assertClearedIncome(member);
    }

    private void assertClearedIncome(SavedProfile member) throws Exception {
        for (var role : ApplicantRole.values()) {
            var result = verifyTaxResult(member, role, "NOT_ANSWERED");
            assertThat(status(result, "INCOME_OR_REAL_ESTATE")).isEqualTo("NOT_ANSWERED");
        }
    }

    private static ObjectNode firstTaxProfile(Boolean self, Boolean spouse, String date) {
        var body = generalProfile("2026-11-13");
        // 두 명의 모두 예치금과 소득 요건을 충족시켜 납세 답변만 종합 상태를 결정하도록 한다.
        body.withObject("/spouse/subscriptionAccount").put("depositWon", 3000000);
        body.put("monthlyHouseholdIncomeWon", 12054021).put("householdAssetsWon", 0)
                .put("realEstateAssetsWon", 0).put("carValueWon", 0).put("dualIncome", false);
        body.withObject("/factConfirmationDates").put("incomeReferenceYear", 2025)
                .put("assetReferenceYear", 2026).put("incomeAssetConfirmedOn", date);
        if (self != null) {
            body.put("paidIncomeTaxForFiveYears", self);
        }
        if (spouse != null) {
            body.withObject("/spouse").put("paidIncomeTaxForFiveYears", spouse);
        }
        return body;
    }

    private static void assertTaxSnapshot(SavedProfile member, ProfileAnswerReader profiles,
            Boolean self, Boolean spouse, String date) {
        var saved = profiles.findMemberAnswers(member.id()).orElseThrow();
        assertThat(saved.applicant().paidIncomeTaxForFiveYears()).isEqualTo(self);
        assertThat(saved.spouse().facts().paidIncomeTaxForFiveYears()).isEqualTo(spouse);
        var dates = saved.confirmationDates();
        assertThat(dates.incomeAssetConfirmedOn()).isEqualTo(date == null ? null : java.time.LocalDate.parse(date));
        assertThat(dates.housingConfirmedOn()).isEqualTo("2026-11-13");
        if (date == null) {
            assertThat(dates.incomeReferenceYear()).isNull();
            assertThat(dates.assetReferenceYear()).isNull();
        } else {
            assertThat(dates.incomeReferenceYear()).isEqualTo((short) 2025);
            assertThat(dates.assetReferenceYear()).isEqualTo((short) 2026);
        }
    }

    private void assertTaxResult(SavedProfile member, ApplicantRole role, String taxStatus) throws Exception {
        var result = verifyTaxResult(member, role, taxStatus);
        assertThat(status(result, "INCOME_OR_REAL_ESTATE")).isEqualTo("MET");
    }

    private JsonNode verifyTaxResult(SavedProfile member, ApplicantRole role, String taxStatus) throws Exception {
        boolean missing = "NOT_ANSWERED".equals(taxStatus);
        var result = analyze(member.token(), 2055, "&applicant=" + role, missing ? "NEEDS_REVIEW" : taxStatus);
        var tax = condition(result, "FIRST_INCOME_TAX");
        assertThat(tax.required("status").asString()).as(role.name()).isEqualTo(taxStatus);
        assertThat(tax.has("assumedCurrentState")).isFalse();
        assertThat(result.required("assumedCurrentStateGroups").size()).isZero();
        assertThat(status(result, "SP-FIRST")).isEqualTo("MET");
        var reason = switch (taxStatus) {
            case "MET" -> "ALL_REQUIRED_CONDITIONS_MET";
            case "NOT_MET" -> "REQUIRED_CONDITION_NOT_MET";
            default -> "MORE_INPUT_REQUIRED";
        };
        assertThat(result.required("reason").asString()).isEqualTo(reason);
        assertThat(result.required("deferralCauses").values()).extracting(n -> n.asString())
                .containsExactlyElementsOf(missing ? java.util.List.of("USER_INPUT_MISSING") : java.util.List.of());
        return result;
    }

    private static ObjectNode legacyProfile() {
        var body = generalProfile(null);
        body.remove("factConfirmationDates");
        return body.put("clientSchemaVersion", 1).put("factAsOfDate", "2026-11-13");
    }

    private record SavedProfile(long id, String token) { }

    private String saveGeneralProfile(JdbcTemplate jdbc, ObjectNode body) throws Exception {
        return createGeneralProfile(jdbc, body).token();
    }

    private SavedProfile createGeneralProfile(JdbcTemplate jdbc, ObjectNode body) throws Exception {
        atSeoulTime("2026-11-15T00:00:00Z");
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        putProfile(token, body.toString(), 200);
        return new SavedProfile(id, token);
    }

    private static ObjectNode generalProfile(String housingDate) {
        var body = (ObjectNode) new JsonMapper().readTree("""
                {"clientSchemaVersion":2,"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
                 "birthDate":"1990-01-01","isHouseholder":true,"ownsHome":false,"ownedHomePreviously":false,
                 "householdSize":2,"childCount":0,"householdMembersComplete":true,"householdOwnedHomeCount":0,"ownedHomesComplete":true,
                 "hasWinningHistory":false,"hasDisqualifiedWinCancellation":false,
                 "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                    "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                 "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                    "recognizedPaymentCount":24,"recognizedPaymentWon":2400000,"openedOn":"2020-01-01",
                    "qualifyingJoinedOn":"2020-01-01","depositWon":3000000,"wasUsedForWinning":false},
                 "spouse":{"marriedOn":"2023-11-13","sameResidentRegisterAsApplicant":false,
                    "birthDate":"1991-01-01","isHouseholder":true,"ownsHome":false,"ownedHomePreviously":false,
                    "hasWinningHistory":false,"hasDisqualifiedWinCancellation":false,
                    "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                        "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2024-11-14"}]},
                    "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                        "recognizedPaymentCount":24,"recognizedPaymentWon":2400000,"openedOn":"2020-01-01",
                        "qualifyingJoinedOn":"2020-01-01","depositWon":2999999,"wasUsedForWinning":false}},
                 "factConfirmationDates":{"householdConfirmedOn":"2026-11-13","subscriptionConfirmedOn":"2026-11-13"}}
                """);
        if (housingDate != null) {
            body.withObject("/factConfirmationDates").put("housingConfirmedOn", housingDate);
        }
        return body;
    }

    @Test
    void replacementP01NewSpouseDoesNotInheritWinsOrHome(@Autowired JdbcTemplate jdbc) throws Exception {
        var original = homeProfile("SPOUSE");
        var partner = original.withObject("/spouse");
        partner.put("hasWinningHistory", true).put("hasDisqualifiedWinCancellation", true)
                .put("disqualifiedWonOn", "2026-03-10");
        partner.putArray("winningHistory").addObject().put("wonOn", "2024-11-13")
                .put("supplyCategory", "GENERAL_LOTTERY").put("specialSupplyExemptionType", "NONE")
                .put("rewinningRestrictionUntil", "2027-11-13");
        var member = createGeneralProfile(jdbc, original);
        var before = readReplacementState(member, 2050);
        assertThat(status(before.self(), "REWINNING_RESTRICTION")).isEqualTo("NOT_MET");
        assertThat(status(before.spouse(), "DISQUALIFIED_WIN")).isEqualTo("NOT_MET");
        assertThat(status(before.self(), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");

        var next = generalProfile("2026-11-13").put("revision", 0).put("spouseResetConfirmed", true);
        next.withObject("/spouse").put("marriedOn", "2025-01-01");
        next.remove("maritalStatus");
        assertRejected(member, next, 400, 2050, before);
        assertRejected(member, next.putNull("maritalStatus"), 400, 2050, before);
        assertRejected(member, next.put("maritalStatus", "SINGLE"), 400, 2050, before);

        next.put("maritalStatus", "MARRIED");
        var saved = replaceProfile(member, next);
        assertThat(saved.at("/factConfirmationDates/housingConfirmedOn").isNull()).isTrue();
        assertThat(status(analysis(member, 2050, ApplicantRole.SELF), "REWINNING_RESTRICTION"))
                .isEqualTo("NOT_ANSWERED");
        // 배우자 교체로 무효화된 확인일을 새 배우자 기준으로 다시 확인한다.
        next.remove("spouseResetConfirmed");
        next.put("revision", 1);
        replaceProfile(member, next);
        assertThat(saved.at("/spouse/marriedOn").asString()).isEqualTo("2025-01-01");
        assertThat(saved.requiredAt("/spouse/hasWinningHistory").toString()).isEqualTo("false");
        assertThat(saved.at("/spouse/winningHistory").size()).isZero();
        assertThat(saved.required("ownedHomes").size()).isZero();
        for (var role : ApplicantRole.values()) {
            var result = analysis(member, 2050, role);
            assertThat(status(result, "REWINNING_RESTRICTION")).isEqualTo("MET");
            assertThat(status(result, "NO_RECENT_WIN")).isEqualTo("MET");
            assertThat(status(result, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
            assertThat(status(result, "DISQUALIFIED_WIN")).isEqualTo("MET");
        }
    }

    @Test
    void replacementP02MarriedAloneRetainsLegalSpouseAndAccount(@Autowired JdbcTemplate jdbc) throws Exception {
        var body = homeProfile("SPOUSE");
        var member = createGeneralProfile(jdbc, body);
        var before = readReplacementState(member, 2050);
        assertThat(status(before.self(), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        body.put("revision", 0).put("applyingWith", "ALONE");
        body.withObject("/ownedHomes/0").put("homeKey", before.homeKey());
        body.remove("spouse");
        body.remove("maritalStatus");
        assertRejected(member, body, 409, 2050, before);
        assertRejected(member, body.putNull("maritalStatus"), 409, 2050, before);

        var saved = replaceProfile(member, body.put("maritalStatus", "MARRIED"));
        assertThat(saved.at("/ownedHomes/0/homeKey").asString()).isEqualTo(before.homeKey());
        assertThat(saved.at("/spouse/subscriptionAccount")).isEqualTo(before.profile().at("/spouse/subscriptionAccount"));
        assertThat(saved.at("/spouse/ownsHome").asBoolean()).isTrue();
        assertThat(saved.requiredAt("/spouse/hasDisqualifiedWinCancellation").isNull()).isTrue();
        assertThat(saved.requiredAt("/spouse/disqualifiedWonOn").isNull()).isTrue();
        var self = analysis(member, 2050, ApplicantRole.SELF);
        var spouse = analysis(member, 2050, ApplicantRole.SPOUSE);
        assertThat(status(self, "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(status(self, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("MET");
        assertThat(status(spouse, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_MET");
        assertThat(status(spouse, "DISQUALIFIED_WIN")).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void replacementP03JointHomeNeedsExplicitResolution(@Autowired JdbcTemplate jdbc) throws Exception {
        var member = createGeneralProfile(jdbc, homeProfile("JOINT_APPLICANT_SPOUSE"));
        var before = readReplacementState(member, 2050);
        assertThat(status(before.self(), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        var body = new JsonMapper().createObjectNode().put("clientSchemaVersion", 2).put("revision", 0)
                .put("maritalStatus", "MARRIED").put("applyingWith", "ALONE");
        assertRejected(member, body, 409, 2050, before);

        body.put("maritalStatus", "DIVORCED").put("spouseResetConfirmed", true)
                .put("ownsHome", true).put("householdMembersComplete", true)
                .put("ownedHomesComplete", true).put("householdOwnedHomeCount", 1);
        var pending = replaceProfile(member, body);
        assertThat(pending.has("spouse")).isFalse();
        assertThat(pending.at("/ownedHomes/0/homeKey").asString()).isEqualTo(before.homeKey());
        assertThat(pending.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(status(analysis(member, 2050, ApplicantRole.SELF), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_ANSWERED");

        body.put("revision", 1).remove("spouseResetConfirmed");
        body.putArray("ownedHomes").addObject().put("homeKey", before.homeKey()).put("ownerRole", "APPLICANT")
                .put("reconfirmationResolution", "KEEP_AS_SOLE_APPLICANT");
        var confirmed = replaceProfile(member, body);
        var home = confirmed.requiredAt("/ownedHomes/0");
        assertThat(home.required("homeKey").asString()).isEqualTo(before.homeKey());
        assertThat(home.required("ownerRole").asString()).isEqualTo("APPLICANT");
        assertThat(home.required("ownershipNeedsReconfirmation").asBoolean()).isFalse();
        assertThat(status(analysis(member, 2050, ApplicantRole.SELF), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
    }

    @ParameterizedTest
    @CsvSource({"2026-11-10, 2026-11-12", "2026-11-12, 2026-11-10"})
    void replacementP04DisposalUsesLatestDateAndRollsBackConflicts(String previous, String disposal,
            @Autowired JdbcTemplate jdbc) throws Exception {
        var initial = homeProfile("JOINT_APPLICANT_SPOUSE").put("ownedHomePreviously", true)
                .put("disposedHomeOn", previous);
        var member = createGeneralProfile(jdbc, initial);
        var before = readReplacementState(member, 2055);
        assertThat(status(before.self(), "HOUSEHOLD_HOMELESS")).isEqualTo("NOT_MET");
        assertThat(status(before.self(), "SP-FIRST")).isEqualTo("NOT_MET");
        var body = new JsonMapper().createObjectNode().put("clientSchemaVersion", 2).put("revision", 0)
                .put("maritalStatus", "DIVORCED").put("ownedHomesComplete", true)
                .put("householdMembersComplete", true).put("hasWinningHistory", false)
                .put("applyingWith", "ALONE").put("householdSize", 1).put("childCount", 0);
        // 이혼 후 바뀐 세대 구성을 다시 확인해 처분 전후 무주택 판정만 비교한다.
        body.putObject("factConfirmationDates").put("householdConfirmedOn", "2026-11-15");
        body.putArray("ownedHomes").addObject().put("homeKey", before.homeKey())
                .put("ownerRole", "JOINT_APPLICANT_SPOUSE").put("reconfirmationResolution", "DISPOSED")
                .put("reconfirmedDisposedOn", disposal);
        assertRejected(member, body.deepCopy().put("ownedHomePreviously", false), 400, 2055, before);
        assertRejected(member, body.deepCopy().put("disposedHomeOn", "2026-11-10"), 400, 2055, before);
        assertRejected(member, body.deepCopy().put("ownsHome", true), 400, 2055, before);
        assertRejected(member, body.deepCopy().put("householdOwnedHomeCount", 1), 400, 2055, before);

        var saved = replaceProfile(member, body);
        assertThat(saved.required("ownedHomes").size()).isZero();
        assertThat(saved.required("ownedHomesComplete").asBoolean()).isTrue();
        assertThat(saved.required("ownsHome").toString()).isEqualTo("false");
        assertThat(saved.required("householdOwnedHomeCount").toString()).isEqualTo("0");
        assertThat(saved.required("ownedHomePreviously").asBoolean()).isTrue();
        assertThat(saved.required("disposedHomeOn").asString()).isEqualTo("2026-11-12");
        var result = analysis(member, 2055, ApplicantRole.SELF);
        assertThat(status(result, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
        assertThat(status(result, "SP-FIRST")).isEqualTo("NOT_ANSWERED");

        // 처분으로 무효화된 주택 확인일을 새로 입력하면 과거 보유 이력이 다시 판정된다.
        body.remove("ownedHomes");
        body.put("revision", 1).put("ownsHome", false).put("householdOwnedHomeCount", 0)
                .put("ownedHomePreviously", true).put("disposedHomeOn", saved.required("disposedHomeOn").asString());
        body.withObject("/factConfirmationDates").put("housingConfirmedOn", "2026-11-15");
        replaceProfile(member, body);
        var confirmed = analysis(member, 2055, ApplicantRole.SELF);
        assertThat(status(confirmed, "HOUSEHOLD_HOMELESS")).isEqualTo("MET");
        assertThat(status(confirmed, "SP-FIRST")).isEqualTo("NOT_MET");
    }

    private static ObjectNode homeProfile(String owner) {
        var body = generalProfile("2026-11-13").put("householdOwnedHomeCount", 1)
                .put("ownsHome", "JOINT_APPLICANT_SPOUSE".equals(owner));
        body.withObject("/spouse").put("ownsHome", true);
        body.putArray("ownedHomes").addObject().put("ownerRole", owner).put("assetKind", "HOUSE")
                .put("housingKind", "APARTMENT").put("exclusiveAreaM2", 90.5)
                .put("acquisitionReason", "PURCHASE").put("acquiredOn", "2023-01-01");
        if ("JOINT_APPLICANT_SPOUSE".equals(owner)) {
            body.withObject("/ownedHomes/0").put("hasDifferingCoOwnerTerms", false);
        }
        return body;
    }

    private record ReplacementState(JsonNode profile, JsonNode self, JsonNode spouse) {
        String homeKey() {
            return profile.requiredAt("/ownedHomes/0/homeKey").asString();
        }
    }

    private JsonNode analysis(SavedProfile member, long supply, ApplicantRole role) throws Exception {
        return analysisResponse(member.token(), supply, "&applicant=" + role);
    }

    private ReplacementState readReplacementState(SavedProfile member, long supply) throws Exception {
        return new ReplacementState(profileRequest(member.token(), null, 200),
                analysis(member, supply, ApplicantRole.SELF), analysis(member, supply, ApplicantRole.SPOUSE));
    }

    private void assertRejected(SavedProfile member, ObjectNode body, int status, long supply,
                                ReplacementState before) throws Exception {
        var error = profileRequest(member.token(), body.toString(), status);
        assertThat(error.required("code").asString()).isEqualTo(status == 400 ? "INVALID_REQUEST" : "STATE_CONFLICT");
        assertThat(readReplacementState(member, supply)).isEqualTo(before);
    }

    private JsonNode replaceProfile(SavedProfile member, ObjectNode body) throws Exception {
        var saved = profileRequest(member.token(), body.toString(), 200);
        assertThat(saved.required("revision").asInt()).isEqualTo(body.required("revision").asInt() + 1);
        assertThat(profileRequest(member.token(), null, 200)).isEqualTo(saved);
        return saved;
    }

    private void putProfile(String token, String body, int expectedStatus) throws Exception {
        profileRequest(token, body, expectedStatus);
    }

    private JsonNode profileRequest(String token, String body, int expectedStatus) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile"))
                .header("Authorization", "Bearer " + token).header("Origin", ORIGIN);
        var request = body == null ? builder.GET() : builder.header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(expectedStatus);
            return new JsonMapper().readTree(response.body());
        }
    }

    private HttpResponse<String> post(String token, String path, String origin) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/announcements/" + path))
                .header("Authorization", "Bearer " + token).header("Origin", origin)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void omittedModelKeepsExplicitNullAndNoPersonalRoute(@Autowired JdbcTemplate jdbc) throws Exception {
        var token = coupleToken(jdbc);
        for (var role : ApplicantRole.values()) {
            var response = post(token, GENERAL + "?applicant=" + role, ORIGIN);
            var result = MemberEligibilityResponseContract.success(response);
            assertThat(result.required("applicant").asString()).isEqualTo(role.name());
            assertThat(result.required("housingModelId").isNull()).isTrue();
            assertThat(result.required("receiptRouteScheduleIds").toString()).isEqualTo("[]");
            assertThat(result.required("rankGroup").asString()).isEqualTo("UNKNOWN");
            assertThat(status(result, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_ANSWERED");
        }
    }

    @Test
    void invalidOrAmbiguousParametersReturnOnlyPublicError(@Autowired JdbcTemplate jdbc) throws Exception {
        var token = coupleToken(jdbc);
        for (String query : java.util.List.of("housingModelId=", "housingModelId=03101", "housingModelId=-1",
                "housingModelId=9223372036854775808", "housingModelId=3101&housingModelId=3101",
                "applicant=self", "applicant=SELF&applicant=SELF", "applicant=SPOUSE&memberId=1")) {
            var response = post(token, GENERAL + "?" + query, ORIGIN);
            assertThat(MemberEligibilityResponseContract.errorCode(response, 400)).as(query).isEqualTo("INVALID_REQUEST");
        }
        for (String path : java.util.List.of("0/supplies/2050/eligibility", "1024/supplies/abc/eligibility",
                "1024/supplies/9223372036854775808/eligibility")) {
            var response = post(token, path, ORIGIN);
            assertThat(MemberEligibilityResponseContract.errorCode(response, 400)).as(path).isEqualTo("INVALID_REQUEST");
        }
    }

    @Test
    void invalidAuthenticationAndForeignOriginCannotReturnAnalysis(@Autowired JdbcTemplate jdbc) throws Exception {
        var unauthenticated = post("invalid", GENERAL, ORIGIN);
        assertThat(MemberEligibilityResponseContract.errorCode(unauthenticated, 401))
                .isEqualTo("AUTHENTICATION_REQUIRED");
        var token = coupleToken(jdbc);
        var foreignOrigin = post(token, GENERAL, "https://other.example.com");
        assertThat(MemberEligibilityResponseContract.errorCode(foreignOrigin, 403))
                .isEqualTo("REQUEST_ORIGIN_REJECTED");
    }

    @Test
    void authenticatedMemberCannotMixNoticeSupplyOrModel(@Autowired JdbcTemplate jdbc) throws Exception {
        String token = coupleToken(jdbc);
        for (var role : ApplicantRole.values()) {
            for (String path : java.util.List.of("2059/eligibility?housingModelId=3101", "2050/eligibility?housingModelId=3109")) {
                var response = post(token, "1024/supplies/" + path + "&applicant=" + role, ORIGIN);
                assertThat(MemberEligibilityResponseContract.errorCode(response, 404))
                        .as("%s / %s", role, path).isEqualTo("RESOURCE_NOT_FOUND");
            }
        }
    }

    @Test
    void tokensSelectOnlyTheirOwnHouseholdsOnAlternatingRequests(@Autowired JdbcTemplate jdbc) throws Exception {
        String first = coupleToken(jdbc);
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    account_has_account, subscription_confirmed_on)
                values (?, 0, now(), 'SINGLE', 'ALONE', false, '2026-11-13')
                """, id);
        String second = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var before = analyze(first, 2050);
        var other = analyze(second, 2050, "&applicant=SELF", "NOT_MET");
        assertThat(status(before, "SUBSCRIPTION_ACCOUNT_TYPE")).isEqualTo("MET");
        assertThat(status(other, "SUBSCRIPTION_ACCOUNT_TYPE")).isEqualTo("NOT_MET");
        assertThat(analyze(first, 2050)).isEqualTo(before);
    }

    private static String status(EligibilityResult result, String code) {
        return result.checks().stream().filter(c -> c.conditionCode().equals(code)).findFirst().orElseThrow().status();
    }

    private String status(String token) throws Exception {
        return status(analyze(token, 2050), "HOUSEHOLD_HOMELESS");
    }

    private JsonNode analyze(String token, long supplyId) throws Exception {
        return analyze(token, supplyId, "");
    }

    private JsonNode analyze(String token, long supplyId, String query) throws Exception {
        return analyze(token, supplyId, query, "NEEDS_REVIEW");
    }

    private JsonNode analyze(String token, long supplyId, String query, String expectedStatus) throws Exception {
        var result = analysisResponse(token, supplyId, query);
        assertThat(result.path("status").asString()).isEqualTo(expectedStatus);
        return result;
    }

    private JsonNode analysisResponse(String token, long supplyId, String query) throws Exception {
        var response = post(token, "1024/supplies/" + supplyId + "/eligibility?housingModelId=3101" + query, ORIGIN);
        var result = MemberEligibilityResponseContract.success(response);
        assertThat(result.required("announcementId").asString()).isEqualTo("1024");
        assertThat(result.required("supplyId").asString()).isEqualTo(Long.toString(supplyId));
        assertThat(result.required("housingModelId").asString()).isEqualTo("3101");
        assertThat(result.required("applicant").asString()).isEqualTo(query.contains("applicant=SPOUSE") ? "SPOUSE" : "SELF");
        return result;
    }

    private static String status(JsonNode result, String code) {
        return condition(result, code).required("status").asString();
    }

    private static JsonNode condition(JsonNode result, String code) {
        for (var check : result.path("checks")) {
            if (code.equals(check.path("conditionCode").asString())) {
                return check;
            }
        }
        throw new AssertionError(code + " 조건 누락: " + result.path("reason"));
    }
@Test
    void appliesDisqualifiedWinOnlyToTheApplicantWhoReportedIt(@Autowired JdbcTemplate jdbc) throws Exception {
        long id = insertCouple(jdbc);
        jdbc.update("update member_profile set applying_with='SPOUSE' where member_id=?", id);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        jdbc.update("update member_profile set has_disqualified_win_cancellation=false where member_id=?", id);
        jdbc.update("""
                update member_profile_spouse set has_disqualified_win_cancellation=true, disqualified_won_on='2025-11-14'
                where member_id=?
                """, id);

        var self = analyze(token, 2050, "&applicant=SELF", "MET");
        var spouse = analyze(token, 2050, "&applicant=SPOUSE", "NOT_MET");

        assertThat(status(self, "DISQUALIFIED_WIN")).isEqualTo("MET");
        assertThat(status(spouse, "DISQUALIFIED_WIN")).isEqualTo("NOT_MET");
        assertThat(spouse.required("receiptRouteScheduleIds").values()).isEmpty();
    }

}
