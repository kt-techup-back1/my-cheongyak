package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementScoreIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        FirstIntegrationTest.configure(registry, POSTGRES, true);
    }

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
        new JdbcTemplate(dataSource).update("update announcement set housing_type = 'PRIVATE_APT' where id = 1024");
    }

    @LocalServerPort int port;
    @MockitoSpyBean Clock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired MemberEligibilityService service;

    @Test
    void scoreSeparatesConfirmedTotalAndPartialPoints() throws Exception {
        // Given: 문래 공고일에 무주택 6년, 부양가족 0명이고 통장 인정 가입일만 미확인이다.
        at("2026-12-18T15:00:00Z"); // 2026-12-19 00:00 KST, approved score sample input
        long member = insertMember();
        jdbc.update("update member_profile set account_qualifying_joined_on = null where member_id = ?", member);

        // When: 다른 회원의 완전한 프로필이 있어도 요청자의 답변만 사용한다.
        long other = insertMember();
        var result = score(member, 1024, 2050, 200);

        // Then: 무주택 14점과 부양가족 5점만 확인된다.
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").asInt()).isEqualTo(19);
        assertThat(result.required("scoreCompleteness").asString()).isEqualTo("PARTIAL");
        assertThat(result.required("missingItemCodes").values()).extracting(JsonNode::asString)
                .containsExactly("POINT-ACCOUNT");
        assertThat(result.required("assumedCurrentStateGroups").values()).extracting(JsonNode::asString)
                .contains("HOUSEHOLD").doesNotContain("SUBSCRIPTION");
        assertThat(result.required("improvementHints").values()).extracting(n -> n.required("conditionCode").asString())
                .contains("POINT-ACCOUNT");
        assertThat(score(other, 1024, 2050, 200).required("totalPoints").asInt()).isEqualTo(26);
    }

    @Test
    void reportsMissingAccountInputAndUnverifiedNoticeRuleTogether() throws Exception {
        // Given: 인정 가입일이 누락됐고 문래 공고 원문도 검증된 규칙 버전과 달라졌다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set account_qualifying_joined_on=null where member_id=?", member);
        String fingerprint = jdbc.queryForObject("select notice_fingerprint from announcement where id=1024", String.class);
        jdbc.update("update announcement set notice_fingerprint='fixture:unverified' where id=1024");
        JsonNode result;
        try {
            // When: 변경된 공고의 일반공급 가점을 분석한다.
            result = score(member, 1024, 2050, 200);
        } finally {
            jdbc.update("update announcement set notice_fingerprint=? where id=1024", fingerprint);
        }

        // Then: 입력 부족과 규칙 미확인을 각각 안내하고 확인된 항목의 부분 점수만 유지한다.
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("ruleVersion").isNull()).isTrue();
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").asInt()).isEqualTo(19);
        assertThat(result.required("missingItemCodes").values()).extracting(JsonNode::asString)
                .containsExactly("POINT-ACCOUNT");
        assertThat(result.required("improvementHints").values()).as(result.toPrettyString())
                .allSatisfy(h -> assertThat(h.required("summary").asString()).isNotBlank())
                .extracting(h -> h.required("conditionCode").asString())
                .contains("POINT-ACCOUNT", "RULE_NOT_VERIFIED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"noticeDate", "officialUrl", "housingClassification", "recruitmentType"})
    void reportsMissingAccountInputAndMissingNoticeEvidenceTogether(String missingField) throws Exception {
        // Given: 활성 공고의 근거 한 가지가 미확인이고 회원의 통장 인정 가입일도 누락됐다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set account_qualifying_joined_on=null where member_id=?", member);
        var notice = jdbc.queryForMap("""
                select notice_date, official_url, housing_classification, recruitment_type from announcement where id=1024
                """);
        jdbc.update(switch (missingField) {
            case "noticeDate" -> "update announcement set notice_date=null where id=1024";
            case "officialUrl" -> "update announcement set official_url=null where id=1024";
            case "housingClassification" -> "update announcement set housing_classification='UNKNOWN' where id=1024";
            case "recruitmentType" -> "update announcement set recruitment_type='UNKNOWN' where id=1024";
            default -> throw new IllegalArgumentException(missingField);
        });
        JsonNode result;
        try {
            // When: 공고 근거가 불완전한 일반공급을 분석한다.
            result = score(member, 1024, 2050, 200);
        } finally {
            jdbc.update("""
                    update announcement set notice_date=?, official_url=?, housing_classification=?, recruitment_type=?
                    where id=1024
                    """, notice.get("notice_date"), notice.get("official_url"),
                    notice.get("housing_classification"), notice.get("recruitment_type"));
        }

        // Then: 점수를 추정하지 않고 사용자 입력과 공고 근거에 대한 안내를 각각 제공한다.
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("missingItemCodes").values()).extracting(JsonNode::asString)
                .containsExactly("POINT-ACCOUNT");
        if ("noticeDate".equals(missingField)) {
            assertThat(result.required("referenceDate").isNull()).isTrue();
        }
        if (!"officialUrl".equals(missingField)) {
            assertThat(result.required("partialConfirmedPoints").isNull()).isTrue();
        }
        assertThat(result.required("improvementHints").values()).as(result.toPrettyString())
                .allSatisfy(h -> assertThat(h.required("summary").asString()).isNotBlank())
                .extracting(h -> h.required("conditionCode").asString())
                .contains("POINT-ACCOUNT", "MISSING_NOTICE_EVIDENCE")
                .doesNotContain("RULE_NOT_VERIFIED");
    }

    @Test
    void usesNoticeDateAndKeepsProfileScoreIndependent() throws Exception {
        at("2026-12-18T15:00:00Z");
        long member = insertMember();
        var caller = new AnalysisIdentity.Member(member);
        var basic = service.profileScore(caller);
        assertThat(basic.totalPoints()).isEqualTo(27);

        var general = score(member, 1024, 2050, 200);
        assertThat(general.required("referenceDate").asString()).isEqualTo("2026-11-13");
        assertThat(general.required("totalPoints").asInt()).isEqualTo(26);
        assertThat(general.required("scoreCompleteness").asString()).isEqualTo("CONFIRMED");
        assertThat(general.required("partialConfirmedPoints").isNull()).isTrue();
        assertThat(general.required("officialUrl").asString()).startsWith("https://");
        assertThat(general.required("ruleVersion").asString()).isNotBlank();
        assertThat(general.required("assumedCurrentStateGroups").values()).extracting(JsonNode::asString)
                .contains("HOUSEHOLD", "SUBSCRIPTION");
        assertApprovedScoreExample(general);

        var multiChild = score(member, 1024, 2052, 200);
        assertThat(multiChild.required("status").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(multiChild.required("notApplicableReason").asString()).isNotBlank();
        assertThat(multiChild.required("totalPoints").isNull()).isTrue();
        assertThat(multiChild.required("items").values()).isEmpty();
        assertThat(service.profileScore(caller)).isEqualTo(basic);
    }

    @ParameterizedTest(name = "{0} / {1} 일반공급에 민영 84점 가점표를 적용하지 않는다")
    @CsvSource({
            "PRIVATE_APT, REMAINING, POST_UNRANKED, 잔여세대",
            "OFFICETEL_URBAN, MAIN,, 오피스텔",
            "PUBLIC_SALE, MAIN,, 국민주택",
            "HAPPY_RENTAL, MAIN,, 임대주택",
            "NATIONAL_RENTAL, MAIN,, 임대주택",
            "PURCHASE_RENTAL, MAIN,, 임대주택",
            "JEONSE_RENTAL, MAIN,, 임대주택"
    })
    void excludesNonScoringGeneralSupplies(String housing, String recruitment, String remaining,
                                           String reasonKeyword) throws Exception {
        // Given: 일반공급의 주택 유형 또는 모집 유형만 바꾸고 회원의 기본 가점은 유지한다.
        long member = confirmedGeneralApplicant();
        var caller = new AnalysisIdentity.Member(member);
        var basic = service.profileScore(caller);
        assertThat(basic.totalPoints()).isNotNull();
        var original = jdbc.queryForMap("""
                select housing_type, recruitment_type, remaining_supply_kind from announcement where id=1024
                """);
        String update = """
                update announcement set housing_type=?, recruitment_type=?, remaining_supply_kind=? where id=1024
                """;
        jdbc.update(update, housing, recruitment, remaining);
        JsonNode result;
        try {
            // When
            result = score(member, 1024, 2050, 200);
        } finally {
            jdbc.update(update, original.get("housing_type"), original.get("recruitment_type"),
                    original.get("remaining_supply_kind"));
        }

        // Then: 공고별 가점은 미적용 사유만 안내하고 기본 가점은 바뀌지 않는다.
        assertExcludedFromPoints(result);
        assertThat(result.required("notApplicableReason").asString()).contains(reasonKeyword);
        assertThat(service.profileScore(caller)).isEqualTo(basic);
    }

    @ParameterizedTest
    @ValueSource(longs = {2052L, 2053L})
    void keepsNonScoringSupplyNotApplicableWithoutNoticeDate(long supplyId) throws Exception {
        // Given: 문래 다자녀(2052)·신혼부부(2053) 특별공급은 공급 유형만으로 민영 84점표 미적용이 확인된다.
        long member = confirmedGeneralApplicant();
        var noticeDate = jdbc.queryForObject("select notice_date from announcement where id=1024", LocalDate.class);
        jdbc.update("update announcement set notice_date=null where id=1024");
        JsonNode result;
        try {
            // When: 공고일이 누락된 활성 공고의 가점을 분석한다.
            result = score(member, 1024, supplyId, 200);
        } finally {
            jdbc.update("update announcement set notice_date=? where id=1024", noticeDate);
        }

        // Then: 기준일을 임의로 채우지 않고 가점제 미적용 사유를 반환한다.
        assertThat(result.required("referenceDate").isNull()).isTrue();
        assertExcludedFromPoints(result);
    }

    @Test
    void rejectsSupplyFromAnotherAnnouncement() throws Exception {
        score(insertMember(), 1026, 2050, 404);
    }

    @Test
    void futureNoticeNeedsReviewEvenWhenAllPointsCanBeCalculated() throws Exception {
        at("2026-11-12T14:59:59Z");
        var result = score(insertMember(), 1024, 2050, 200);
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("scoreCompleteness").asString()).isEqualTo("CONFIRMED");
        assertThat(result.required("rank").asString()).isEqualTo("UNKNOWN");
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .contains("FUTURE_REFERENCE_DATE");
    }

    @Test
    void excludesOneHomeHouseholdFromPointsButKeepsFirstRank() throws Exception {
        // Given: 규제지역 문래 공고일에 신청자 세대가 예외에 해당하지 않는 아파트 한 채를 보유한다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set owns_home=true, household_owned_home_count=1 where member_id=?", member);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, asset_kind, housing_kind,
                    exclusive_area_m2, acquisition_reason, acquired_on)
                values (?, 'home', 0, 'APPLICANT', 'HOUSE', 'APARTMENT', 90, 'PURCHASE', '2023-01-01')
                """, member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 06-2 §7 제28조제6항에 따라 1순위는 유지하고 가점제에서 제외한다.
        assertThat(result.required("rank").asString()).isEqualTo("FIRST");
        assertExcludedFromPoints(result);
    }

    @Test
    void excludesHouseholdWithPointWinWithinTwoYearsOfNotice() throws Exception {
        // Given: 공고일 기준 2년에서 하루 모자란 가점제 당첨 이력이 있고 재당첨 제한은 종료됐다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set has_winning_history=true where member_id=?", member);
        jdbc.update("""
                insert into member_winning_record (member_id, owner_role, won_on, supply_category,
                    special_supply_exemption_type, rewinning_restriction_until)
                values (?, 'APPLICANT', '2024-11-14', 'GENERAL_POINT', 'NONE', '2025-11-14')
                """, member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 문래의 5년 내 당첨에 따른 순위 제한과 제28조제6항의 가점제 제외를 각각 검증한다.
        assertThat(result.required("rank").asString()).isEqualTo("SECOND");
        assertExcludedFromPoints(result);
    }

    private long confirmedGeneralApplicant() {
        at("2026-11-12T15:00:00Z");
        long member = insertMember();
        jdbc.update("""
                update member_profile set household_confirmed_on='2026-11-13', housing_confirmed_on='2026-11-13',
                    subscription_confirmed_on='2026-11-13' where member_id=?
                """, member);
        return member;
    }

    private static void assertExcludedFromPoints(JsonNode result) {
        assertThat(result.required("status").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(result.required("notApplicableReason").asString()).isNotBlank();
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").isNull()).isTrue();
        assertThat(result.required("items").values()).isEmpty();
    }

    @Test
    void reportsOneDaySubscriptionGapAndEstimatedEligibilityDate() throws Exception {
        // Given: 문래 일반공급 1순위는 공고일(2026-11-13) 기준 인정 가입기간 24개월이 필요하다.
        long member = confirmedGeneralApplicant();
        jdbc.update("""
                update member_profile set account_opened_on='2024-01-01',
                    account_qualifying_joined_on='2024-11-14' where member_id=?
                """, member);

        // When: 개설일과 달리 인정 가입일 기준으로는 하루 부족하다.
        var result = score(member, 1024, 2050, 200);

        // Then: 현재 순위는 2순위로 유지하고 가입기간 요건의 예상 충족일만 안내한다.
        assertThat(result.required("rank").asString()).isEqualTo("SECOND");
        assertOneDaySubscriptionGap(result);
    }

    private static void assertOneDaySubscriptionGap(JsonNode result) {
        assertThat(result.required("improvementHints").values()).as(result.toPrettyString())
                .filteredOn(h -> "SUBSCRIPTION_ACCOUNT_PERIOD".equals(h.required("conditionCode").asString()))
                .singleElement().satisfies(h -> {
                    assertThat(h.required("summary").asString()).contains("1일");
                    assertThat(h.required("estimatedEligibleOn").asString()).isEqualTo("2026-11-14");
                });
    }

    @Test
    void omitsSubscriptionGapOnExactTwoYearAnniversary() throws Exception {
        // Given: 문래 공고일 당일에 가입기간 24개월을 채운다.
        long member = confirmedGeneralApplicant();
        jdbc.update("""
                update member_profile set account_opened_on='2024-11-13',
                    account_qualifying_joined_on='2024-11-13' where member_id=?
                """, member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 이미 충족한 기간에 대한 부족 안내는 없다.
        assertThat(result.required("rank").asString()).isEqualTo("FIRST");
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .doesNotContain("SUBSCRIPTION_ACCOUNT_PERIOD");
    }

    @Test
    void doesNotEstimateSubscriptionDateFromOpeningDateAlone() throws Exception {
        // Given: 통장 개설일은 있으나 인정 가입일은 확인되지 않았다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set account_qualifying_joined_on=null where member_id=?", member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 추가 입력을 안내하고 예상 충족일을 추정하지 않는다.
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .contains("POINT-ACCOUNT").doesNotContain("SUBSCRIPTION_ACCOUNT_PERIOD");
        assertThat(result.required("improvementHints").values())
                .filteredOn(h -> "POINT-ACCOUNT".equals(h.required("conditionCode").asString()))
                .allSatisfy(h -> assertThat(h.path("estimatedEligibleOn").isMissingNode()
                        || h.path("estimatedEligibleOn").isNull()).isTrue());
    }

    @Test
    void reportsOneDaySeoulResidenceGapWithoutChangingFirstRank() throws Exception {
        // Given: 문래 공고일(2026-11-13)에 서울 계속 거주 2년 요건을 채우려면 하루가 더 필요하다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set continuous_sido_since='2024-11-14' where member_id=?", member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 지역 우선 요건의 부족 일수와 예상 충족일을 안내하고 일반공급 순위는 유지한다.
        assertThat(result.required("rank").asString()).isEqualTo("FIRST");
        assertOneDaySeoulResidenceGap(result);
    }

    @Test
    void reportsCommonResidenceGapWhenModelRanksDiffer() throws Exception {
        // Given: 서울 계속 거주는 하루 부족하고 한 주택형만 검증된 예치금 기준(85㎡ 이하)을 벗어난다.
        long member = confirmedGeneralApplicant();
        var caller = new AnalysisIdentity.Member(member);
        jdbc.update("update member_profile set continuous_sido_since='2024-11-14' where member_id=?", member);
        var area = jdbc.queryForObject("select exclusive_area_m2 from housing_model where id=3103", java.math.BigDecimal.class);
        jdbc.update("update housing_model set exclusive_area_m2=85.0001 where id=3103");
        JsonNode result;
        try {
            assertThat(service.analyzeSupply(caller, 1024, 2050, 3101L).rankGroup()).isEqualTo("FIRST");
            assertThat(service.analyzeSupply(caller, 1024, 2050, 3103L).rankGroup()).isEqualTo("UNKNOWN");

            // When: 주택형을 지정하지 않고 같은 일반공급의 가점을 분석한다.
            result = score(member, 1024, 2050, 200);
        } finally {
            jdbc.update("update housing_model set exclusive_area_m2=? where id=3103", area);
        }

        // Then: 공통 순위는 확정하지 않아도 모든 주택형에 공통인 거주기간 안내는 한 번 제공한다.
        assertThat(result.required("rank").asString()).isEqualTo("UNKNOWN");
        assertOneDaySeoulResidenceGap(result);
    }

    private static void assertOneDaySeoulResidenceGap(JsonNode result) {
        assertThat(result.required("improvementHints").values())
                .filteredOn(h -> "REGIONAL_RESIDENCE_PRIORITY".equals(h.required("conditionCode").asString()))
                .singleElement().satisfies(h -> {
                    assertThat(h.required("summary").asString()).contains("1일");
                    assertThat(h.required("estimatedEligibleOn").asString()).isEqualTo("2026-11-14");
                });
    }

    @Test
    void omitsResidenceGapOnExactTwoYearAnniversary() throws Exception {
        // Given: 문래 공고일 당일 서울 계속 거주 2년을 채운다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set continuous_sido_since='2024-11-13' where member_id=?", member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 이미 충족된 지역 우선 요건에는 부족 안내가 없다.
        assertThat(result.required("rank").asString()).isEqualTo("FIRST");
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .doesNotContain("REGIONAL_RESIDENCE_PRIORITY");
    }

    @Test
    void doesNotEstimatePriorityDateWithoutResidenceStart() throws Exception {
        // Given: 현재 서울 거주만 확인되고 계속 거주 시작일은 미입력이다.
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set continuous_sido_since=null where member_id=?", member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 시작일을 확인하기 전에는 지역 우선 요건 충족일을 추정하지 않는다.
        assertNoPriorityDate(result);
    }

    @Test
    void doesNotUseGyeonggiResidenceToEstimateSeoulPriorityDate() throws Exception {
        // Given: 경기 거주기간은 서울 계속 거주기간에 포함되지 않는다.
        long member = confirmedGeneralApplicant();
        jdbc.update("""
                update member_profile set current_sido_code='41', continuous_sido_code='41',
                    continuous_sido_since='2024-11-14' where member_id=?
                """, member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 경기 거주 시작일로 서울 우선공급 예상 충족일을 계산하지 않는다.
        assertNoPriorityDate(result);
    }

    private static void assertNoPriorityDate(JsonNode result) {
        assertThat(result.required("improvementHints").values())
                .filteredOn(h -> "REGIONAL_RESIDENCE_PRIORITY".equals(h.required("conditionCode").asString()))
                .allSatisfy(h -> assertThat(h.path("estimatedEligibleOn").isMissingNode()
                        || h.path("estimatedEligibleOn").isNull()).isTrue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-11-13", "2026-11-14"})
    void reportsActiveRewinningRestrictionEnd(LocalDate until) throws Exception {
        // Given: 제54조 재당첨 제한이 문래 공고일 당일 또는 다음 날까지 적용된다.
        long member = applicantWithRewinningRestriction(until);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 청약홈에서 확인한 제한 종료일을 안내한다.
        assertRewinningRestrictionEnd(result, until);
    }

    @ParameterizedTest(name = "세대 확인일 {0}, 공고일 2026-11-13에도 확정된 재당첨 제한 종료일을 안내한다")
    @ValueSource(strings = {"2026-11-12", "2026-11-14"})
    void reportsConfirmedRewinningEndWhenHouseholdConfirmationDiffers(LocalDate confirmedOn) throws Exception {
        // Given: 세대 확인일은 공고 전날 또는 다음 날이고, 제한 종료일은 당첨 이력에 확정돼 있다.
        var until = LocalDate.of(2026, 11, 14);
        long member = applicantWithRewinningRestriction(until);
        at("2026-11-13T15:00:00Z"); // 한국 시각 11월 14일 자정
        jdbc.update("update member_profile set household_confirmed_on=? where member_id=?", confirmedOn, member);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 세대 정보의 추정 여부와 관계없이 공고일에 유효한 제한의 종료일을 안내한다.
        assertThat(result.required("referenceDate").asString()).isEqualTo("2026-11-13");
        assertRewinningRestrictionEnd(result, until);
    }

    private static void assertRewinningRestrictionEnd(JsonNode result, LocalDate until) {
        assertThat(result.required("improvementHints").values())
                .filteredOn(h -> "REWINNING_RESTRICTION".equals(h.required("conditionCode").asString()))
                .singleElement().satisfies(h -> assertThat(h.required("summary").asString())
                        .contains("재당첨", until.toString()));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "2026-11-12")
    void omitsRewinningEndWhenUnknownOrExpired(LocalDate until) throws Exception {
        // Given: 종료일이 미입력이거나 공고일 전날에 제한이 끝났다.
        long member = applicantWithRewinningRestriction(until);

        // When
        var result = score(member, 1024, 2050, 200);

        // Then: 현재 적용되는 제한으로 단정하거나 날짜를 추정하지 않는다.
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .doesNotContain("REWINNING_RESTRICTION");
    }

    private long applicantWithRewinningRestriction(LocalDate until) {
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set has_winning_history=true where member_id=?", member);
        jdbc.update("""
                insert into member_winning_record (member_id, owner_role, won_on, supply_category,
                    special_supply_exemption_type, rewinning_restriction_until)
                values (?, 'APPLICANT', '2020-11-13', 'GENERAL_LOTTERY', 'NONE', ?)
                """, member, until);
        return member;
    }

    @Test
    void reportsCommonRankAndVerifiedDepositGap() throws Exception {
        long member = confirmedGeneralApplicant();
        var first = score(member, 1024, 2050, 200);
        assertThat(first.required("rank").asString()).isEqualTo("FIRST");
        assertThat(first.required("status").asString()).isEqualTo("AVAILABLE");

        jdbc.update("update member_profile set account_deposit_won=2999999 where member_id=?", member);
        var second = score(member, 1024, 2050, 200);
        assertThat(second.required("rank").asString()).isEqualTo("SECOND");
        assertOneWonDepositGap(second);
    }

    private static void assertOneWonDepositGap(JsonNode result) {
        assertThat(result.required("improvementHints").values()).as(result.toPrettyString())
                .filteredOn(h -> "SUBSCRIPTION_ACCOUNT_AMOUNT".equals(h.required("conditionCode").asString()))
                .singleElement().satisfies(h -> {
                    assertThat(h.required("currentValue").asString()).isEqualTo("2999999");
                    assertThat(h.required("targetValue").asString()).isEqualTo("3000000");
                    assertThat(h.required("summary").asString()).contains("1원");
                });
    }

    @Test
    void acceptsValidatedGuestButRejectsAnonymousCaller(@Autowired GuestDraftService drafts,
                                                       @Autowired GuestAnswersValidator validator) throws Exception {
        at("2026-11-12T15:00:00Z");
        var draft = drafts.create(validator.validate(new JsonMapper().readTree("{}")), null);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/announcements/1024/supplies/2050/score"))
                .header("Origin", "http://localhost:8080").POST(HttpRequest.BodyPublishers.noBody());
        var client = HttpClient.newHttpClient();
        assertThat(client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);

        var response = client.send(request.header("Cookie", GuestDraftService.COOKIE_NAME + "=" + draft.token()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var result = new JsonMapper().readTree(response.body());
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").isNull()).isTrue();
        assertThat(result.required("missingItemCodes").values()).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void doesNotScoreCanceledNotice(boolean missingAccountDate) throws Exception {
        long member = confirmedGeneralApplicant();
        if (missingAccountDate) {
            jdbc.update("update member_profile set account_qualifying_joined_on=null where member_id=?", member);
        }
        var result = score(member, 1025, 2059, 200);
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("officialUrl").isNull()).isTrue();
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .doesNotContain("POINT-ACCOUNT", "MISSING_NOTICE_EVIDENCE");
    }

    @Test
    void elderSupplyReportsOneDaySubscriptionGap() throws Exception {
        // Given: 문래 노부모부양 특별공급의 통장 가입기간 24개월을 채우려면 하루가 더 필요하다.
        long member = elderSupplyApplicant();
        jdbc.update("update member_profile set account_qualifying_joined_on='2024-11-14' where member_id=?", member);

        // When
        var result = score(member, 1024, 2054, 200);

        // Then: 가입 인정일 기준 부족 일수와 예상 충족일을 안내한다.
        assertOneDaySubscriptionGap(result);
    }

    @Test
    void elderSupplyReportsOneWonDepositGap() throws Exception {
        // Given: 서울 거주자의 예치금이 문래 노부모부양 공급의 모든 주택형에서 1원 부족하다.
        long member = elderSupplyApplicant();
        jdbc.update("update member_profile set account_deposit_won=2999999 where member_id=?", member);

        // When
        var result = score(member, 1024, 2054, 200);

        // Then: 현재 예치금, 기준액과 부족 금액을 한 번만 안내한다.
        assertOneWonDepositGap(result);
    }

    @Test
    void elderSupplyOmitsAccountHintsAtThresholds() throws Exception {
        // Given: 공고일 기준 가입기간 24개월과 서울 예치금 300만원을 정확히 충족한다.
        long member = elderSupplyApplicant();
        jdbc.update("update member_profile set account_qualifying_joined_on='2024-11-13' where member_id=?", member);

        // When
        var result = score(member, 1024, 2054, 200);

        // Then
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .doesNotContain("SUBSCRIPTION_ACCOUNT_PERIOD", "SUBSCRIPTION_ACCOUNT_AMOUNT");
    }

    private long elderSupplyApplicant() {
        long member = confirmedGeneralApplicant();
        jdbc.update("update member_profile set household_size=2 where member_id=?", member);
        insertDependentParent(member);
        return member;
    }

    @Test
    void elderSupplyKeepsParentAndExcludesSpouseAccountBonus() throws Exception {
        at("2026-11-12T15:00:00Z");
        long member = insertMember();
        jdbc.update("update member_profile set marital_status='MARRIED', household_size=3 where member_id=?", member);
        jdbc.update("""
                insert into member_profile_spouse (member_id, married_on, same_resident_register_as_applicant,
                    birth_date, owns_home, owned_home_previously, has_winning_history, account_has_account,
                    account_type, account_qualifying_joined_on, account_opened_on, account_was_used_for_winning)
                values (?, '2021-01-01', true, '1991-01-01', false, false, false, true,
                    'HOUSING_SUBSCRIPTION_SAVINGS', '2024-11-13', '2024-11-13', false)
                """, member);
        insertDependentParent(member);

        // 무주택 14점, 배우자와 부모 1명 15점, 통장 7점. 일반공급에만 배우자 3점 가산.
        assertThat(score(member, 1024, 2054, 200).required("totalPoints").asInt()).isEqualTo(36);
        assertThat(score(member, 1024, 2050, 200).required("totalPoints").asInt()).isEqualTo(39);
    }

    private void insertDependentParent(long member) {
        jdbc.update("""
                insert into member_household_member (member_id, member_key, sort_order, relationship, birth_date,
                    owns_home, owns_home_previously, joined_household_on, same_resident_register, registered_with,
                    actually_residing_together, is_unmarried, spouse_owns_home, overseas_stay_exceeded)
                values (?, 'parent', 0, 'LINEAL_ASCENDANT', '1956-01-01', false, false, '2023-11-13',
                    true, 'APPLICANT', true, true, false, 'NO')
                """, member);
    }

    @Test
    void holdsHomeScoreWhenDisposalWasAfterNotice() throws Exception {
        at("2026-12-18T15:00:00Z");
        long member = insertMember();
        jdbc.update("update member_profile set owned_home_previously=true, disposed_home_on='2026-11-14' where member_id=?",
                member);
        var result = score(member, 1024, 2050, 200);
        assertThat(result.required("missingItemCodes").values()).extracting(JsonNode::asString)
                .containsExactly("POINT-HOME");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").asInt()).isEqualTo(12);
    }

    private void at(String instant) {
        var zone = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse(instant), zone)).when(clock).withZone(zone);
    }

    private long insertMember() {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with, birth_date,
                    is_householder, owns_home, owned_home_previously, household_members_complete, household_owned_home_count,
                    owned_homes_complete, household_confirmed_on, housing_confirmed_on, subscription_confirmed_on,
                    current_sido_code, continuous_sido_code, continuous_sido_since, overseas_stay_exceeded,
                    account_has_account, account_type, account_qualifying_joined_on, account_opened_on,
                    account_deposit_won, account_was_used_for_winning, has_winning_history, household_size, child_count)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                    '2026-11-12', '2026-11-12', '2026-11-12', '11', '11', '2020-01-01', 'NO',
                    true, 'HOUSING_SUBSCRIPTION_SAVINGS', '2020-12-01', '2020-12-01', 3000000, false, false, 1, 0)
                """, id);
        return id;
    }

    private JsonNode score(long member, long notice, long supply, int expectedStatus) throws Exception {
        String token = FirstIntegrationTest.sessionToken(jdbc, member, "USER");
        var url = "http://localhost:" + port + "/api/v1/announcements/" + notice + "/supplies/" + supply + "/score";
        var request = HttpRequest.newBuilder(URI.create(url)).header("Origin", "http://localhost:8080")
                .header("Authorization", "Bearer " + token).POST(HttpRequest.BodyPublishers.noBody()).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        return new JsonMapper().readTree(response.body());
    }

    private void assertApprovedScoreExample(JsonNode actual) throws Exception {
        var resource = new ClassPathResource("contracts/openapi.yaml");
        JsonNode yaml;
        try (var input = resource.getInputStream()) {
            yaml = new YAMLMapper().readTree(input);
        }
        var pointer = "/paths/~1announcements~1{announcementId}~1supplies~1{supplyId}~1score"
                + "/post/responses/200/content/application~1json/example";
        var approved = yaml.at(pointer);
        var mapper = new JsonMapper();
        var jsonApproved = mapper.readTree(mapper.writeValueAsString(approved));
        assertThat(actual).isEqualTo(jsonApproved);
    }
}
