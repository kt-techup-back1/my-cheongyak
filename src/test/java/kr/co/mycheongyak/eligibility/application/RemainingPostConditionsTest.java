package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.PostTestCatalog;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.PostRewinning;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Winning;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner;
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

/** #215 천왕역 모아엘가 트레뷰 12차의 기본 조건과 추가 청약 제한을 검증한다. */
class RemainingPostConditionsTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 12, 10);
    private final Applicant applicant = mock(Applicant.class);
    private EligibilitySource source;
    private RuleSetCatalog rules = new RuleSetCatalog();

    @BeforeEach
    void prepareCheonwangNotice() {
        var sample = new JsonMapper().readTree(Path.of("fixtures", "cheongyakhome-remaining-optional-sample.json")
                .toFile()).path("remainingPost");
        var notice = sample.path("announcement");
        assertThat(notice.path("PBLANC_NO").asString()).isEqualTo("2026910314");
        assertThat(notice.path("HOUSE_SECD").asString()).isEqualTo("04");
        assertThat(notice.path("SUBSCRPT_AREA_CODE_NM").asString()).isEqualTo("서울");
        assertThat(notice.path("RCRIT_PBLANC_DE").asString()).isEqualTo(NOTICE.toString());
        var model = sample.path("models").get(0);
        assertThat(model.path("HOUSE_TY").asString()).isEqualTo("084.5396A");

        // 내부 ID와 지문은 테스트용이다. 공고 PDF의 해시를 수집 지문으로 사용하지 않는다.
        source = new EligibilitySource(1, 1, "fixture:2026910314", NOTICE, notice.path("PBLANC_URL").asString(),
                "SEOUL", "ACTIVE", "PRIVATE", null, 2, "GENERAL",
                new EligibilitySource.Model(3, new BigDecimal("84.5396"), model.path("SUPLY_HSHLDCO").asInt(),
                        "CONFIRMED"), List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.REMAINING,
                        EligibilitySource.RemainingSupplyKind.POST_UNRANKED), HousingType.PRIVATE_APT);
        when(applicant.birthDate()).thenReturn(LocalDate.of(1995, 1, 1));
        when(applicant.isHouseholder()).thenReturn(true);
        when(applicant.hasWinningHistory()).thenReturn(false);
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(false);
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.ownedHomesComplete()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 0);
        when(applicant.ownsHome()).thenReturn(false);
        when(applicant.ownedHomePreviously()).thenReturn(false);
    }

    @ParameterizedTest
    @CsvSource({"2007-12-10, MET", "2007-12-11, UNKNOWN"})
    void checksAgeAtNoticeAndLeavesMinorExceptionOpen(LocalDate birthDate, String expected) {
        when(applicant.birthDate()).thenReturn(birthDate);
        assertCondition(profile("11", true), "MINIMUM_ADULT_AGE", expected);
    }

    @Test
    void acceptsDomesticResidenceConfirmedOnNoticeDate() {
        assertCondition(profile("11", true), "DOMESTIC_RESIDENCE", "MET");
    }

    @Test
    void overseasStayWithinLimitAloneDoesNotEstablishDomesticResidence() {
        assertCondition(profile("11", null), "DOMESTIC_RESIDENCE", "NOT_ANSWERED");
    }

    @Test
    void checksHouseholdHomelessnessAsApplicationRequirement() {
        assertCondition(profile("11", true), "HOUSEHOLD_HOMELESS", "MET");
    }

    @Test
    void includesApartmentOwnedBySeparatelyRegisteredSpouse() {
        var spouse = new Spouse(new ProfileAnswersSnapshot.SpouseFacts(NOTICE.minusYears(2), false, true,
                false, null, false, null, null, null, null, null, null), null, null);
        var facts = mock(ProfileAnswersSnapshot.HomeFacts.class);
        when(facts.assetKind()).thenReturn(ProfileAnswersSnapshot.AssetKind.HOUSE);
        when(facts.housingKind()).thenReturn(ProfileAnswersSnapshot.HousingKind.APARTMENT);
        when(facts.acquisitionReason()).thenReturn(ProfileAnswersSnapshot.AcquisitionReason.PURCHASE);
        when(facts.acquiredOn()).thenReturn(NOTICE.minusYears(1));
        when(facts.exclusiveAreaM2()).thenReturn(BigDecimal.valueOf(90));
        when(facts.locatedInMetroArea()).thenReturn(true);
        var home = new Home("a", ProfileAnswersSnapshot.HomeOwner.SPOUSE, null, facts, false);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);

        assertCondition(profile("11", true, spouse, List.of(home)), "HOUSEHOLD_HOMELESS", "NOT_MET");
    }

    @Test
    void acceptsSeoulResidenceForSeoulNotice() {
        assertCondition(profile("11", true), "APPLICATION_RESIDENCE", "MET");
    }

    @Test
    void requiresApplicantRegionEvenWhenDomesticResidenceIsConfirmed() {
        assertCondition(profile(null, true), "APPLICATION_RESIDENCE", "NOT_ANSWERED");
    }

    private ProfileAnswersSnapshot profile(String sido, Boolean inKorea) {
        return profile(sido, inKorea, null, List.of());
    }

    private ProfileAnswersSnapshot profile(String sido, Boolean inKorea, Spouse spouse, List<Home> homes) {
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, NOTICE, NOTICE, null, NOTICE, null, null);
        var residence = new ProfileAnswersSnapshot.Residence(sido, null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, inKorea, null, null, null, null);
        var marital = spouse == null ? ProfileAnswersSnapshot.MaritalStatus.SINGLE
                : ProfileAnswersSnapshot.MaritalStatus.MARRIED;
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, marital, applicant, dates,
                residence, null, spouse, List.of(), homes, List.of());
    }

    @Test
    void keepsBasicChecksSeparateFromFinalEligibilityAndRank() {
        var result = evaluate(profile("11", true));

        assertThat(result.checks()).extracting(ConditionCheck::conditionCode).containsExactlyInAnyOrder(
                "MINIMUM_ADULT_AGE", "DOMESTIC_RESIDENCE", "HOUSEHOLD_HOMELESS",
                "APPLICATION_RESIDENCE", "SUPPLY_ORDER_RESTRICTION", "DISQUALIFIED_WIN", "REWINNING_RESTRICTION");
        assertThat(result.checks()).filteredOn(check -> !List.of("SUPPLY_ORDER_RESTRICTION", "REWINNING_RESTRICTION")
                        .contains(check.conditionCode()))
                .allMatch(check -> "MET".equals(check.status()));
        assertArticle56Pending(result);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertUnregisteredRewinning(result);
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.score()).isNull();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @Test
    void holdsOtherSidoWithoutRegisteredRegionalEvidence() {
        var result = evaluate(profile("41", true));

        assertThat(result.checks()).filteredOn(check -> "APPLICATION_RESIDENCE".equals(check.conditionCode()))
                .singleElement().extracting(ConditionCheck::status, ConditionCheck::unknownCause)
                .containsExactly("UNKNOWN", "SOURCE_MISSING");
        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
    }

    @Test
    void doesNotRejectOverseasStayWithoutCheckingExceptions() {
        assertCondition(profile("11", false), "DOMESTIC_RESIDENCE", "UNKNOWN");
    }

    @ParameterizedTest
    @CsvSource({
            "2025-12-09, MET, NEEDS_REVIEW, PARTIAL_RULES",
            "2025-12-10, UNKNOWN, NEEDS_REVIEW, RULE_NOT_VERIFIED",
            "2025-12-11, NOT_MET, NOT_MET, REQUIRED_CONDITION_NOT_MET",
            ", UNKNOWN, NEEDS_REVIEW, RULE_NOT_VERIFIED"
    })
    void appliesArticle58DespiteUnconfirmedArticle56(LocalDate wonOn, String checkStatus, String status, String reason) {
        selectPostRule(PostRewinning.NOT_APPLICABLE);
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(true);
        when(applicant.disqualifiedWonOn()).thenReturn(wonOn);

        var result = evaluate(profile("11", true));

        assertArticle56Pending(result);
        assertThat(article58(result).status()).isEqualTo(checkStatus);
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.reason()).isEqualTo(reason);
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @Test
    void distinguishesUnansweredCancellationFromOutOfScopeRestriction() {
        selectPostRule(PostRewinning.NOT_APPLICABLE);
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(null);
        var result = evaluate(profile("11", true));

        assertArticle56Pending(result);
        assertThat(article58(result).status()).isEqualTo("NOT_ANSWERED");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    void marksAssumedNoCancellationAsHousing() {
        var base = profile("11", true);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, NOTICE, null, null, NOTICE, null, null);
        var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), applicant, dates,
                base.residence(), null, null, List.of(), List.of(), List.of());

        var result = evaluate(input);

        assertThat(article58(result).status()).isEqualTo("MET");
        assertThat(article58(result).assumedCurrentState()).isTrue();
        assertThat(result.assumedCurrentStateGroups()).containsExactly(EligibilityResult.AssumedGroup.HOUSING);
    }

    @Test
    void restrictsOnlyTheSpouseWithACanceledWin() {
        selectPostRule(PostRewinning.NOT_APPLICABLE);
        var base = profile("11", true);
        var facts = new ProfileAnswersSnapshot.SpouseFacts(NOTICE.minusYears(3), true, false, false,
                null, false, null, NOTICE.minusYears(30), false, null, true, NOTICE.minusMonths(2));
        var spouse = new Spouse(facts, base.residence(), null);
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.SPOUSE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, base.confirmationDates(), base.residence(),
                null, spouse, List.of(), List.of(), List.of());

        var self = evaluate(input);
        var partner = evaluate(input, ApplicantRole.SPOUSE);

        assertThat(article58(self).status()).isEqualTo("MET");
        assertThat(self.reason()).isEqualTo("PARTIAL_RULES");
        assertThat(article58(partner).status()).isEqualTo("NOT_MET");
        assertThat(partner.status()).isEqualTo("NOT_MET");
        assertArticle56Pending(partner);
    }

    private void selectPostRule(PostRewinning policy) {
        rules = PostTestCatalog.cheonwang(policy, source.revision());
    }

    private static Winning win(WinningOwner owner, String memberKey, LocalDate won, LocalDate until) {
        return new Winning(owner, memberKey, new ProfileAnswersSnapshot.WinningFacts(won, null, null, null, until));
    }

    private ProfileAnswersSnapshot withWins(Spouse spouse, List<ProfileAnswersSnapshot.HouseholdMember> members,
                                             Winning... wins) {
        var base = profile("11", true, spouse, List.of());
        return new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), applicant, base.confirmationDates(),
                base.residence(), null, spouse, members, List.of(), List.of(wins));
    }

    private static void assertRewinning(EligibilityResult result, String expected) {
        assertThat(result.checks()).filteredOn(c -> "REWINNING_RESTRICTION".equals(c.conditionCode()))
                .singleElement().extracting(ConditionCheck::status).isEqualTo(expected);
        assertArticle56Pending(result);
        assertThat(article58(result).status()).isEqualTo("MET");
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-09, MET, PARTIAL_RULES",
            "2026-12-10, NOT_MET, REQUIRED_CONDITION_NOT_MET",
            "2026-12-11, NOT_MET, REQUIRED_CONDITION_NOT_MET",
            ", NOT_ANSWERED, MORE_INPUT_REQUIRED"
    })
    void checksPostRestrictionThroughLastDay(LocalDate until, String expected, String reason) {
        selectPostRule(PostRewinning.APPLICABLE);
        when(applicant.hasWinningHistory()).thenReturn(true);
        var result = evaluate(withWins(null, List.of(), win(WinningOwner.APPLICANT, null, NOTICE.minusYears(2), until)));

        assertRewinning(result, expected);
        assertThat(result.reason()).isEqualTo(reason);
        assertThat(result.noticeRuleSetKey()).isEqualTo("NOTICE:2026910314:REMAIN-POST@v1");
    }

    @Test
    void ignoresFutureWinsAndKeepsConfirmedRestrictionDespiteIncompleteHousehold() {
        selectPostRule(PostRewinning.APPLICABLE);
        assertRewinning(evaluate(profile("11", true)), "MET");
        when(applicant.hasWinningHistory()).thenReturn(true);
        var future = win(WinningOwner.APPLICANT, null, NOTICE.plusDays(1), NOTICE.plusYears(1));
        assertRewinning(evaluate(withWins(null, List.of(), future)), "MET");
        when(applicant.householdMembersComplete()).thenReturn(false);
        var active = win(WinningOwner.APPLICANT, null, NOTICE.minusYears(1), NOTICE);
        var result = evaluate(withWins(null, List.of(), active));
        assertRewinning(result, "NOT_MET");
        assertThat(result.status()).isEqualTo("NOT_MET");
    }

    @Test
    void doesNotRejectFromContradictoryHistory() {
        selectPostRule(PostRewinning.APPLICABLE);
        var active = win(WinningOwner.APPLICANT, null, NOTICE.minusYears(1), NOTICE);
        var result = evaluate(withWins(null, List.of(), active));
        assertRewinning(result, "NOT_ANSWERED");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
    }

    @Test
    void checksSpouseEvenWhenApplyingAloneAndDefersSimultaneousWins() {
        selectPostRule(PostRewinning.APPLICABLE);
        var facts = new ProfileAnswersSnapshot.SpouseFacts(NOTICE.minusYears(1), false, false, false,
                null, true, null, NOTICE.minusYears(30), false, null, null, null);
        var spouse = new Spouse(facts, null, null);
        var partner = win(WinningOwner.SPOUSE, null, NOTICE.minusYears(2), NOTICE);
        assertRewinning(evaluate(withWins(spouse, List.of(), partner)), "NOT_MET");

        var self = win(WinningOwner.APPLICANT, null, NOTICE.minusYears(2), NOTICE);
        assertRewinning(evaluate(withWins(spouse, List.of(), self, partner)), "NOT_MET");

        when(applicant.hasWinningHistory()).thenReturn(true);
        var result = evaluate(withWins(spouse, List.of(), partner, self));
        assertRewinning(result, "UNKNOWN");
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");

        var independent = win(WinningOwner.APPLICANT, null, NOTICE.minusYears(3), NOTICE);
        assertRewinning(evaluate(withWins(spouse, List.of(), partner, self, independent)), "NOT_MET");
        assertRewinning(evaluate(withWins(spouse, List.of(), independent, self, partner)), "NOT_MET");
    }

    @Test
    void prioritizesChangedNoticeEvidenceWhenProfileIsMissing() {
        assertThat(evaluate(null).reason()).isEqualTo("MORE_INPUT_REQUIRED");
        selectPostRule(PostRewinning.APPLICABLE);
        assertThat(evaluate(null).reason()).isEqualTo("MORE_INPUT_REQUIRED");
        for (var changed : List.of(PostTestCatalog.cheonwang(PostRewinning.APPLICABLE, source.revision() + 1),
                PostTestCatalog.cheonwang(PostRewinning.APPLICABLE, source.revision(), "different"))) {
            rules = changed;
            var result = evaluate(null);
            assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
            assertThat(result.deferralCauses()).contains(EligibilityResult.DeferralCause.RULE_UNVERIFIED,
                    EligibilityResult.DeferralCause.USER_INPUT_MISSING);
        }
    }

    @Test
    void checksOnlyHouseholdMembersPresentAtNotice() {
        selectPostRule(PostRewinning.APPLICABLE);
        var facts = mock(ProfileAnswersSnapshot.HouseholdFacts.class);
        when(facts.relationship()).thenReturn(ProfileAnswersSnapshot.Relationship.LINEAL_ASCENDANT);
        when(facts.birthDate()).thenReturn(NOTICE.minusYears(55));
        when(facts.sameResidentRegister()).thenReturn(true);
        when(facts.registeredWith()).thenReturn(ProfileAnswersSnapshot.RegisteredWith.APPLICANT);
        when(facts.actuallyResidingTogether()).thenReturn(true);
        when(facts.isUnmarried()).thenReturn(true);
        when(facts.ownsHome()).thenReturn(false);
        var members = List.of(new ProfileAnswersSnapshot.HouseholdMember("a", facts));
        var active = win(WinningOwner.HOUSEHOLD_MEMBER, "a", NOTICE.minusYears(1), NOTICE);
        when(facts.joinedHouseholdOn()).thenReturn(NOTICE);
        assertRewinning(evaluate(withWins(null, members, active)), "NOT_MET");
        when(facts.joinedHouseholdOn()).thenReturn(NOTICE.plusDays(1));
        assertRewinning(evaluate(withWins(null, members, active)), "MET");
    }

    @Test
    void neverRejectsFromAnUnverifiedOrExcludedPostRule() {
        when(applicant.hasWinningHistory()).thenReturn(true);
        var profile = withWins(null, List.of(), win(WinningOwner.APPLICANT, null, NOTICE.minusYears(2), NOTICE));
        assertUnregisteredRewinning(evaluate(profile));
        selectPostRule(PostRewinning.NOT_APPLICABLE);
        var excluded = evaluate(profile);
        assertThat(excluded.checks()).noneMatch(c -> "REWINNING_RESTRICTION".equals(c.conditionCode()));
        assertThat(excluded.reason()).isEqualTo("PARTIAL_RULES");

        rules = PostTestCatalog.cheonwang(PostRewinning.APPLICABLE, source.revision() + 1);
        var stale = evaluate(profile);
        assertRewinning(stale, "UNKNOWN");
        assertThat(stale.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(stale.noticeRuleSetKey()).isNull();
    }

    private static void assertUnregisteredRewinning(EligibilityResult result) {
        assertRewinning(result, "UNKNOWN");
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.noticeRuleSetKey()).isNull();
        assertThat(result.checks()).filteredOn(c -> "REWINNING_RESTRICTION".equals(c.conditionCode()))
                .singleElement().extracting(ConditionCheck::unknownCause).isEqualTo("RULE_NOT_VERIFIED");
    }

    private static void assertArticle56Pending(EligibilityResult result) {
        assertThat(result.checks()).filteredOn(check -> "SUPPLY_ORDER_RESTRICTION".equals(check.conditionCode()))
                .singleElement().extracting(ConditionCheck::scope, ConditionCheck::status, ConditionCheck::unknownCause)
                .containsExactly("APPLICATION", "UNKNOWN", "OUT_OF_INPUT_SCOPE");
    }

    private static ConditionCheck article58(EligibilityResult result) {
        var checks = result.checks().stream().filter(check -> "DISQUALIFIED_WIN".equals(check.conditionCode())).toList();
        assertThat(checks).singleElement().extracting(ConditionCheck::scope).isEqualTo("APPLICATION");
        return checks.getFirst();
    }

    private EligibilityResult evaluate(ProfileAnswersSnapshot profile) {
        return evaluate(profile, ApplicantRole.SELF);
    }

    private EligibilityResult evaluate(ProfileAnswersSnapshot profile, ApplicantRole role) {
        var service = new MemberEligibilityService(mock(AnnouncementQueryService.class), mock(ProfileAnswerReader.class),
                rules, new EligibilityEvaluator(rules), Clock.fixed(NOTICE.atStartOfDay().toInstant(ZoneOffset.UTC),
                        ZoneOffset.UTC));
        return service.evaluate(source, profile, role, NOTICE.plusDays(5), true);
    }

    private void assertCondition(ProfileAnswersSnapshot profile, String code, String expected) {
        var result = evaluate(profile);
        assertThat(result.checks()).as("2026910314 %s (판정 사유 %s)", code, result.reason())
                .filteredOn(check -> code.equals(check.conditionCode()))
                .singleElement()
                .extracting(ConditionCheck::scope, ConditionCheck::status)
                .containsExactly("APPLICATION", expected);
    }
}
