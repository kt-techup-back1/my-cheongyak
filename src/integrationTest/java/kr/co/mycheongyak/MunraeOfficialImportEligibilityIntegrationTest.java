package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.application.EligibilityResult;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeMapper;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemAnalysisState;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemEligibilityStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 청약홈 공식 응답을 실제 수집 경로로 저장했을 때 문래 자격 규칙의 연결·보류·격리를 검증합니다(#402). */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
class MunraeOfficialImportEligibilityIntegrationTest {
    private static final String OFFICIAL_FINGERPRINT =
            "7ac4b68888ef676380f3c6ed5030e326d88da27f63936536e3b5dd9aaa3707ff";
    private static final List<String> ALL_SUPPLY_TYPES = List.of(
            "GENERAL",
            "INSTITUTION_RECOMMENDATION",
            "MULTI_CHILD",
            "NEWLYWED",
            "ELDERLY_PARENT_SUPPORT",
            "FIRST_TIME_BUYER",
            "NEWBORN"
    );
    private static final List<String> VERIFIED_SUPPLY_TYPES = List.of(
            "GENERAL",
            "MULTI_CHILD",
            "NEWLYWED",
            "ELDERLY_PARENT_SUPPORT",
            "FIRST_TIME_BUYER",
            "NEWBORN"
    );
    private static final JsonMapper JSON = new JsonMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        FirstIntegrationTest.configure(properties, POSTGRES, true);
    }

    @MockitoSpyBean
    Clock clock;

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    CheongyakHomeMapper mapper;

    @Autowired
    AnnouncementImportService importService;

    @Autowired
    AnnouncementQueryService announcements;

    @Autowired
    RuleSetCatalog ruleSetCatalog;

    @Autowired
    MemberEligibilityService eligibility;

    @Autowired
    PersonalizationMvpService personalization;

    @BeforeEach
    void resetDatabase() {
        jdbc.execute("""
                truncate table
                    announcement_import_batch,
                    announcement_sync_request,
                    announcement_schedule,
                    housing_model_supply,
                    announcement_supply,
                    housing_model,
                    notice_complex,
                    announcement
                restart identity cascade
                """);
        var seoul = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse("2026-11-12T15:00:00Z"), seoul)).when(clock).withZone(seoul);
    }

    @Test
    void omittedModelEvaluatesOnlyWhenAtLeastOneFamilyQuantityIsPositive() {
        loadMunraeFixture();
        var member = insertEligibleMember();
        // 다자녀 공급의 다른 주택형은 미확인으로 두고 84A의 수량만 변경한다.
        jdbc.update("update housing_model_supply set household_count = null, status = 'SOURCE_EMPTY' where supply_id = 2052");
        var selected = eligibility.analyzeSupply(member, 1024, 2052, 3101L);
        assertThat(selected.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertOmittedMultiChild(member, "MISSING_NOTICE_EVIDENCE");

        jdbc.update("""
                update housing_model_supply set household_count = 0, status = 'CONFIRMED'
                where supply_id = 2052 and housing_model_id = 3101
                """);
        assertOmittedMultiChild(member, "MISSING_NOTICE_EVIDENCE");

        jdbc.update("update housing_model_supply set household_count = 1 where supply_id = 2052 and housing_model_id = 3101");
        var positive = eligibility.analyzeSupply(member, 1024, 2052, null);
        assertThat(positive.status()).isEqualTo("NOT_MET");
        assertThat(positive.checks()).anyMatch(c -> "SP-MULTI".equals(c.conditionCode()) && "NOT_MET".equals(c.status()));

        jdbc.update("update housing_model_supply set household_count = 0, status = 'CONFIRMED' where supply_id = 2052");
        assertOmittedMultiChild(member, "UNSUPPORTED_SUPPLY");
        jdbc.update("delete from housing_model_supply where supply_id = 2052");
        assertOmittedMultiChild(member, "MISSING_NOTICE_EVIDENCE");
    }

    private void assertOmittedMultiChild(AnalysisIdentity.Member member, String reason) {
        var result = eligibility.analyzeSupply(member, 1024, 2052, null);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo(reason);
        assertThat(result.checks()).isEmpty();
    }

    @Test
    void importingOfficialMunraeOverFixtureKeepsAllSevenSupplyDecisions() {
        loadMunraeFixture();
        var member = insertEligibleMember();

        Map<String, EligibilityResult> before = analyzeAllSupplies(member, 1024L);
        assertThat(before).containsOnlyKeys(ALL_SUPPLY_TYPES);
        for (String type : VERIFIED_SUPPLY_TYPES) {
            assertThat(before.get(type).noticeRuleSetKey()).as("수집 전 " + type).isNotBlank();
        }

        syncNotice(officialMunraeDetail(), officialMunraeModels());

        assertThat(jdbc.queryForObject("select revision from announcement where id = 1024", Long.class))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("select notice_fingerprint from announcement where id = 1024", String.class))
                .isEqualTo(OFFICIAL_FINGERPRINT);

        Map<String, EligibilityResult> after = analyzeAllSupplies(member, 1024L);
        assertThat(after).containsOnlyKeys(ALL_SUPPLY_TYPES);
        for (String type : ALL_SUPPLY_TYPES) {
            var prior = before.get(type);
            var current = after.get(type);
            assertThat(current.status()).as(type + " status").isEqualTo(prior.status());
            assertThat(current.reason()).as(type + " reason").isEqualTo(prior.reason());
            assertThat(current.rankGroup()).as(type + " rankGroup").isEqualTo(prior.rankGroup());
            assertThat(current.priorityGroup()).as(type + " priorityGroup").isEqualTo(prior.priorityGroup());
            assertThat(current.lawRuleSetKey()).as(type + " lawRuleSetKey").isEqualTo(prior.lawRuleSetKey());
            assertThat(current.noticeRuleSetKey()).as(type + " noticeRuleSetKey").isEqualTo(prior.noticeRuleSetKey());
            assertThat(current.deferralCauses()).as(type + " deferralCauses").isEqualTo(prior.deferralCauses());
            assertThat(current.checks()).as(type + " checks").usingRecursiveComparison()
                    .ignoringFieldsMatchingRegexes(".*evidenceUrl")
                    .isEqualTo(prior.checks());
        }
    }

    @Test
    void importingOfficialMunraeIntoEmptyDatabaseConnectsVerifiedRules() {
        syncNotice(officialMunraeDetail(), officialMunraeModels());

        Long noticeId = jdbc.queryForObject(
                "select id from announcement where source = 'CHEONGYAKHOME' and house_manage_no = '2026000560'",
                Long.class);
        assertThat(noticeId).isNotNull();
        assertThat(jdbc.queryForObject("select notice_fingerprint from announcement where id = ?", String.class, noticeId))
                .isEqualTo(OFFICIAL_FINGERPRINT);

        Map<String, RuleSetCatalog.Selection> selections = selectRulesForAllSupplies(noticeId);
        assertThat(selections).containsOnlyKeys(ALL_SUPPLY_TYPES);
        for (String type : VERIFIED_SUPPLY_TYPES) {
            assertThat(selections.get(type).lawRuleSetKey()).as(type + " lawRuleSetKey").isNotBlank();
            assertThat(selections.get(type).noticeRuleSetKey()).as(type + " noticeRuleSetKey")
                    .startsWith("NOTICE:CHEONGYAKHOME:2026000560:2026000560:");
        }
        assertThat(selections.get("INSTITUTION_RECOMMENDATION").noticeRuleSetKey()).isNull();
    }

    @Test
    void importingOfficialMunraeWithSourceCodesIntoEmptyDatabaseEvaluatesVerifiedEligibility() {
        var member = insertEligibleMember();
        ObjectNode detail = officialMunraeDetail()
                .put("HOUSE_SECD", "01")
                .put("HOUSE_DTL_SECD", "01")
                .put("RENT_SECD", "0");

        syncNotice(detail, officialMunraeModels());

        Long noticeId = jdbc.queryForObject(
                "select id from announcement where source = 'CHEONGYAKHOME' and house_manage_no = '2026000560'",
                Long.class);
        assertThat(noticeId).isNotNull();
        assertThat(jdbc.queryForObject("select housing_type from announcement where id = ?", String.class, noticeId))
                .isEqualTo("PRIVATE_APT");
        assertThat(jdbc.queryForObject("select notice_fingerprint from announcement where id = ?", String.class, noticeId))
                .isEqualTo(OFFICIAL_FINGERPRINT);

        Map<String, EligibilityResult> results = analyzeAllSupplies(member, noticeId);
        assertThat(results).containsOnlyKeys(ALL_SUPPLY_TYPES);
        for (String type : VERIFIED_SUPPLY_TYPES) {
            EligibilityResult result = results.get(type);
            assertThat(result.reason()).as(type + " reason").isNotIn("UNSUPPORTED_SUPPLY", "RULE_NOT_VERIFIED");
            assertThat(result.noticeRuleSetKey()).as(type + " noticeRuleSetKey")
                    .startsWith("NOTICE:CHEONGYAKHOME:2026000560:2026000560:");
        }

        long generalSupplyId = jdbc.queryForObject(
                "select id from announcement_supply where announcement_id = ? and type = 'GENERAL'",
                Long.class, noticeId);
        var score = eligibility.score(member, noticeId, generalSupplyId);
        assertThat(score.status()).isEqualTo(ScoreResultStatus.AVAILABLE);
        assertThat(score.ruleVersion()).isNotBlank();

        var summary = eligibility.summarize(member);
        var mainGroup = summary.groups().stream()
                .filter(g -> g.type() == AnalysisGroupType.MAIN).findFirst().orElseThrow();
        assertThat(mainGroup.total()).isEqualTo(1);
        assertThat(mainGroup.met()).isEqualTo(1);
        assertThat(mainGroup.notMet()).isZero();
        assertThat(mainGroup.needsReview()).isZero();

        var recommendation = personalization.search(member, new DiscoveryQuery(
                DiscoveryScope.ALL, null, null, null, null, null, null, null, null, null, null, null, 0, 20));
        assertThat(recommendation.items()).singleElement().satisfies(item -> {
            assertThat(item.eligibilityStatus()).isEqualTo(MatchItemEligibilityStatus.MET);
            assertThat(item.analysisState()).isEqualTo(MatchItemAnalysisState.ELIGIBLE);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"schedule", "area", "supplyCount"})
    void alteredOfficialResponseDefersRulesUntilReverified(String mutation) {
        loadMunraeFixture();
        var member = insertEligibleMember();
        ObjectNode detail = officialMunraeDetail();
        List<ObjectNode> models = officialMunraeModels();
        switch (mutation) {
            case "schedule" -> detail.put("CNTRCT_CNCLS_ENDDE", "2026-12-17");
            case "area" -> models.getFirst().put("HOUSE_TY", "084.9500A");
            case "supplyCount" -> models.getFirst().put("SUPLY_HSHLDCO", 52);
            default -> throw new IllegalArgumentException(mutation);
        }

        syncNotice(detail, models);

        assertThat(jdbc.queryForObject("select revision from announcement where id = 1024", Long.class))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("select notice_fingerprint from announcement where id = 1024", String.class))
                .isNotEqualTo(OFFICIAL_FINGERPRINT);

        assertOnlyCommonRules(analyzeAllSupplies(member, 1024L));
    }

    @Test
    void otherSeoulNoticeDoesNotReceiveMunraeRules() {
        assertNewPrivateAptAnalysis("Y", RegulationStatus.REGULATED);
    }

    @Test
    void newlyCollectedUnregulatedPrivateAptUsesCommonGeneralRules() {
        assertNewPrivateAptAnalysis("N", RegulationStatus.NOT_REGULATED);
    }

    private void assertNewPrivateAptAnalysis(String adjustmentArea, RegulationStatus expected) {
        var member = insertEligibleMember();
        ObjectNode otherDetail = officialMunraeDetail()
                .put("HOUSE_SECD", "01")
                .put("HOUSE_DTL_SECD", "01")
                .put("RENT_SECD", "0")
                .put("SPECLT_RDN_EARTH_AT", "N")
                .put("MDAT_TRGET_AREA_SECD", adjustmentArea)
                .put("HOUSE_MANAGE_NO", "2026000999")
                .put("PBLANC_NO", "2026000999")
                .put("HOUSE_NM", "서울 다른 단지")
                .put("PBLANC_URL", "https://www.applyhome.co.kr/ai/aia/selectAPTLttotPblancDetail.do?houseManageNo=2026000999&pblancNo=2026000999");
        List<ObjectNode> otherModels = officialMunraeModels();
        for (ObjectNode model : otherModels) {
            model.put("HOUSE_MANAGE_NO", "2026000999").put("PBLANC_NO", "2026000999");
        }

        syncNotice(otherDetail, otherModels);

        var stored = jdbc.queryForMap("""
                select id, housing_type, speculative_overheated, adjustment_area
                from announcement where source = 'CHEONGYAKHOME' and house_manage_no = '2026000999'
                """);
        assertThat(stored).containsEntry("housing_type", "PRIVATE_APT")
                .containsEntry("speculative_overheated", "N")
                .containsEntry("adjustment_area", adjustmentArea);
        long noticeId = ((Number) stored.get("id")).longValue();
        Map<String, RuleSetCatalog.Selection> selections = selectRulesForAllSupplies(noticeId);
        assertThat(selections.get("GENERAL").commonGeneralRegulation()).isEqualTo(expected);
        for (String type : ALL_SUPPLY_TYPES) {
            assertThat(selections.get(type).noticeRuleSetKey()).as("selectMember " + type).isNull();
        }

        var results = analyzeAllSupplies(member, noticeId);
        assertOnlyCommonRules(results);
        var checks = results.get("GENERAL").checks();
        assertThat(checks).anyMatch(c -> "DISQUALIFIED_WIN".equals(c.conditionCode()) && "MET".equals(c.status()));
        if (expected == RegulationStatus.REGULATED) {
            assertThat(checks).anyMatch(c -> "HOUSEHOLDER".equals(c.conditionCode()) && "MET".equals(c.status()));
        } else {
            assertThat(checks).extracting(c -> c.conditionCode())
                    .contains("HOUSEHOLD_UNDER_TWO_HOMES")
                    .doesNotContain("HOUSEHOLDER", "NO_RECENT_WIN");
        }
    }

    // 지문이 다르면 문래 전용 규칙은 배제하고 원문 대조를 마친 유형만 공통 법령으로 평가한다.
    private static void assertOnlyCommonRules(Map<String, EligibilityResult> results) {
        assertThat(results).containsOnlyKeys(ALL_SUPPLY_TYPES);
        for (String type : VERIFIED_SUPPLY_TYPES) {
            assertThat(results.get(type).noticeRuleSetKey()).as(type).isNull();
        }
        var newlywed = results.get("NEWLYWED");
        assertThat(newlywed.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(newlywed.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(newlywed.lawRuleSetKey()).isNull();
        // 테스트 회원은 자녀·부양가족이 없는 단독세대이며 선택한 84A는 60㎡를 초과한다.
        Map.of("MULTI_CHILD", "SP-MULTI", "ELDERLY_PARENT_SUPPORT", "SP-ELDER",
                "FIRST_TIME_BUYER", "FIRST_SINGLE_AREA", "NEWBORN", "SP-NEW").forEach((type, code) -> {
                    var result = results.get(type);
                    assertThat(result.lawRuleSetKey()).as(type).isEqualTo("LAW:HSR:MOLIT-1592:" + type);
                    assertThat(result.status()).as(type).isEqualTo("NOT_MET");
                    assertThat(result.reason()).as(type).isEqualTo("REQUIRED_CONDITION_NOT_MET");
                    assertThat(result.checks()).as(type).anyMatch(c ->
                            code.equals(c.conditionCode()) && "NOT_MET".equals(c.status()));
                });
        var general = results.get("GENERAL");
        assertThat(general.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1592:PRIVATE_GENERAL");
        assertThat(general.status()).isEqualTo("MET");
        assertThat(general.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
        assertThat(general.rankGroup()).isEqualTo("FIRST");
        assertThat(general.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(general.checks()).filteredOn(c -> "REGIONAL_RESIDENCE_PRIORITY".equals(c.conditionCode()))
                .singleElement().satisfies(check -> {
                    assertThat(check.status()).isEqualTo("UNKNOWN");
                    assertThat(check.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
                });
    }

    private void loadMunraeFixture() {
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
    }

    private void syncNotice(ObjectNode detail, List<ObjectNode> models) {
        String houseManageNo = detail.path("HOUSE_MANAGE_NO").asString();
        String noticeNo = detail.path("PBLANC_NO").asString();
        var client = mock(CheongyakHomeClient.class);
        when(client.fetchAnnouncements(any(), any(), eq("서울"), eq(1)))
                .thenReturn(new RawPage(1, true, 1, List.of(detail)));
        when(client.fetchModels(houseManageNo, noticeNo, 1))
                .thenReturn(new RawPage(1, true, models.size(), List.<JsonNode>copyOf(models)));

        var job = new AnnouncementSyncJob(client, mapper, importService,
                Clock.fixed(Instant.parse("2026-12-26T00:00:00Z"), ZoneOffset.UTC));
        var scope = new Scope("test-seoul", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        job.sync(scope, List.of());
    }

    private Map<String, RuleSetCatalog.Selection> selectRulesForAllSupplies(long announcementId) {
        Long modelId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_no = '01'",
                Long.class, announcementId);
        List<Map<String, Object>> supplies = jdbc.queryForList(
                "select id, type from announcement_supply where announcement_id = ? order by id",
                announcementId);
        Map<String, RuleSetCatalog.Selection> selections = new LinkedHashMap<>();
        for (Map<String, Object> row : supplies) {
            long supplyId = ((Number) row.get("id")).longValue();
            String type = (String) row.get("type");
            var source = announcements.requireEligibilitySource(announcementId, supplyId, modelId);
            selections.put(type, ruleSetCatalog.selectMember(source));
        }
        return selections;
    }

    private Map<String, EligibilityResult> analyzeAllSupplies(AnalysisIdentity.Member member, long announcementId) {
        Long modelId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ? and model_no = '01'",
                Long.class, announcementId);
        List<Map<String, Object>> supplies = jdbc.queryForList(
                "select id, type from announcement_supply where announcement_id = ? order by id",
                announcementId);
        Map<String, EligibilityResult> results = new LinkedHashMap<>();
        for (Map<String, Object> row : supplies) {
            long supplyId = ((Number) row.get("id")).longValue();
            String type = (String) row.get("type");
            results.put(type, eligibility.analyzeSupply(member, announcementId, supplyId, modelId));
        }
        return results;
    }

    private AnalysisIdentity.Member insertEligibleMember() {
        long id = jdbc.queryForObject(
                "insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with,
                    birth_date, is_householder, owns_home, owned_home_previously, household_members_complete,
                    household_owned_home_count, owned_homes_complete, household_confirmed_on, housing_confirmed_on,
                    subscription_confirmed_on, income_asset_confirmed_on, current_sido_code, continuous_sido_code,
                    continuous_sido_since, overseas_stay_exceeded, account_has_account, account_type,
                    account_qualifying_joined_on, account_opened_on, account_deposit_won, account_was_used_for_winning,
                    has_winning_history, has_disqualified_win_cancellation, household_size, child_count,
                    unborn_child_count, paid_income_tax_for_five_years, monthly_household_income_won, dual_income,
                    real_estate_assets_won, income_reference_year, asset_reference_year)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                        '2026-11-13', '2026-11-13', '2026-11-13', '2026-11-13', '11', '11', '2020-01-01', 'NO',
                        true, 'HOUSING_SUBSCRIPTION_SAVINGS', '2020-01-01', '2020-01-01', 3000000, false,
                        false, false, 1, 0, 0, true, 5000000, false, 100000000, 2025, 2026)
                """, id);
        return new AnalysisIdentity.Member(id);
    }

    private static ObjectNode officialMunraeDetail() {
        return (ObjectNode) JSON.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "해링턴 플레이스 문래",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "HOUSE_DTL_SECD": "01",
                  "PBLANC_URL": "https://www.applyhome.co.kr/ai/aia/selectAPTLttotPblancDetail.do?houseManageNo=2026000560&pblancNo=2026000560",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 27-1번지 일원",
                  "RCEPT_BGNDE": "2026-11-23",
                  "RCEPT_ENDDE": "2026-11-26",
                  "SPSPLY_RCEPT_BGNDE": "2026-11-23",
                  "SPSPLY_RCEPT_ENDDE": "2026-11-23",
                  "GNRL_RNK1_CRSPAREA_RCPTDE": "2026-11-24",
                  "GNRL_RNK1_CRSPAREA_ENDDE": "2026-11-24",
                  "GNRL_RNK1_ETC_GG_RCPTDE": null,
                  "GNRL_RNK1_ETC_GG_ENDDE": null,
                  "GNRL_RNK1_ETC_AREA_RCPTDE": "2026-11-25",
                  "GNRL_RNK1_ETC_AREA_ENDDE": "2026-11-25",
                  "GNRL_RNK2_CRSPAREA_RCPTDE": "2026-11-26",
                  "GNRL_RNK2_CRSPAREA_ENDDE": "2026-11-26",
                  "GNRL_RNK2_ETC_GG_RCPTDE": null,
                  "GNRL_RNK2_ETC_GG_ENDDE": null,
                  "GNRL_RNK2_ETC_AREA_RCPTDE": "2026-11-26",
                  "GNRL_RNK2_ETC_AREA_ENDDE": "2026-11-26",
                  "PRZWNER_PRESNATN_DE": "2026-12-02",
                  "CNTRCT_CNCLS_BGNDE": "2026-12-14",
                  "CNTRCT_CNCLS_ENDDE": "2026-12-16",
                  "SPECLT_RDN_EARTH_AT": "Y",
                  "MDAT_TRGET_AREA_SECD": "Y"
                }
                """);
    }

    private static List<ObjectNode> officialMunraeModels() {
        return List.of(
                (ObjectNode) JSON.readTree("""
                        {
                          "HOUSE_MANAGE_NO": "2026000560",
                          "PBLANC_NO": "2026000560",
                          "MODEL_NO": "01",
                          "HOUSE_TY": "084.9409A",
                          "LTTOT_TOP_AMOUNT": "182700",
                          "SPSPLY_HSHLDCO": 59,
                          "SUPLY_HSHLDCO": 51,
                          "INSTT_RECOMEND_HSHLDCO": 11,
                          "MNYCH_HSHLDCO": 11,
                          "NWWDS_HSHLDCO": 16,
                          "OLD_PARNTS_SUPORT_HSHLDCO": 3,
                          "LFE_FRST_HSHLDCO": 7,
                          "NWBB_HSHLDCO": 11,
                          "TRANSR_INSTT_ENFSN_HSHLDCO": 0,
                          "YGMN_HSHLDCO": 0,
                          "ETC_HSHLDCO": 0
                        }
                        """),
                (ObjectNode) JSON.readTree("""
                        {
                          "HOUSE_MANAGE_NO": "2026000560",
                          "PBLANC_NO": "2026000560",
                          "MODEL_NO": "02",
                          "HOUSE_TY": "084.9708B",
                          "LTTOT_TOP_AMOUNT": "178500",
                          "SPSPLY_HSHLDCO": 29,
                          "SUPLY_HSHLDCO": 25,
                          "INSTT_RECOMEND_HSHLDCO": 5,
                          "MNYCH_HSHLDCO": 5,
                          "NWWDS_HSHLDCO": 8,
                          "OLD_PARNTS_SUPORT_HSHLDCO": 2,
                          "LFE_FRST_HSHLDCO": 4,
                          "NWBB_HSHLDCO": 5,
                          "TRANSR_INSTT_ENFSN_HSHLDCO": 0,
                          "YGMN_HSHLDCO": 0,
                          "ETC_HSHLDCO": 0
                        }
                        """),
                (ObjectNode) JSON.readTree("""
                        {
                          "HOUSE_MANAGE_NO": "2026000560",
                          "PBLANC_NO": "2026000560",
                          "MODEL_NO": "03",
                          "HOUSE_TY": "084.9894C",
                          "LTTOT_TOP_AMOUNT": "177500",
                          "SPSPLY_HSHLDCO": 29,
                          "SUPLY_HSHLDCO": 25,
                          "INSTT_RECOMEND_HSHLDCO": 5,
                          "MNYCH_HSHLDCO": 5,
                          "NWWDS_HSHLDCO": 8,
                          "OLD_PARNTS_SUPORT_HSHLDCO": 2,
                          "LFE_FRST_HSHLDCO": 4,
                          "NWBB_HSHLDCO": 5,
                          "TRANSR_INSTT_ENFSN_HSHLDCO": 0,
                          "YGMN_HSHLDCO": 0,
                          "ETC_HSHLDCO": 0
                        }
                        """)
        );
    }
}
