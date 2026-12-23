package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.DisqualifiedWinPolicy.Answers;
import kr.co.mycheongyak.eligibility.application.DisqualifiedWinPolicy.History;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Winning;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 06-1 #183 연동 정답표. 저장 이후의 공개 답변을 구성해 #192 판정 경계를 검증한다. */
class ProfileChangeRegressionTest {
    private static final LocalDate D = LocalDate.of(2026, 11, 13);
    private static final LocalDate WIN_DATE = LocalDate.of(2025, 11, 14);
    private static final History NONE = new History(false, null);
    private static final History RECENT = new History(true, LocalDate.of(2026, 3, 10));
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-18T00:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final RuleSetCatalog rules = new RuleSetCatalog();
    private final MemberEligibilityService service = new MemberEligibilityService(
            mock(AnnouncementQueryService.class), mock(ProfileAnswerReader.class), rules,
            new EligibilityEvaluator(rules), clock);

    @Test
    void a01AndA02SwapOnlyTheApplicantsCancellationHistory() {
        var input = profile(D, List.of(), null, D.minusYears(4));
        var original = new Answers(NONE, RECENT);
        var swapped = new Answers(RECENT, NONE);
        assertCancellation(input, ApplicantRole.SELF, original, "MET");
        assertCancellation(input, ApplicantRole.SPOUSE, original, "NOT_MET");
        assertCancellation(input, ApplicantRole.SELF, swapped, "NOT_MET");
        assertCancellation(input, ApplicantRole.SPOUSE, swapped, "MET");
        assertCancellation(input, ApplicantRole.SPOUSE, original, "NOT_MET");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "A03,true,2025-11-12,2026-11-13,MET,",
            "A04,true,2025-11-13,2026-11-13,UNKNOWN,RULE_NOT_VERIFIED",
            "A05,true,2025-11-14,2026-11-13,NOT_MET,",
            "A06,true,,,UNKNOWN,RULE_NOT_VERIFIED",
            "A07,,,,NOT_ANSWERED,",
            "A08-missing,false,,,MET,",
            "A08-before,false,,2026-11-12,MET,",
            "A08-after,false,,2026-11-14,MET,",
            "A09,true,2026-11-14,2026-11-15,UNKNOWN,RULE_NOT_VERIFIED"
    })
    void cancellationUsesOnlyHousingConfirmation(String id, Boolean canceled, LocalDate won,
                                                 LocalDate confirmed, String expected, String cause) {
        var input = profile(confirmed, List.of(), null, null);
        var result = evaluate(input, ApplicantRole.SELF, new Answers(new History(canceled, won), null), false);
        var check = condition(result, "DISQUALIFIED_WIN");
        assertThat(check.status()).as(id).isEqualTo(expected);
        assertThat(check.unknownCause()).isEqualTo(cause);
        if (Boolean.FALSE.equals(canceled)) {
            assertThat(check.assumedCurrentState()).isTrue();
            assertThat(result.assumedCurrentStateGroups()).containsExactly(EligibilityResult.AssumedGroup.HOUSING);
            assertThat(result.status()).isEqualTo("MET");
        }
        if ("UNKNOWN".equals(expected)) {
            assertThat(result.deferralCauses()).contains(EligibilityResult.DeferralCause.RULE_UNVERIFIED);
        } else if ("NOT_ANSWERED".equals(expected)) {
            assertThat(result.deferralCauses()).contains(EligibilityResult.DeferralCause.USER_INPUT_MISSING);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "2026-11-13, false, NOT_MET",
            "2026-11-14, true, UNKNOWN"
    })
    void legacyDateAppliesToBothApplicants(LocalDate legacy, boolean assumed, String spouseStatus) {
        var base = profile(D, List.of(), null, D.minusYears(4));
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(legacy, null, null, null, null, null, null);
        var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), base.applicant(), dates,
                base.residence(), base.subscription(), base.spouse(), base.household(), base.homes(), base.winnings());
        var answers = new Answers(NONE, RECENT);
        var self = evaluate(input, ApplicantRole.SELF, answers, false);
        var spouse = evaluate(input, ApplicantRole.SPOUSE, answers, false);
        var check = condition(self, "DISQUALIFIED_WIN");
        assertThat(check.status()).isEqualTo("MET");
        assertThat(check.assumedCurrentState()).isEqualTo(assumed);
        assertThat(condition(spouse, "DISQUALIFIED_WIN").status()).isEqualTo(spouseStatus);
        assertThat(condition(spouse, "DISQUALIFIED_WIN").assumedCurrentState()).isNotEqualTo(true);
        if (assumed) {
            assertThat(self.assumedCurrentStateGroups()).containsOnlyOnce(EligibilityResult.AssumedGroup.HOUSING);
        } else {
            assertThat(self.assumedCurrentStateGroups()).isEmpty();
        }
    }

    @Test
    void partialGroupDatesDoNotRestoreHousingDateOrShareAssumptions() {
        var input = profile(null, List.of(), null, D.minusYears(4));
        var answers = new Answers(RECENT, NONE);
        var self = evaluate(input, ApplicantRole.SELF, answers, false);
        var spouse = evaluate(input, ApplicantRole.SPOUSE, answers, false);
        assertThat(condition(self, "DISQUALIFIED_WIN").status()).isEqualTo("UNKNOWN");
        assertThat(condition(self, "DISQUALIFIED_WIN").unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(self.assumedCurrentStateGroups()).isEmpty();
        assertThat(condition(spouse, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
        assertThat(condition(spouse, "DISQUALIFIED_WIN").assumedCurrentState()).isTrue();
        assertThat(spouse.assumedCurrentStateGroups()).containsExactly(EligibilityResult.AssumedGroup.HOUSING);
    }

    @Test
    void assumedNoCancellationDoesNotClearRewinningRestriction() {
        var input = profile(D.minusDays(1), wins(true), null, null);
        var result = evaluate(input, ApplicantRole.SELF, new Answers(NONE, null), false);
        assertThat(condition(result, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
        assertThat(condition(result, "DISQUALIFIED_WIN").assumedCurrentState()).isTrue();
        assertThat(condition(result, "REWINNING_RESTRICTION").status()).isEqualTo("NOT_MET");
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @Test
    void a10CorrectingCancellationLeavesGeneralWinRestrictionIntact() {
        var input = profile(D, wins(true), null, null);
        var previous = new Answers(new History(true, WIN_DATE), null);
        var before = evaluate(input, ApplicantRole.SELF, previous, false);
        var after = evaluate(input, ApplicantRole.SELF, new Answers(NONE, null), false);
        assertThat(before.status()).isEqualTo("NOT_MET");
        assertThat(condition(before, "DISQUALIFIED_WIN").status()).isEqualTo("NOT_MET");
        assertThat(condition(after, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
        assertThat(condition(after, "REWINNING_RESTRICTION")).isEqualTo(condition(before, "REWINNING_RESTRICTION"));
        assertThat(condition(after, "REWINNING_RESTRICTION").status()).isEqualTo("NOT_MET");
        assertThat(after.status()).isEqualTo("NOT_MET");
        assertThat(after.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "B01,false,false,MET,MET,MET,ALL_REQUIRED_CONDITIONS_MET",
            "B02,true,false,NOT_MET,MET,NOT_MET,REQUIRED_CONDITION_NOT_MET",
            "B03,false,true,MET,NOT_MET,NOT_MET,REQUIRED_CONDITION_NOT_MET",
            "B04,true,true,NOT_MET,NOT_MET,NOT_MET,REQUIRED_CONDITION_NOT_MET"
    })
    void restrictionsRemainIndependent(String id, boolean active, boolean canceled, String article54,
                                       String article58, String status, String reason) {
        var input = profile(D, wins(active), null, null);
        var history = canceled ? new History(true, WIN_DATE) : NONE;
        var result = evaluate(input, ApplicantRole.SELF, new Answers(history, null), false);
        assertThat(condition(result, "REWINNING_RESTRICTION").status()).as(id).isEqualTo(article54);
        assertThat(condition(result, "DISQUALIFIED_WIN").status()).isEqualTo(article58);
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.reason()).isEqualTo(reason);
        assertThat(result.deferralCauses()).isEmpty();
    }

    @Test
    void c01ReplacementSpouseDoesNotInheritFormerSpousesRestriction() {
        var before = profile(D, List.of(), null, D.minusYears(5));
        var after = profile(D, List.of(), null, D.minusMonths(1));
        var self = new History(true, WIN_DATE);
        var replacement = new Answers(self, NONE);
        assertCancellation(before, ApplicantRole.SPOUSE, new Answers(self, RECENT), "NOT_MET");
        assertCancellation(after, ApplicantRole.SPOUSE, replacement, "MET");
        assertCancellation(after, ApplicantRole.SELF, replacement, "NOT_MET");
    }

    @Test
    void c02AloneRetainsSpouseOwnershipWithoutCopyingPersonalAnswers() {
        var input = homeProfile(HomeOwner.SPOUSE, false);
        var answers = new Answers(NONE, null);
        var self = evaluate(input, ApplicantRole.SELF, answers, false);
        assertThat(condition(self, "HOUSEHOLD_HOMELESS").status()).isEqualTo("NOT_MET");
        assertThat(condition(self, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
        assertThat(condition(self, "SUBSCRIPTION_ACCOUNT_AVAILABLE").status()).isEqualTo("MET");
        var spouse = evaluate(input, ApplicantRole.SPOUSE, answers, false);
        assertThat(condition(spouse, "DISQUALIFIED_WIN").status()).isEqualTo("NOT_ANSWERED");
        assertThat(condition(spouse, "SUBSCRIPTION_ACCOUNT_AVAILABLE").status()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void c03PendingJointOwnershipPreventsAutomaticHomeDecision() {
        var confirmed = homeProfile(HomeOwner.JOINT_APPLICANT_SPOUSE, false);
        var pending = homeProfile(HomeOwner.JOINT_APPLICANT_SPOUSE, true);
        var answers = new Answers(NONE, null);
        var before = evaluate(confirmed, ApplicantRole.SELF, answers, false);
        var after = evaluate(pending, ApplicantRole.SELF, answers, false);
        assertThat(condition(before, "HOUSEHOLD_HOMELESS").status()).isEqualTo("NOT_MET");
        assertThat(condition(after, "HOUSEHOLD_HOMELESS").status()).isEqualTo("NOT_ANSWERED");
        var restored = evaluate(confirmed, ApplicantRole.SELF, answers, false);
        assertThat(condition(restored, "HOUSEHOLD_HOMELESS")).isEqualTo(condition(before, "HOUSEHOLD_HOMELESS"));
    }

    private static ProfileAnswersSnapshot homeProfile(HomeOwner owner, boolean pending) {
        var base = profile(D, List.of(), null, D.minusYears(4));
        boolean joint = owner == HomeOwner.JOINT_APPLICANT_SPOUSE;
        var facts = new ProfileAnswersSnapshot.HomeFacts(ProfileAnswersSnapshot.AssetKind.HOUSE,
                ProfileAnswersSnapshot.HousingKind.APARTMENT, BigDecimal.valueOf(90), 500_000_000L,
                (short) 2026, null, null, ProfileAnswersSnapshot.AcquisitionReason.PURCHASE,
                false, true, false, false, false, null, null, D.minusYears(2), false);
        var home = new Home("shared", owner, null, facts, pending);
        var applicant = new ProfileAnswersSnapshot.Applicant(D.minusYears(35), true, joint, false, null,
                false, 2, 0, true, (short) 1, true, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
        var spouse = new Spouse(new SpouseFacts(D.minusYears(4), true, true, false, null,
                false, null, D.minusYears(33), false, null, null, null), null, null);
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, base.maritalStatus(),
                applicant, base.confirmationDates(), base.residence(), base.subscription(), spouse,
                List.of(), List.of(home), List.of());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "C06,-1,MET,NOT_MET,",
            "C07-day,0,UNKNOWN,UNKNOWN,CHANGED_AFTER_REFERENCE_DATE",
            "C07-after,1,UNKNOWN,UNKNOWN,CHANGED_AFTER_REFERENCE_DATE"
    })
    void disposalSeparatesCurrentOwnershipFromHistory(String id, int offset, String household,
                                                      String history, String cause) {
        var input = profile(D.plusDays(2), List.of(), D.plusDays(offset), null);
        var result = evaluate(input, ApplicantRole.SELF, new Answers(NONE, null), true);
        var home = condition(result, "HOUSEHOLD_HOMELESS");
        var first = condition(result, "SP-FIRST");
        assertThat(home.status()).as(id).isEqualTo(household);
        assertThat(first.status()).isEqualTo(history);
        assertThat(home.unknownCause()).isEqualTo(cause);
        assertThat(first.unknownCause()).isEqualTo(cause);
    }

    private void assertCancellation(ProfileAnswersSnapshot input, ApplicantRole role, Answers answers, String expected) {
        var result = evaluate(input, role, answers, false);
        assertThat(result.applicant()).isEqualTo(role);
        assertThat(condition(result, "DISQUALIFIED_WIN").status()).isEqualTo(expected);
    }

    private static ConditionCheck condition(EligibilityResult result, String code) {
        var matching = result.checks().stream().filter(c -> code.equals(c.conditionCode())).toList();
        assertThat(matching).as("%s / %s", result.applicant(), code).hasSize(1);
        return matching.getFirst();
    }

    private EligibilityResult evaluate(ProfileAnswersSnapshot input, ApplicantRole role, Answers answers, boolean first) {
        var source = new EligibilitySource(1024, 1, "fixture:2026000560", D, "https://example.com/notice",
                "SEOUL", "ACTIVE", "PRIVATE", List.of("11"), first ? 2055 : 2050,
                first ? "FIRST_TIME_BUYER" : "GENERAL",
                new EligibilitySource.Model(3101, new BigDecimal("84.9409"), 1, "CONFIRMED"), List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null), HousingType.PRIVATE_APT);
        return service.evaluate(source, input, role, LocalDate.now(clock), Optional.of(answers));
    }

    private static List<Winning> wins(boolean active) {
        var facts = new ProfileAnswersSnapshot.WinningFacts(WIN_DATE, "GENERAL_LOTTERY",
                ProfileAnswersSnapshot.SupplyCategory.GENERAL_LOTTERY, ProfileAnswersSnapshot.SpecialSupplyExemption.NONE,
                active ? D.plusYears(1) : D.minusDays(1));
        return List.of(new Winning(ProfileAnswersSnapshot.WinningOwner.APPLICANT, null, facts));
    }

    private static ProfileAnswersSnapshot profile(LocalDate housing, List<Winning> wins, LocalDate sale,
                                                  LocalDate married) {
        var applicant = new ProfileAnswersSnapshot.Applicant(D.minusYears(35), true, false, sale != null, sale,
                !wins.isEmpty(), married == null ? 1 : 2, 0, true, (short) 0, true, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(D, D, housing, null, D, null, null);
        var residence = new ProfileAnswersSnapshot.Residence("11", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, "11", D.minusYears(3), null, null);
        var account = new ProfileAnswersSnapshot.Subscription(true,
                ProfileAnswersSnapshot.AccountType.HOUSING_SUBSCRIPTION_SAVINGS, D.minusYears(3),
                null, D.minusYears(3), null, null, 3_000_000L, false);
        var spouse = married == null ? null : new Spouse(new SpouseFacts(married, true, false, false, null,
                false, null, D.minusYears(33), false, null, null, null), residence, account);
        return new ProfileAnswersSnapshot(married == null ? ProfileAnswersSnapshot.ApplyingWith.ALONE
                : ProfileAnswersSnapshot.ApplyingWith.SPOUSE, married == null ? ProfileAnswersSnapshot.MaritalStatus.SINGLE
                : ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, dates, residence, account, spouse,
                List.of(), List.of(), wins);
    }
}
