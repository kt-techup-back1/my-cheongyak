package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.Recruitment;
import kr.co.mycheongyak.housing.application.EligibilitySource.RecruitmentType;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulatedArea;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.housing.application.EligibilitySource.RemainingSupplyKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class RuleSetCatalogTest {
    private static final LocalDate POST_DATE = LocalDate.of(2026, 12, 10);
    private static final String POST_URL = "https://example.org/notice?pblancNo=2026910314";
    private static final String POST_KEY = "NOTICE:2026910314:REMAIN-POST@v1";

    private static EligibilitySource familySource(FamilySupply family, String region, RegulationStatus status) {
        return familySource(family, region, status, LocalDate.of(2026, 12, 10));
    }

    private static EligibilitySource familySource(FamilySupply family, String region, RegulationStatus status,
                                                  LocalDate date) {
        return new EligibilitySource(42, 1, "test-only:family", date,
                "https://example.org/family", region, "ACTIVE", "PRIVATE", null, 2, family.name(), null,
                List.of(), new Recruitment(RecruitmentType.MAIN, null), HousingType.PRIVATE_APT,
                new RegulatedArea(status, RegulationStatus.NOT_REGULATED));
    }

    @ParameterizedTest
    @CsvSource({"2026-06-15, REGULATED", "2026-12-31, NOT_REGULATED"})
    void selectsCommonIncomeTableAtBothBoundaries(LocalDate date, RegulationStatus status) {
        var family = FamilySupply.NEWLYWED;
        var catalog = new RuleSetCatalog(List.of(), List.of(), Set.of(family));
        var source = familySource(family, "GYEONGGI", status, date);
        var selection = catalog.selectMember(source);

        var rules = catalog.incomeRules(source, selection);

        assertThat(rules.incomeYear()).isEqualTo(2025);
        assertThat(rules.assetYear()).isEqualTo(2026);
        assertThat(rules.realEstateLimitWon()).isEqualTo(331_000_000L);
        assertThat(rules.limit(3, 160)).isEqualTo(12_054_021L);
        assertThat(catalog.incomeRules(source, new RuleSetCatalog.Selection(null, null))).isNull();
    }

    @Test
    void holdsIncomeWhenLawStillAppliesButTableHasExpired() {
        var family = FamilySupply.FIRST_TIME_BUYER;
        var catalog = new RuleSetCatalog(List.of(), List.of(), Set.of(family));
        var source = familySource(family, "SEOUL", RegulationStatus.REGULATED, LocalDate.of(2027, 1, 1));
        var selection = catalog.selectMember(source);

        assertThat(selection.hasVerifiedRules()).isTrue();
        assertThat(catalog.incomeRules(source, selection)).isNull();
    }

    @ParameterizedTest
    @EnumSource(FamilySupply.class)
    void enablesOnlyFamiliesVerifiedAgainstMunraeAndUnjeong(FamilySupply family) {
        var catalog = new RuleSetCatalog();
        var regulated = familySource(family, "SEOUL", RegulationStatus.REGULATED, LocalDate.of(2026, 11, 13));
        var unregulated = familySource(family, "GYEONGGI", RegulationStatus.NOT_REGULATED, LocalDate.of(2026, 10, 23));
        for (var source : List.of(regulated, unregulated)) {
            var selection = catalog.selectMember(source);
            assertThat(selection.noticeRuleSetKey()).isNull();
            assertThat(selection.hasVerifiedRules()).isTrue();
            if (family == FamilySupply.FIRST_TIME_BUYER || family == FamilySupply.NEWBORN || family == FamilySupply.NEWLYWED) {
                var income = catalog.incomeRules(source, selection);
                assertThat(income.limit(3, 130)).isEqualTo(9_793_892L);
                assertThat(income.limit(3, 160)).isEqualTo(12_054_021L);
                assertThat(income.realEstateLimitWon()).isEqualTo(331_000_000L);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(FamilySupply.class)
    void selectsCommonFamilyLawOnlyForRegisteredTypesAndMatchingRegulation(FamilySupply family) {
        var catalog = new RuleSetCatalog(List.of(), List.of(), Set.of(family));
        var seoul = familySource(family, "SEOUL", RegulationStatus.REGULATED);
        var gyeonggi = familySource(family, "GYEONGGI", RegulationStatus.NOT_REGULATED);
        var regulated = catalog.selectMember(seoul);
        var unregulated = catalog.selectMember(gyeonggi);

        assertThat(regulated.commonGeneralRegulation()).isEqualTo(RegulationStatus.REGULATED);
        assertThat(unregulated.commonGeneralRegulation()).isEqualTo(RegulationStatus.NOT_REGULATED);
        assertThat(regulated.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1635:" + family.name());
        assertThat(catalog.verifiedNotice(seoul, regulated)).isNull();
        assertThat(catalog.lawRules(seoul, regulated)).isNotNull();
        assertThat(catalog.lawRules(gyeonggi, unregulated)).isNotNull();
        assertThat(catalog.lawRules(gyeonggi, regulated)).isNull();
        assertThat(catalog.select(seoul).hasVerifiedRules()).isFalse();

        var unregistered = new RuleSetCatalog(List.of(), List.of(), Set.of());
        assertThat(unregistered.selectMember(seoul).hasVerifiedRules()).isFalse();
        assertThat(unregistered.lawRules(seoul, regulated)).isNull();
    }

    @Test
    void holdsCommonFamilyOutsideSupportedRegionOrWithoutConfirmedRegulation() {
        var family = FamilySupply.NEWLYWED;
        var catalog = new RuleSetCatalog(List.of(), List.of(), Set.of(family));
        var unknown = familySource(family, "SEOUL", RegulationStatus.UNKNOWN);
        var outside = familySource(family, "INCHEON", RegulationStatus.REGULATED);
        var other = familySource(FamilySupply.MULTI_CHILD, "SEOUL", RegulationStatus.REGULATED);
        for (var source : List.of(unknown, outside, other)) {
            var selection = catalog.selectMember(source);
            assertThat(selection.hasVerifiedRules()).isFalse();
            assertThat(catalog.lawRules(source, selection)).isNull();
        }
    }

    private static RuleSetCatalog.PostNoticeRules postRule(RuleSetCatalog.PostRewinning policy, String law) {
        return new RuleSetCatalog.PostNoticeRules(POST_KEY, "2026910314", POST_URL, POST_DATE, 2,
                "test-only:post", law, policy);
    }

    private static EligibilitySource postSource(String url, LocalDate date, long revision, String fingerprint) {
        return new EligibilitySource(42, revision, fingerprint, date, url, "SEOUL", "ACTIVE", "PRIVATE", null,
                2, "GENERAL", null, List.of(), new Recruitment(RecruitmentType.REMAINING,
                RemainingSupplyKind.POST_UNRANKED), HousingType.PRIVATE_APT);
    }

    @ParameterizedTest
    @EnumSource(value = RuleSetCatalog.PostRewinning.class, names = {"APPLICABLE", "NOT_APPLICABLE"})
    void selectsPostRestrictionOnlyForVerifiedVersion(RuleSetCatalog.PostRewinning policy) {
        var catalog = new RuleSetCatalog(List.of(), List.of(postRule(policy, "LAW:HSR:MOLIT-1635")));
        var original = postSource(POST_URL, POST_DATE, 2, "test-only:post");
        var rules = catalog.remainingRules(original);
        assertThat(rules.postRewinning()).isEqualTo(policy);
        assertThat(rules.noticeRuleSetKey()).isEqualTo(POST_KEY);
        assertThat(new RuleSetCatalog().remainingRules(original).postRewinning())
                .isEqualTo(RuleSetCatalog.PostRewinning.UNREGISTERED);

        for (var changed : List.of(postSource(POST_URL, POST_DATE, 3, "test-only:post"),
                postSource(POST_URL, POST_DATE, 2, "corrected"), postSource(POST_URL, POST_DATE, 2, null),
                postSource(POST_URL, POST_DATE.plusDays(1), 2, "test-only:post"),
                postSource(POST_URL + "&updated=true", POST_DATE, 2, "test-only:post"))) {
            var result = catalog.remainingRules(changed);
            assertThat(result.postRewinning()).isEqualTo(RuleSetCatalog.PostRewinning.UNVERIFIED);
            assertThat(result.noticeRuleSetKey()).isNull();
            assertThat(result.key()).isEqualTo(rules.key());
        }
        var other = postSource(POST_URL.replace("0314", "0315"), POST_DATE, 2, "test-only:post");
        assertThat(catalog.remainingRules(other).postRewinning()).isEqualTo(RuleSetCatalog.PostRewinning.UNREGISTERED);
    }

    @Test
    void rejectsDuplicatePostEvidenceAndWrongLaw() {
        var original = postSource(POST_URL, POST_DATE, 2, "test-only:post");
        var rule = postRule(RuleSetCatalog.PostRewinning.APPLICABLE, "LAW:HSR:MOLIT-1635");
        var wrong = postRule(RuleSetCatalog.PostRewinning.APPLICABLE, "LAW:HSR:MOLIT-1592");
        for (var notices : List.of(List.of(rule, rule), List.of(wrong))) {
            var result = new RuleSetCatalog(List.of(), notices).remainingRules(original);
            assertThat(result.postRewinning()).isEqualTo(RuleSetCatalog.PostRewinning.UNVERIFIED);
            assertThat(result.noticeRuleSetKey()).isNull();
        }
        assertThatIllegalArgumentException().isThrownBy(() ->
                postRule(RuleSetCatalog.PostRewinning.UNVERIFIED, "LAW:HSR:MOLIT-1635"));
    }

    private static final LocalDate START = LocalDate.of(2026, 6, 15);
    private static final LocalDate END = LocalDate.of(2026, 11, 23);
    private static final RuleSetCatalog.DependentRules DEPENDENTS = new RuleSetCatalog.DependentRules(1, false);
    private static final RuleSetCatalog.LawRules FIRST =
            new RuleSetCatalog.LawRules("first", START, END, 19, DEPENDENTS);

    @Test
    void selectsVerifiedRulesForMainPrivateGeneralSupply() {
        var source = privateGeneral(new Recruitment(RecruitmentType.MAIN, null));
        var selection = new RuleSetCatalog().select(source);

        assertThat(RuleSetCatalog.supports(source)).isTrue();
        assertThat(selection.lawRuleSetKey()).isEqualTo("LAW:HSR:MOLIT-1592:PRIVATE_GENERAL");
        assertThat(selection.noticeRuleSetKey()).isEqualTo("NOTICE:CHEONGYAKHOME:2026000560:2026000560:GENERAL@v1");
    }

    @ParameterizedTest
    @EnumSource(RemainingSupplyKind.class)
    void doesNotSelectMainRulesForRemainingSupply(RemainingSupplyKind kind) {
        var source = privateGeneral(new Recruitment(RecruitmentType.REMAINING, kind));
        var selection = new RuleSetCatalog().select(source);

        assertThat(selection).isEqualTo(new RuleSetCatalog.Selection(null, null));
        assertThat(RuleSetCatalog.supports(source)).isFalse();
    }

    @Test
    void doesNotAssumeMainWhenRecruitmentIsMissing() {
        var source = privateGeneral(null);

        assertThat(new RuleSetCatalog().select(source)).isEqualTo(new RuleSetCatalog.Selection(null, null));
        assertThat(RuleSetCatalog.supports(source)).isFalse();
    }

    // 문래 공고의 검증된 날짜·지문·지역을 고정해 모집 정보만 바꾼다.
    private static EligibilitySource privateGeneral(Recruitment recruitment) {
        return new EligibilitySource(2026000560L, 1, "fixture:2026000560", LocalDate.of(2026, 11, 13),
                "https://example.org/notice", "SEOUL", "ACTIVE", "PRIVATE", null, 1, "GENERAL",
                null, List.of(), recruitment, HousingType.PRIVATE_APT);
    }

    // 2026940007 인하대역 수자인 로이센트 임의공급 공고 2쪽의 공고일을 사용한다.
    private static final LocalDate OPTIONAL_DATE = LocalDate.of(2026, 1, 19);
    private static final String OPTIONAL_NOTICE_KEY = "NOTICE:2026940007:REMAIN-OPTIONAL@v1";
    // #209 실제 수집값과 구분한 테스트 전용 링크·revision·지문이다. 운영 카탈로그에는 등록하지 않는다.
    private static final String TEST_URL = "https://example.org/optional?pblancNo=2026940007";
    private static final long TEST_REVISION = 7L;
    private static final String TEST_FINGERPRINT = "test-only:2026940007:original";

    @Test
    void rejectsInvalidRemainingNoticeEvidenceForBothKinds() {
        assertInvalidRegistration("2026910315", "@v1", POST_URL, POST_DATE, 1, "fp", "law");
        assertInvalidRegistration("2026910314", "@v0", POST_URL, POST_DATE, 1, "fp", "law");
        assertInvalidRegistration("2026910314", "@", POST_URL, POST_DATE, 1, "fp", "law");
        for (var url : java.util.List.of(POST_URL + "&pblancNo=2026910314", POST_URL + "0",
                POST_URL.replace("?", "#?"), "bad url?pblancNo=2026910314", "https://example.org")) {
            assertInvalidRegistration("2026910314", "@v1", url, POST_DATE, 1, "fp", "law");
        }
        assertInvalidRegistration("2026910314", "@v1", POST_URL, null, 1, "fp", "law");
        assertInvalidRegistration("2026910314", "@v1", POST_URL, POST_DATE, 0, "fp", "law");
        assertInvalidRegistration("2026910314", "@v1", POST_URL, POST_DATE, 1, " ", "law");
        assertInvalidRegistration("2026910314", "@v1", POST_URL, POST_DATE, 1, "fp", " ");
    }

    private static void assertInvalidRegistration(String number, String version, String url, LocalDate date,
                                                  long revision, String fingerprint, String law) {
        assertThatIllegalArgumentException().isThrownBy(() -> new RuleSetCatalog.OptionalNoticeRules(
                "NOTICE:2026910314:REMAIN-OPTIONAL" + version, number, url, date, revision, fingerprint, law));
        assertThatIllegalArgumentException().isThrownBy(() -> new RuleSetCatalog.PostNoticeRules(
                "NOTICE:2026910314:REMAIN-POST" + version, number, url, date, revision, fingerprint, law,
                RuleSetCatalog.PostRewinning.APPLICABLE));
    }

    private static RuleSetCatalog optionalCatalog() {
        return new RuleSetCatalog(List.of(incheonNotice()));
    }

    private static RuleSetCatalog.OptionalNoticeRules incheonNotice() {
        return new RuleSetCatalog.OptionalNoticeRules(OPTIONAL_NOTICE_KEY, "2026940007",
                TEST_URL, OPTIONAL_DATE, TEST_REVISION, TEST_FINGERPRINT, "LAW:HSR:MOLIT-1531");
    }

    private static EligibilitySource optionalSource() {
        return optionalSource(TEST_URL, OPTIONAL_DATE, TEST_REVISION, TEST_FINGERPRINT, "GENERAL");
    }

    private static EligibilitySource optionalSource(String url, LocalDate date, long revision,
                                                    String fingerprint, String supplyType) {
        return new EligibilitySource(42L, revision, fingerprint, date, url, "INCHEON", "ACTIVE", "PRIVATE",
                null, 2L, supplyType, null, List.of(),
                new Recruitment(RecruitmentType.REMAINING, RemainingSupplyKind.OPTIONAL_SUPPLY),
                HousingType.PRIVATE_APT);
    }

    @Test
    void optionalSupplyDoesNotUseMainRules() {
        var source = optionalSource();

        assertThat(RuleSetCatalog.supports(source)).isFalse();
        assertThat(optionalCatalog().select(source)).isEqualTo(new RuleSetCatalog.Selection(null, null));
    }

    @Test
    void recognizesOptionalGeneralSupply() {
        assertThat(RuleSetCatalog.supportedRemainingKind(optionalSource()))
                .isEqualTo(RemainingSupplyKind.OPTIONAL_SUPPLY);
    }

    @Test
    void selectsVerifiedOptionalNoticeRules() {
        var rules = optionalCatalog().remainingRules(optionalSource());

        assertThat(rules).isNotNull();
        assertThat(rules.key()).endsWith(":REMAIN-OPTIONAL");
        assertThat(rules.adultAge()).isEqualTo(19);
    }

    @Test
    void selectsMolit1531ForOptionalNotice() {
        var rules = optionalCatalog().remainingRules(optionalSource());

        assertThat(rules).isNotNull();
        assertThat(rules.key()).isEqualTo("LAW:HSR:MOLIT-1531:REMAIN-OPTIONAL");
        assertThat(RuleSetCatalog.dependentRulesOn(OPTIONAL_DATE)).isNull();
    }

    @Test
    void returnsOptionalNoticeRuleSetKey() {
        var rules = optionalCatalog().remainingRules(optionalSource());

        assertThat(rules).isNotNull();
        assertThat(rules.noticeRuleSetKey()).isEqualTo(OPTIONAL_NOTICE_KEY);
    }

    @Test
    void rejectsUnregisteredOptionalNotice() {
        var source = optionalSource();

        assertThat(optionalCatalog().remainingRules(source)).isNotNull();
        assertThat(new RuleSetCatalog().remainingRules(source)).isNull();
    }

    @Test
    void rejectsOptionalNoticeWithoutOfficialUrl() {
        assertRejectedOptionalSource(optionalSource(null, OPTIONAL_DATE, TEST_REVISION, TEST_FINGERPRINT, "GENERAL"));
    }

    @Test
    void rejectsOptionalNoticeWithoutFingerprint() {
        assertRejectedOptionalSource(optionalSource(TEST_URL, OPTIONAL_DATE, TEST_REVISION, null, "GENERAL"));
    }

    @Test
    void rejectsOptionalNoticeWithDifferentRevision() {
        assertRejectedOptionalSource(optionalSource(TEST_URL, OPTIONAL_DATE, TEST_REVISION + 1,
                TEST_FINGERPRINT, "GENERAL"));
    }

    @Test
    void rejectsOptionalNoticeWithDifferentFingerprint() {
        assertRejectedOptionalSource(optionalSource(TEST_URL, OPTIONAL_DATE, TEST_REVISION,
                "test-only:2026940007:corrected", "GENERAL"));
    }

    @Test
    void rejectsOptionalNoticeWithDifferentNoticeDate() {
        assertRejectedOptionalSource(optionalSource(TEST_URL, OPTIONAL_DATE.plusDays(1), TEST_REVISION,
                TEST_FINGERPRINT, "GENERAL"));
    }

    @Test
    void rejectsOptionalSpecialSupply() {
        var source = optionalSource(TEST_URL, OPTIONAL_DATE, TEST_REVISION, TEST_FINGERPRINT, "NEWLYWED");

        assertThat(RuleSetCatalog.supportedRemainingKind(source)).isNull();
        assertRejectedOptionalSource(source);
    }

    private static void assertRejectedOptionalSource(EligibilitySource changed) {
        var catalog = optionalCatalog();
        assertThat(catalog.remainingRules(optionalSource())).isNotNull();
        assertThat(catalog.remainingRules(changed)).isNull();
    }

    // 고촌센트럴자이(15차)의 민영 분류가 검증된 상황을 가정한다. 실제 UNKNOWN 표본은 AnnouncementSyncTest에서 검증한다.
    private static final LocalDate GOCHON_DATE = LocalDate.of(2026, 12, 21);
    private static final String GOCHON_KEY = "NOTICE:2026940275:REMAIN-OPTIONAL@v1";
    private static final String GOCHON_TEST_URL = "https://example.org/optional?pblancNo=2026940275";
    private static final long GOCHON_TEST_REVISION = 8L;
    private static final String GOCHON_TEST_FINGERPRINT = "test-only:2026940275:private";
    private static final RuleSetCatalog.OptionalNoticeRules GOCHON_NOTICE = gochonNotice("LAW:HSR:MOLIT-1635");

    private static RuleSetCatalog.OptionalNoticeRules gochonNotice(String lawKey) {
        return new RuleSetCatalog.OptionalNoticeRules(GOCHON_KEY, "2026940275", GOCHON_TEST_URL,
                GOCHON_DATE, GOCHON_TEST_REVISION, GOCHON_TEST_FINGERPRINT, lawKey);
    }

    private static EligibilitySource gochonSource() {
        return gochonSource(GOCHON_TEST_REVISION, GOCHON_TEST_FINGERPRINT);
    }

    private static EligibilitySource gochonSource(long revision, String fingerprint) {
        return new EligibilitySource(43L, revision, fingerprint, GOCHON_DATE, GOCHON_TEST_URL,
                "GYEONGGI", "ACTIVE", "PRIVATE", null, 3L, "GENERAL", null, List.of(),
                new Recruitment(RecruitmentType.REMAINING, RemainingSupplyKind.OPTIONAL_SUPPLY),
                HousingType.PRIVATE_APT);
    }

    @Test
    void selectsMolit1635ForVerifiedGochonNotice() {
        var catalog = new RuleSetCatalog(List.of(GOCHON_NOTICE));
        var rules = catalog.remainingRules(gochonSource());

        assertThat(rules).isNotNull();
        assertThat(rules.key()).isEqualTo("LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL");
        assertThat(rules.adultAge()).isEqualTo(19);
    }

    @Test
    void selectsGochonNoticeKeyAmongRegisteredOptionalNotices() {
        var catalog = new RuleSetCatalog(List.of(incheonNotice(), GOCHON_NOTICE));
        var rules = catalog.remainingRules(gochonSource());

        assertThat(rules).isNotNull();
        assertThat(rules.noticeRuleSetKey()).isEqualTo(GOCHON_KEY);
    }

    @Test
    void rejectsGochonNoticeRegisteredUnderMolit1531() {
        var catalog = new RuleSetCatalog(List.of(gochonNotice("LAW:HSR:MOLIT-1531")));

        assertThat(catalog.remainingRules(gochonSource())).isNull();
    }

    @Test
    void rejectsUnregisteredGochonNotice() {
        assertThat(new RuleSetCatalog().remainingRules(gochonSource())).isNull();
    }

    @Test
    void rejectsGochonRevisionChangeWithSameFingerprint() {
        var catalog = new RuleSetCatalog(List.of(GOCHON_NOTICE));
        var revised = gochonSource(GOCHON_TEST_REVISION + 1, GOCHON_TEST_FINGERPRINT);

        assertThat(catalog.remainingRules(revised)).isNull();
    }

    @Test
    void rejectsCorrectedGochonFingerprintWithSameRevision() {
        var catalog = new RuleSetCatalog(List.of(GOCHON_NOTICE));
        var corrected = gochonSource(GOCHON_TEST_REVISION, "test-only:2026940275:corrected");

        assertThat(catalog.remainingRules(corrected)).isNull();
    }

    @Test
    void doesNotApplyIncheonEvidenceToGochonNotice() {
        var catalog = optionalCatalog();

        assertThat(catalog.remainingRules(optionalSource())).isNotNull();
        assertThat(catalog.remainingRules(gochonSource())).isNull();
    }

    @Test
    void preservesMolit1531ForIncheonWhenGochonIsRegistered() {
        var catalog = new RuleSetCatalog(List.of(GOCHON_NOTICE, incheonNotice()));
        var rules = catalog.remainingRules(optionalSource());

        assertThat(rules).isNotNull();
        assertThat(rules.key()).isEqualTo("LAW:HSR:MOLIT-1531:REMAIN-OPTIONAL");
        assertThat(rules.noticeRuleSetKey()).isEqualTo(OPTIONAL_NOTICE_KEY);
    }

    // 실제 수집 revision·지문은 미확보 상태이므로 테스트 카탈로그에만 가상 근거를 주입한다.
    private static final LocalDate SEOUL_DATE = LocalDate.of(2026, 12, 10);
    private static final String SEOUL_KEY = "NOTICE:2026940273:REMAIN-OPTIONAL@v1";
    private static final String SEOUL_TEST_URL = "https://example.org/optional?pblancNo=2026940273";
    private static final long SEOUL_TEST_REVISION = 9L;
    private static final String SEOUL_TEST_FINGERPRINT = "test-only:2026940273:original";

    private static RuleSetCatalog.OptionalNoticeRules seoulNotice(String lawKey) {
        return new RuleSetCatalog.OptionalNoticeRules(SEOUL_KEY, "2026940273", SEOUL_TEST_URL,
                SEOUL_DATE, SEOUL_TEST_REVISION, SEOUL_TEST_FINGERPRINT, lawKey);
    }

    private static RuleSetCatalog seoulCatalog() {
        return new RuleSetCatalog(List.of(incheonNotice(), GOCHON_NOTICE, seoulNotice("LAW:HSR:MOLIT-1635")));
    }

    private static EligibilitySource seoulSource() {
        return seoulSource(SEOUL_TEST_URL, SEOUL_DATE, SEOUL_TEST_REVISION, SEOUL_TEST_FINGERPRINT, "PRIVATE");
    }

    private static EligibilitySource seoulSource(String url, LocalDate date, long revision,
                                                  String fingerprint, String classification) {
        return new EligibilitySource(44L, revision, fingerprint, date, url,
                "SEOUL", "ACTIVE", classification, null, 4L, "GENERAL", null, List.of(),
                new Recruitment(RecruitmentType.REMAINING, RemainingSupplyKind.OPTIONAL_SUPPLY),
                HousingType.PRIVATE_APT);
    }

    @Test
    void selectsVerifiedSeoulNoticeAmongRegisteredOptionalNotices() {
        var rules = seoulCatalog().remainingRules(seoulSource());

        assertThat(rules).isNotNull();
        assertThat(rules.noticeRuleSetKey()).isEqualTo(SEOUL_KEY);
    }

    @Test
    void selectsMolit1635ForSeoulNotice() {
        var rules = seoulCatalog().remainingRules(seoulSource());

        assertThat(rules).isNotNull();
        assertThat(rules.key()).isEqualTo("LAW:HSR:MOLIT-1635:REMAIN-OPTIONAL");
        assertThat(rules.adultAge()).isEqualTo(19);
    }

    @Test
    void rejectsSeoulNoticeWithDifferentDate() {
        var changed = seoulSource(SEOUL_TEST_URL, SEOUL_DATE.plusDays(1), SEOUL_TEST_REVISION,
                SEOUL_TEST_FINGERPRINT, "PRIVATE");

        assertThat(seoulCatalog().remainingRules(changed)).isNull();
    }

    @Test
    void rejectsSeoulRevisionChangeWithSameFingerprint() {
        var changed = seoulSource(SEOUL_TEST_URL, SEOUL_DATE, SEOUL_TEST_REVISION + 1,
                SEOUL_TEST_FINGERPRINT, "PRIVATE");

        assertThat(seoulCatalog().remainingRules(changed)).isNull();
    }

    @Test
    void rejectsSeoulFingerprintChangeWithSameRevision() {
        var changed = seoulSource(SEOUL_TEST_URL, SEOUL_DATE, SEOUL_TEST_REVISION,
                "test-only:2026940273:corrected", "PRIVATE");

        assertThat(seoulCatalog().remainingRules(changed)).isNull();
    }

    @Test
    void rejectsSeoulNoticeWithoutOfficialUrl() {
        var missing = seoulSource(null, SEOUL_DATE, SEOUL_TEST_REVISION, SEOUL_TEST_FINGERPRINT, "PRIVATE");

        assertThat(RuleSetCatalog.hasNoticeEvidence(missing)).isFalse();
        assertThat(seoulCatalog().remainingRules(missing)).isNull();
    }

    @Test
    void doesNotApplyGochonEvidenceToSeoulNotice() {
        var catalog = new RuleSetCatalog(List.of(GOCHON_NOTICE));

        assertThat(catalog.remainingRules(gochonSource())).isNotNull();
        assertThat(catalog.remainingRules(seoulSource())).isNull();
    }

    @Test
    void rejectsSeoulNoticeRegisteredUnderIncheonMolit1531() {
        var catalog = new RuleSetCatalog(List.of(incheonNotice(), seoulNotice("LAW:HSR:MOLIT-1531")));

        assertThat(catalog.remainingRules(seoulSource())).isNull();
    }

    @Test
    void doesNotExtendSeoulRulesToUnregisteredNotice() {
        var other = seoulSource("https://example.org/optional/unregistered", SEOUL_DATE,
                SEOUL_TEST_REVISION, SEOUL_TEST_FINGERPRINT, "PRIVATE");

        assertThat(seoulCatalog().remainingRules(other)).isNull();
        assertThat(new RuleSetCatalog().remainingRules(seoulSource())).isNull();
    }

    @Test
    void rejectsSeoulUnknownClassificationEvenWithMatchingEvidence() {
        var unknown = seoulSource(SEOUL_TEST_URL, SEOUL_DATE, SEOUL_TEST_REVISION,
                SEOUL_TEST_FINGERPRINT, "UNKNOWN");
        var catalog = seoulCatalog();

        assertThat(catalog.supportedRemainingKind(unknown)).isNull();
        assertThat(catalog.remainingRules(unknown)).isNull();
    }

    @Test
    void rejectsMissingDependentRules() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RuleSetCatalog.LawRules("first", START, END, 19, null));
    }

    @Test
    void rejectsZeroRegistrationYears() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RuleSetCatalog.DependentRules(0, false));
    }

    @Test
    void rejectsReversedPeriod() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RuleSetCatalog.LawRules("first", END, START, 19, DEPENDENTS));
    }

    @Test
    void rejectsDuplicateKeysEvenForDisjointPeriods() {
        var duplicate = new RuleSetCatalog.LawRules("first", END.plusDays(1), LocalDate.MAX, 19, DEPENDENTS);
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.validatedLaws(FIRST, duplicate));
    }

    @Test
    void rejectsSharedBoundaryRegardlessOfRegistrationOrder() {
        var overlapping = new RuleSetCatalog.LawRules("second", END, LocalDate.MAX, 19, DEPENDENTS);
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.validatedLaws(overlapping, FIRST));
    }

    @Test
    void permitsGapsWithoutExtendingVerifiedPeriods() {
        var later = new RuleSetCatalog.LawRules("second", END.plusDays(2), LocalDate.MAX, 19, DEPENDENTS);
        var laws = RuleSetCatalog.validatedLaws(later, FIRST);
        assertThat(laws).containsExactly(FIRST, later);
        assertThat(laws).noneMatch(law -> law.matches(END.plusDays(1)));
    }

    @Test
    void loadsMultipleVerifiedFingerprintsAndRejectsBlankOrMissingValues() {
        var fields = new Properties();
        fields.setProperty("fingerprint.fixture", "fixture:2026000560");
        fields.setProperty("fingerprint.official", "sha256-official");
        fields.setProperty("region", "SEOUL");
        assertThat(RuleSetCatalog.loadFingerprints(fields))
                .containsExactlyInAnyOrder("fixture:2026000560", "sha256-official");

        var empty = new Properties();
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.loadFingerprints(empty));

        var blank = new Properties();
        blank.setProperty("fingerprint.official", "   ");
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.loadFingerprints(blank));
    }
}
