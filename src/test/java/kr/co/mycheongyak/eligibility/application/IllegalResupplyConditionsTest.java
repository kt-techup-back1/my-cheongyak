package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** #215 청량리 롯데캐슬 하이루체 일반공급의 자격 및 제한별 판정 범위를 검증한다. */
class IllegalResupplyConditionsTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 11, 26);
    private final Applicant applicant = mock(Applicant.class);
    private EligibilitySource source;
    private String sido = "11";
    private String sigungu = "11530";
    private Spouse spouse;
    private List<Home> homes = List.of();
    private List<ProfileAnswersSnapshot.Winning> winnings = List.of();

    @BeforeEach
    void prepareCheongnyangniNotice() {
        var sample = new JsonMapper().readTree(Path.of("fixtures", "cheongyakhome-remaining-optional-sample.json")
                .toFile()).path("remainingIllegal");
        var notice = sample.path("announcement");
        assertThat(notice.path("PBLANC_NO").asString()).isEqualTo("2026930047");
        assertThat(notice.path("HOUSE_SECD").asString()).isEqualTo("06");
        assertThat(notice.path("SUBSCRPT_AREA_CODE_NM").asString()).isEqualTo("서울");
        assertThat(notice.path("RCRIT_PBLANC_DE").asString()).isEqualTo(NOTICE.toString());
        var model = sample.path("models");
        assertThat(model.path("PBLANC_NO").asString()).isEqualTo("2026930047");
        assertThat(model.path("HOUSE_TY").asString()).isEqualTo("059.9314B");

        assertThat(model.path("SUPLY_HSHLDCO").asInt()).isEqualTo(1);
        assertThat(model.path("SPSPLY_HSHLDCO").asInt()).isZero();

        // 내부 ID와 지문은 테스트용이다. 공고 PDF의 해시를 수집 지문으로 사용하지 않는다.
        source = new EligibilitySource(1, 1, "fixture:2026930047", NOTICE, notice.path("PBLANC_URL").asString(),
                "SEOUL", "ACTIVE", "PRIVATE", null, 2, "GENERAL",
                new EligibilitySource.Model(3, new BigDecimal("59.9314"), model.path("SUPLY_HSHLDCO").asInt(),
                        "CONFIRMED"), List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.REMAINING,
                        EligibilitySource.RemainingSupplyKind.ILLEGAL_RESUPPLY), HousingType.PRIVATE_APT);
        when(applicant.hasWinningHistory()).thenReturn(false);
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(false);
        when(applicant.birthDate()).thenReturn(LocalDate.of(1995, 1, 1));
        when(applicant.isHouseholder()).thenReturn(true);
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.ownedHomesComplete()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 0);
        when(applicant.ownsHome()).thenReturn(false);
        when(applicant.ownedHomePreviously()).thenReturn(false);
    }

    @Test
    void acceptsAdultOnNoticeDate() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 11, 26));
        assertCondition(evaluate(), "MINIMUM_ADULT_AGE", "MET");
    }

    @Test
    void holdsUnverifiedMinorException() {
        when(applicant.birthDate()).thenReturn(LocalDate.of(2007, 11, 27));
        assertCondition(evaluate(), "MINIMUM_ADULT_AGE", "UNKNOWN");
    }

    @Test
    void acceptsSeoulResidentFromAnotherDistrict() {
        assertCondition(evaluate(), "APPLICATION_RESIDENCE", "MET");
    }

    @Test
    void rejectsGyeonggiResidentForSeoulNotice() {
        sido = "41";
        sigungu = "41111";
        assertRejected("APPLICATION_RESIDENCE");
    }

    @Test
    void requiresHouseholder() {
        assertCondition(evaluate(), "HOUSEHOLDER", "MET");
    }

    @Test
    void rejectsNonHouseholder() {
        when(applicant.isHouseholder()).thenReturn(false);
        assertRejected("HOUSEHOLDER");
    }

    @Test
    void acceptsHomelessHousehold() {
        assertCondition(evaluate(), "HOUSEHOLD_HOMELESS", "MET");
    }

    @Test
    void rejectsConfirmedSpouseHome() {
        spouse = marriedSpouse(true, false);
        var facts = mock(ProfileAnswersSnapshot.HomeFacts.class);
        when(facts.assetKind()).thenReturn(ProfileAnswersSnapshot.AssetKind.HOUSE);
        when(facts.housingKind()).thenReturn(ProfileAnswersSnapshot.HousingKind.APARTMENT);
        when(facts.acquisitionReason()).thenReturn(ProfileAnswersSnapshot.AcquisitionReason.PURCHASE);
        when(facts.acquiredOn()).thenReturn(NOTICE.minusYears(1));
        when(facts.exclusiveAreaM2()).thenReturn(BigDecimal.valueOf(90));
        when(facts.locatedInMetroArea()).thenReturn(true);
        var home = new Home("a", ProfileAnswersSnapshot.HomeOwner.SPOUSE, null, facts, false);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);
        homes = List.of(home);
        assertRejected("HOUSEHOLD_HOMELESS");
    }

    @Test
    void rejectsActiveRewinningRestriction() {
        when(applicant.hasWinningHistory()).thenReturn(true);
        winnings = List.of(restrictedWin(ProfileAnswersSnapshot.WinningOwner.APPLICANT));
        assertRejected("REWINNING_RESTRICTION");
    }

    @Test
    void rejectsSpouseRewinningRestriction() {
        spouse = marriedSpouse(false, true);
        winnings = List.of(restrictedWin(ProfileAnswersSnapshot.WinningOwner.SPOUSE));
        assertRejected("REWINNING_RESTRICTION");
    }

    @Test
    void restrictionIncludesLastDayButNotFollowingDay() {
        when(applicant.hasWinningHistory()).thenReturn(true);
        winnings = List.of(applicantWinUntil(NOTICE));
        assertRejected("REWINNING_RESTRICTION");

        winnings = List.of(applicantWinUntil(NOTICE.minusDays(1)));
        assertCondition(evaluate(), "REWINNING_RESTRICTION", "MET");
    }

    private static ProfileAnswersSnapshot.Winning applicantWinUntil(LocalDate until) {
        var facts = new ProfileAnswersSnapshot.WinningFacts(NOTICE.minusYears(1), null, null, null, until);
        return new ProfileAnswersSnapshot.Winning(ProfileAnswersSnapshot.WinningOwner.APPLICANT, null, facts);
    }

    @Test
    void doesNotAutomaticallyRejectOtherHouseholdMembersWin() {
        var facts = new ProfileAnswersSnapshot.WinningFacts(NOTICE.minusYears(1), null, null, null, NOTICE);
        winnings = List.of(new ProfileAnswersSnapshot.Winning(
                ProfileAnswersSnapshot.WinningOwner.HOUSEHOLD_MEMBER, "member", facts));
        var result = evaluate();
        assertCondition(result, "REWINNING_RESTRICTION", "UNKNOWN");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void missingConstructionAreaInGyeonggiIsNotProofOfMismatch() {
        source = new EligibilitySource(1, 1, "fixture:missing-area", NOTICE, source.officialUrl(),
                "GYEONGGI", "ACTIVE", "PRIVATE", null, 2, "GENERAL", source.model(), List.of(),
                source.recruitment(), HousingType.PRIVATE_APT);
        sido = "41";
        sigungu = "41111";
        var result = evaluate();
        assertCondition(result, "APPLICATION_RESIDENCE", "UNKNOWN");
        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
    }

    @Test
    void holdsUnverifiedArticle56Restriction() {
        when(applicant.hasWinningHistory()).thenReturn(null);
        var result = evaluate();

        assertUnverifiedArticle56(result);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void doesNotInferArticle56FromNoWinningHistory() {
        var result = evaluate();

        assertCondition(result, "REWINNING_RESTRICTION", "MET");
        assertCondition(result, "DISQUALIFIED_WIN", "MET");
        assertUnverifiedArticle56(result);
    }

    @Test
    void rejectsActiveDisqualifiedWinRestriction() {
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(true);
        when(applicant.disqualifiedWonOn()).thenReturn(LocalDate.of(2026, 6, 1));
        assertRejected("DISQUALIFIED_WIN");
    }

    @Test
    void keepsEligibilityPendingWhenArticle56IsUnknown() {
        var result = evaluate();

        assertThat(result.checks()).extracting(ConditionCheck::conditionCode).containsExactlyInAnyOrder(
                "MINIMUM_ADULT_AGE", "APPLICATION_RESIDENCE", "HOUSEHOLDER", "HOUSEHOLD_HOMELESS",
                "REWINNING_RESTRICTION", "SUPPLY_ORDER_RESTRICTION", "DISQUALIFIED_WIN");
        assertThat(result.checks()).filteredOn(check -> !"SUPPLY_ORDER_RESTRICTION".equals(check.conditionCode()))
                .allMatch(check -> "MET".equals(check.status()));
        assertUnverifiedArticle56(result);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("PARTIAL_RULES");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.score()).isNull();
    }

    private static Spouse marriedSpouse(boolean ownsHome, boolean hasWinningHistory) {
        var facts = new ProfileAnswersSnapshot.SpouseFacts(NOTICE.minusYears(3), false, ownsHome, false,
                null, hasWinningHistory, null, null, false, null, false, null);
        return new Spouse(facts, null, null);
    }

    private static ProfileAnswersSnapshot.Winning restrictedWin(ProfileAnswersSnapshot.WinningOwner owner) {
        var facts = new ProfileAnswersSnapshot.WinningFacts(NOTICE.minusYears(1), null, null, null,
                LocalDate.of(2026, 12, 1));
        return new ProfileAnswersSnapshot.Winning(owner, null, facts);
    }

    @ParameterizedTest
    @CsvSource({
            "41,41111,41111,MET", "41,41111,41110,MET", "41,41113,41111,MET", "41,41110,41111,MET",
            "41,41131,41111,NOT_MET", "11,11530,41111,NOT_MET", "41,,41111,NOT_ANSWERED",
            "41,41999,41110,UNKNOWN", "41,41111,41999,UNKNOWN", "41,41999,41999,UNKNOWN"
    })
    void checksGyeonggiConstructionArea(String province, String district, String area, String expected) {
        source = new EligibilitySource(1, 1, "fixture:area", NOTICE, source.officialUrl(),
                "GYEONGGI", "ACTIVE", "PRIVATE", List.of(area), 2, "GENERAL", source.model(), List.of(),
                source.recruitment(), HousingType.PRIVATE_APT);
        sido = province;
        sigungu = district;
        assertCondition(evaluate(), "APPLICATION_RESIDENCE", expected);
    }

    @Test
    void defersInconsistentWinningHistoryForEachOwner() {
        winnings = List.of(restrictedWin(ProfileAnswersSnapshot.WinningOwner.APPLICANT));
        assertCondition(evaluate(), "REWINNING_RESTRICTION", "NOT_ANSWERED");
        when(applicant.hasWinningHistory()).thenReturn(null);
        assertCondition(evaluate(), "REWINNING_RESTRICTION", "NOT_ANSWERED");
        when(applicant.hasWinningHistory()).thenReturn(false);
        spouse = marriedSpouse(false, false);
        winnings = List.of(restrictedWin(ProfileAnswersSnapshot.WinningOwner.SPOUSE));
        assertCondition(evaluate(), "REWINNING_RESTRICTION", "NOT_ANSWERED");
    }

    @Test
    void inconsistentApplicantDoesNotHideSpouseRestriction() {
        spouse = marriedSpouse(false, true);
        winnings = List.of(restrictedWin(ProfileAnswersSnapshot.WinningOwner.APPLICANT),
                restrictedWin(ProfileAnswersSnapshot.WinningOwner.SPOUSE));
        assertRejected("REWINNING_RESTRICTION");
    }

    private EligibilityResult evaluate() {
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, NOTICE, NOTICE, null, NOTICE, null, null);
        var residence = new ProfileAnswersSnapshot.Residence(sido, sigungu, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, null, null, null, null);
        var marital = spouse == null ? ProfileAnswersSnapshot.MaritalStatus.SINGLE
                : ProfileAnswersSnapshot.MaritalStatus.MARRIED;
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, marital, applicant,
                dates, residence, null, spouse, List.of(), homes, winnings);
        var rules = new RuleSetCatalog();
        var clock = Clock.fixed(NOTICE.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        var service = new MemberEligibilityService(mock(AnnouncementQueryService.class), mock(ProfileAnswerReader.class),
                rules, new EligibilityEvaluator(rules), clock);
        return service.evaluate(source, profile, ApplicantRole.SELF, NOTICE, true);
    }

    private void assertRejected(String code) {
        var result = evaluate();
        assertCondition(result, code, "NOT_MET");
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    private static void assertUnverifiedArticle56(EligibilityResult result) {
        assertCondition(result, "SUPPLY_ORDER_RESTRICTION", "UNKNOWN");
        assertThat(result.checks()).filteredOn(check -> "SUPPLY_ORDER_RESTRICTION".equals(check.conditionCode()))
                .singleElement().extracting(ConditionCheck::unknownCause).isEqualTo("OUT_OF_INPUT_SCOPE");
    }

    private static void assertCondition(EligibilityResult result, String code, String expected) {
        assertThat(result.checks()).as("2026930047 %s (판정 사유 %s)", code, result.reason())
                .filteredOn(check -> code.equals(check.conditionCode()))
                .singleElement()
                .extracting(ConditionCheck::scope, ConditionCheck::status)
                .containsExactly("APPLICATION", expected);
    }
}
