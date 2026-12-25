package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeMapper;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemAnalysisState;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemEligibilityStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpService;
import org.junit.jupiter.api.BeforeEach;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 이슈 #404: 청약홈 본청약 수집 시 민영 아파트 주택 유형(PRIVATE_APT) 저장·기존 행 보강·보존·판정 보류를 검증합니다.
 * 실제 매퍼·저장·자격·가점·요약·추천 코드를 사용하고 외부 청약홈 클라이언트만 대역으로 둡니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class CollectedHousingTypeIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String PROFILE = """
            {"maritalStatus":"SINGLE","applyingWith":"ALONE",
             "birthDate":"1990-01-01","isHouseholder":true,"ownsHome":false,"ownedHomePreviously":false,
             "householdSize":1,"childCount":0,"householdMembersComplete":true,"householdOwnedHomeCount":0,
             "ownedHomesComplete":true,"hasWinningHistory":false,"hasDisqualifiedWinCancellation":false,
             "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
             "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                "recognizedPaymentCount":24,"recognizedPaymentWon":2400000,"openedOn":"2020-01-01",
                "qualifyingJoinedOn":"2020-01-01","depositWon":3000000,"wasUsedForWinning":false}}
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> "http://localhost:8080");
    }

    @Autowired DataSource dataSource;
    @Autowired CheongyakHomeMapper mapper;
    @Autowired AnnouncementImportService importService;
    @Autowired MemberEligibilityService eligibilityService;
    @Autowired MemberProfileService profileService;
    @Autowired PersonalizationMvpService personalizationService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clearTables() {
        jdbc.update("delete from announcement_schedule");
        jdbc.update("delete from housing_model_supply");
        jdbc.update("delete from housing_model");
        jdbc.update("delete from announcement_supply");
        jdbc.update("delete from notice_complex");
        jdbc.update("delete from announcement");
        jdbc.update("delete from announcement_import_batch");
    }

    /** 1. 빈 DB에서 청약홈 본청약을 수집하면 세 코드가 맞을 때만 PRIVATE_APT로 저장됩니다. */
    @Test
    void collectsPrivateAptHousingTypeIntoEmptyDatabase() {
        // Given: 민영 분양 APT(01/01/0) 1건과 국민주택(01/03/0) 1건을 돌려주는 대역 클라이언트
        JsonNode privateRow = noticeRow("2026000901", "2026000901", "민영 분양 아파트", "01", "01", "0",
                "2026-12-01", "2026-12-20", "2026-12-30");
        JsonNode nationalRow = noticeRow("2026000902", "2026000902", "국민 분양 아파트", "01", "03", "0",
                "2026-12-01", "2026-12-20", "2026-12-30");
        CheongyakHomeClient client = stubMainClient(
                List.of(privateRow, nationalRow),
                Map.of(
                        "2026000901", List.of(modelRow("2026000901", "2026000901", "01", 30)),
                        "2026000902", List.of(modelRow("2026000902", "2026000902", "01", 20))
                ));
        AnnouncementSyncJob job = new AnnouncementSyncJob(
                client, mapper, importService, Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC));

        // When: 청약홈 본청약 수집을 실행한다.
        job.sync(seoulScope(), List.of());

        // Then: 민영 분양 APT는 PRIVATE_APT, 국민주택은 UNKNOWN으로 저장된다.
        Map<String, Object> privateStored = storedAnnouncement("CHEONGYAKHOME", "2026000901", "2026000901");
        Map<String, Object> nationalStored = storedAnnouncement("CHEONGYAKHOME", "2026000902", "2026000902");
        assertThat(privateStored).containsEntry("housing_classification", "PRIVATE")
                .containsEntry("housing_type", "PRIVATE_APT")
                .containsEntry("recruitment_type", "MAIN")
                .containsEntry("revision", 1L);
        assertThat(nationalStored).containsEntry("housing_classification", "NATIONAL")
                .containsEntry("housing_type", "UNKNOWN")
                .containsEntry("recruitment_type", "MAIN")
                .containsEntry("revision", 1L);
    }

    /** 2. 이미 UNKNOWN으로 저장된 기존 행을 재수집하면 PRIVATE_APT로 채워지고 지문·revision은 그대로입니다. */
    @Test
    void fillsUnknownHousingTypeWithoutChangingFingerprintOrRevision() {
        // Given: 코드가 없던 첫 수집으로 housing_type=UNKNOWN이 저장된 기존 행
        JsonNode initialRow = noticeRow("2026000910", "2026000910", "기존 수집 민영 공고", null, "01", null,
                "2026-12-01", "2026-12-20", "2026-12-30");
        JsonNode model = modelRow("2026000910", "2026000910", "01", 40);
        CheongyakHomeClient initialClient = stubMainClient(List.of(initialRow), Map.of("2026000910", List.of(model)));
        new AnnouncementSyncJob(initialClient, mapper, importService,
                Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC)).sync(seoulScope(), List.of());

        Map<String, Object> before = storedAnnouncement("CHEONGYAKHOME", "2026000910", "2026000910");
        assertThat(before).containsEntry("housing_type", "UNKNOWN").containsEntry("revision", 1L);
        String beforeFingerprint = (String) before.get("notice_fingerprint");

        // When: 같은 내용에 원천 코드(01/01/0)가 포함된 응답으로 재수집한다.
        JsonNode refreshedRow = noticeRow("2026000910", "2026000910", "기존 수집 민영 공고", "01", "01", "0",
                "2026-12-01", "2026-12-20", "2026-12-30");
        CheongyakHomeClient refreshedClient = stubMainClient(
                List.of(refreshedRow), Map.of("2026000910", List.of(model)));
        var result = new AnnouncementSyncJob(refreshedClient, mapper, importService,
                Clock.fixed(Instant.parse("2026-12-10T01:00:00Z"), ZoneOffset.UTC)).sync(seoulScope(), List.of());

        // Then: housing_type은 PRIVATE_APT로 채워지고, notice_fingerprint와 revision은 바뀌지 않는다.
        Map<String, Object> after = storedAnnouncement("CHEONGYAKHOME", "2026000910", "2026000910");
        assertThat(after).containsEntry("housing_type", "PRIVATE_APT")
                .containsEntry("notice_fingerprint", beforeFingerprint)
                .containsEntry("revision", 1L);
        assertThat(result.revised()).isZero();
        assertThat(result.unchanged()).isEqualTo(1);
    }

    /** 3. 문래 표본·LH·잔여세대의 기존 주택 유형은 보존하고, 본청약 민영이 임대로 바뀌면 UNKNOWN과 revision을 갱신합니다. */
    @Test
    void preservesExistingHousingTypesAndRevisesWhenCodeChangesToRental() {
        // Given: 문래 표본(PRIVATE_APT), LH(PUBLIC_SALE), 잔여세대(PRIVATE_APT, REMAINING)가 DB에 있다.
        var fixture = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        fixture.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        fixture.execute(dataSource);
        String munraeBeforeType = jdbc.queryForObject(
                "select housing_type from announcement where id = 1024", String.class);
        long munraeBeforeRevision = jdbc.queryForObject(
                "select revision from announcement where id = 1024", Long.class);
        assertThat(munraeBeforeType).isEqualTo("PRIVATE_APT");

        Notice lhNotice = new Notice(new SourceKey("LH-001", "SEOUL"), "LH 공공분양", "SEOUL",
                LocalDate.of(2026, 12, 1), "https://apply.lh.or.kr/lh-001", "서울시", "NATIONAL", null,
                List.of(new Model("01", "059A", new BigDecimal("59.0"), 500_000_000L, 0, Map.of("SUPLY_HSHLDCO", 10))),
                List.of(), List.of(),
                new RecruitmentMetadata(HousingType.PUBLIC_SALE, RecruitmentType.MAIN, null, null, "20261201001"));
        Notice remainingNotice = new Notice(new SourceKey("REM-001", "REM-001"), "잔여세대 민영", "SEOUL",
                LocalDate.of(2026, 12, 1), "https://www.applyhome.co.kr/rem-001", "서울시", "PRIVATE", null,
                List.of(new Model("01", "084A", new BigDecimal("84.0"), 800_000_000L, 0, Map.of("SUPLY_HSHLDCO", 5))),
                List.of(), List.of(),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.POST_UNRANKED, null, null));
        importService.apply(new AnnouncementBatch("LH", seoulScope(), Instant.parse("2026-12-10T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(lhNotice), List.of()));
        importService.apply(new AnnouncementBatch("CHEONGYAKHOME_REMAINING", seoulScope(),
                Instant.parse("2026-12-10T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount", List.of(new PageEvidence(1, 1, true))),
                List.of(remainingNotice), List.of()));

        // When 1: 문래 표본에 원천 코드가 누락된 응답을 재수집해도 기존 PRIVATE_APT가 유지된다.
        JsonNode munraeMissingCodes = noticeRow("2026000560", "2026000560", "해링턴 플레이스 문래", null, "01", null,
                "2026-11-13", "2026-11-23", "2026-11-25");
        CheongyakHomeClient missingClient = stubMainClient(List.of(munraeMissingCodes),
                Map.of("2026000560", List.of(modelRow("2026000560", "2026000560", "01", 51))));
        new AnnouncementSyncJob(missingClient, mapper, importService,
                Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC)).sync(
                new Scope("seoul-2026-11", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울")),
                List.of());

        assertThat(jdbc.queryForObject("select housing_type from announcement where id = 1024", String.class))
                .isEqualTo("PRIVATE_APT");
        assertThat(jdbc.queryForObject("select revision from announcement where id = 1024", Long.class))
                .isGreaterThanOrEqualTo(munraeBeforeRevision);

        // When 2: LH·잔여세대도 각 유형이 그대로 보존된다.
        assertThat(storedAnnouncement("LH", "LH-001", "SEOUL")).containsEntry("housing_type", "PUBLIC_SALE");
        assertThat(storedAnnouncement("CHEONGYAKHOME_REMAINING", "REM-001", "REM-001"))
                .containsEntry("housing_type", "PRIVATE_APT")
                .containsEntry("recruitment_type", "REMAINING");

        // When 3: 이미 PRIVATE_APT인 본청약 공고의 원천 코드가 임대(RENT_SECD=2)로 바뀌면 UNKNOWN과 revision이 갱신된다.
        JsonNode initialPrivate = noticeRow("2026000920", "2026000920", "임대 정정 공고", "01", "01", "0",
                "2026-12-01", "2026-12-20", "2026-12-30");
        JsonNode changedToRental = noticeRow("2026000920", "2026000920", "임대 정정 공고", "01", "01", "2",
                "2026-12-01", "2026-12-20", "2026-12-30");
        JsonNode model = modelRow("2026000920", "2026000920", "01", 25);
        new AnnouncementSyncJob(stubMainClient(List.of(initialPrivate), Map.of("2026000920", List.of(model))),
                mapper, importService, Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC))
                .sync(seoulScope(), List.of());
        assertThat(storedAnnouncement("CHEONGYAKHOME", "2026000920", "2026000920"))
                .containsEntry("housing_type", "PRIVATE_APT").containsEntry("revision", 1L);

        new AnnouncementSyncJob(stubMainClient(List.of(changedToRental), Map.of("2026000920", List.of(model))),
                mapper, importService, Clock.fixed(Instant.parse("2026-12-10T01:00:00Z"), ZoneOffset.UTC))
                .sync(seoulScope(), List.of());
        assertThat(storedAnnouncement("CHEONGYAKHOME", "2026000920", "2026000920"))
                .containsEntry("housing_type", "UNKNOWN").containsEntry("revision", 2L);
    }

    /** 4. 등록 규칙이 없는 수집 민영 공고는 자격·가점·요약·추천 모두 확정 결과를 내지 않고 보류합니다. */
    @Test
    void unverifiedPrivateAptDefersEligibilityScoreSummaryAndRecommendation() throws Exception {
        // Given: 등록된 공고 규칙이 없는 민영 분양 APT를 오늘 기준 접수 예정 상태로 수집한다.
        LocalDate noticeDate = LocalDate.of(2026, 12, 1);
        LocalDate receiptStart = LocalDate.now().plusDays(1);
        LocalDate receiptEnd = LocalDate.now().plusDays(5);
        JsonNode row = noticeRow("2026000930", "2026000930", "규칙 미등록 민영 아파트", "01", "01", "0",
                noticeDate.toString(), receiptStart.toString(), receiptEnd.toString());
        JsonNode model = modelRow("2026000930", "2026000930", "01", 30);
        new AnnouncementSyncJob(stubMainClient(List.of(row), Map.of("2026000930", List.of(model))),
                mapper, importService, Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC))
                .sync(seoulScope(), List.of());

        long announcementId = jdbc.queryForObject(
                "select id from announcement where house_manage_no = '2026000930'", Long.class);
        long supplyId = jdbc.queryForObject(
                "select id from announcement_supply where announcement_id = ? and type = 'GENERAL'",
                Long.class, announcementId);
        long modelId = jdbc.queryForObject(
                "select id from housing_model where announcement_id = ?", Long.class, announcementId);
        var member = createMemberWithProfile();

        // When: 회원 자격 분석, 가점, 요약, 추천 검색을 실행한다.
        var eligibility = eligibilityService.analyzeSupply(member, announcementId, supplyId, modelId);
        var score = eligibilityService.score(member, announcementId, supplyId);
        var summary = eligibilityService.summarize(member);
        var recommendation = personalizationService.search(member, new DiscoveryQuery(
                DiscoveryScope.ALL, null, null, null, null, null, null, null, null, null, null, null, 0, 20));

        // Then: 자격은 RULE_NOT_VERIFIED 보류이며 충족·미충족이 아니다.
        assertThat(eligibility.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(eligibility.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(eligibility.noticeRuleSetKey()).isNull();

        // 가점: 확정 점수(CALCULATED)가 아니라 NEEDS_REVIEW 보류 + RULE_NOT_VERIFIED 힌트
        assertThat(score.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(score.ruleVersion()).isNull();
        assertThat(score.improvementHints()).extracting("conditionCode").contains("RULE_NOT_VERIFIED");

        // 요약: MAIN 그룹에 보류(needsReview=1)로만 집계되고 확정 충족·미충족은 0
        var mainGroup = summary.groups().stream()
                .filter(g -> g.type() == AnalysisGroupType.MAIN).findFirst().orElseThrow();
        assertThat(mainGroup.total()).isEqualTo(1);
        assertThat(mainGroup.met()).isZero();
        assertThat(mainGroup.notMet()).isZero();
        assertThat(mainGroup.needsReview()).isEqualTo(1);

        // 추천: 확정 ELIGIBLE/INELIGIBLE이 아니라 보류(NEEDS_REVIEW, NOTICE_RULE_CHECK_NEEDED)
        assertThat(recommendation.items()).singleElement().satisfies(item -> {
            assertThat(item.eligibilityStatus()).isEqualTo(MatchItemEligibilityStatus.NEEDS_REVIEW);
            assertThat(item.analysisState()).isEqualTo(MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED);
        });
    }

    private AnalysisIdentity.Member createMemberWithProfile() throws Exception {
        long id = jdbc.queryForObject(
                "insert into member (created_at, updated_at) values (now(), now()) returning id", Long.class);
        profileService.replaceProfile(id, new MemberProfileService.ProfileUpdate(null, 1, false, JSON.readTree(PROFILE)));
        return new AnalysisIdentity.Member(id);
    }

    private Map<String, Object> storedAnnouncement(String source, String houseManageNo, String noticeNo) {
        return jdbc.queryForMap("""
                select housing_classification, housing_type, recruitment_type, notice_fingerprint, revision
                from announcement where source = ? and house_manage_no = ? and notice_no = ?
                """, source, houseManageNo, noticeNo);
    }

    private static Scope seoulScope() {
        return new Scope("seoul-2026-12", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
    }

    private static CheongyakHomeClient stubMainClient(List<JsonNode> announcements, Map<String, List<JsonNode>> modelsByKey) {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        when(client.fetchAnnouncements(any(), any(), eq("서울"), eq(1)))
                .thenReturn(new RawPage(1, true, announcements.size(), announcements));
        modelsByKey.forEach((key, rows) -> when(client.fetchModels(eq(key), eq(key), eq(1)))
                .thenReturn(new RawPage(1, true, rows.size(), rows)));
        when(client.fetchAnnouncements(any(), any(), any(), anyInt())).thenAnswer(invocation -> {
            int page = invocation.getArgument(3);
            if (page == 1 && "서울".equals(invocation.getArgument(2))) {
                return new RawPage(1, true, announcements.size(), announcements);
            }
            return new RawPage(page, true, 0, List.of());
        });
        return client;
    }

    private static JsonNode noticeRow(String houseManageNo, String noticeNo, String title,
                                      String houseSecd, String houseDtlSecd, String rentSecd,
                                      String noticeDate, String receiptStart, String receiptEnd) {
        var node = JSON.createObjectNode();
        node.put("HOUSE_MANAGE_NO", houseManageNo);
        node.put("PBLANC_NO", noticeNo);
        node.put("HOUSE_NM", title);
        node.put("SUBSCRPT_AREA_CODE_NM", "서울");
        node.put("RCRIT_PBLANC_DE", noticeDate);
        node.put("PBLANC_URL", "https://www.applyhome.co.kr/ai/aia/selectAPTLttotPblancDetail.do?id=" + noticeNo);
        node.put("HSSPLY_ADRES", "서울특별시 영등포구 테스트로 1");
        if (houseSecd != null) {
            node.put("HOUSE_SECD", houseSecd);
        }
        if (houseDtlSecd != null) {
            node.put("HOUSE_DTL_SECD", houseDtlSecd);
        }
        if (rentSecd != null) {
            node.put("RENT_SECD", rentSecd);
        }
        node.put("RCEPT_BGNDE", receiptStart);
        node.put("RCEPT_ENDDE", receiptEnd);
        node.put("GNRL_RNK1_CRSPAREA_RCPTDE", receiptStart);
        node.put("GNRL_RNK1_CRSPAREA_ENDDE", receiptEnd);
        return node;
    }

    private static JsonNode modelRow(String houseManageNo, String noticeNo, String modelNo, int generalCount) {
        var node = JSON.createObjectNode();
        node.put("HOUSE_MANAGE_NO", houseManageNo);
        node.put("PBLANC_NO", noticeNo);
        node.put("MODEL_NO", modelNo);
        node.put("HOUSE_TY", "084.9900A");
        node.put("LTTOT_TOP_AMOUNT", "120000");
        node.put("SPSPLY_HSHLDCO", 0);
        node.put("SUPLY_HSHLDCO", generalCount);
        return node;
    }
}
