package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.Model;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.housing.application.EligibilitySource.Schedule;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class MemberEligibilityServiceTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 11, 13);
    private static final AnalysisIdentity.Member MEMBER = new AnalysisIdentity.Member(42L);
    private final AnnouncementQueryService announcements = mock(AnnouncementQueryService.class);
    private final ProfileAnswerReader profiles = mock(ProfileAnswerReader.class);
    private final RuleSetCatalog rules = new RuleSetCatalog();
    private final MemberEligibilityService service = new MemberEligibilityService(announcements, profiles,
            rules, new EligibilityEvaluator(rules),
            Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void defaultApplicantRequiresMemberBeforeLookup() {
        assertThatThrownBy(() -> service.analyzeSupply(null, 1, 2, 3L))
                .isInstanceOf(NullPointerException.class).hasMessage("member");
        verifyNoInteractions(announcements, profiles);
    }

    @Test
    void explicitApplicantRequiresMemberBeforeLookup() {
        assertThatThrownBy(() -> service.analyzeSupply(null, 1, 2, 3L, ApplicantRole.SPOUSE))
                .isInstanceOf(NullPointerException.class).hasMessage("member");
        verifyNoInteractions(announcements, profiles);
    }

    @Test
    void explicitNullRoleCannotFallBackToSelf() {
        assertThatThrownBy(() -> service.analyzeSupply(MEMBER, 1, 2, null, null))
                .isInstanceOf(NullPointerException.class).hasMessage("role");
        verifyNoInteractions(announcements, profiles);
    }

    @Test
    void dualAnalysisRequiresMemberBeforeLookup() {
        assertThatThrownBy(() -> service.analyzeByApplicant(null, 1, 2, null))
                .isInstanceOf(NullPointerException.class).hasMessage("member");
        verifyNoInteractions(announcements, profiles);
    }

    @Test
    void appliesNoticeDateToAuthenticatedMembersAnswers() {
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.plusDays(7))));

        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);

        verify(profiles).findMemberAnswers(42);
        verifyNoMoreInteractions(profiles);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(check(result, "DISQUALIFIED_WIN").status()).isEqualTo("NOT_ANSWERED");
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.USER_INPUT_MISSING);
        assertThat(result.assumedCurrentStateGroups()).containsExactly(EligibilityResult.AssumedGroup.SUBSCRIPTION);
        assertThat(check(result, "HOUSEHOLDER").assumedCurrentState()).isFalse();
        assertThat(check(result, "APPLICANT_HOMELESS").unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        var amount = check(result, "SUBSCRIPTION_ACCOUNT_AMOUNT");
        assertThat(amount.status()).isEqualTo("MET");
        assertThat(amount.assumedCurrentState()).isTrue();
        assertThat(amount.reason()).contains("순위확인서");
    }

    @Test
    void laterDisposalAffectsScoreButDoesNotBlockGeneralEligibility() {
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.plusDays(7), false)));

        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);

        assertThat(check(result, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
        assertThat(check(result, "APPLICANT_HOMELESS").unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.reason()).isEqualTo("ALL_REQUIRED_CONDITIONS_MET");
        assertThat(result.deferralCauses()).isEmpty();
    }

    @Test
    void confirmsDisposalBeforeNoticeAndDepositOnNotice() {
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);

        assertThat(check(result, "APPLICANT_HOMELESS").status()).isEqualTo("MET");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_AMOUNT").assumedCurrentState()).isFalse();
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
    }

    @Test
    void invalidSupplyStopsBeforeReadingProfile() {
        var rejected = new IllegalArgumentException();
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenThrow(rejected);
        assertThatThrownBy(() -> service.analyzeSupply(MEMBER, 1, 2, 3L)).isSameAs(rejected);
        verifyNoInteractions(profiles);
    }

    @Test
    void missingProfileDoesNotFallBackToGuest() {
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(result.checks()).isEmpty();
        assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.USER_INPUT_MISSING);
    }

    @Test
    void futureUnsupportedSupplyPreservesAllCauses() {
        when(announcements.requireEligibilitySource(1, 2, 3L))
                .thenReturn(source(LocalDate.of(2026, 12, 20), HousingType.UNKNOWN));
        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.evaluationBasis()).isEqualTo(EligibilityResult.EvaluationBasis.PROJECTED_FUTURE);
        assertThat(result.deferralCauses()).containsExactlyInAnyOrder(EligibilityResult.DeferralCause.USER_INPUT_MISSING,
                EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY, EligibilityResult.DeferralCause.FUTURE_REFERENCE_DATE);
    }

    @Test
    void correctedFamilyNoticeCannotReuseOriginalRules() {
        var original = source(NOTICE, HousingType.PRIVATE_APT);
        var corrected = new EligibilitySource(1, 2, "corrected", NOTICE, original.officialUrl(),
                original.region(), "ACTIVE", "PRIVATE", List.of("11"), 2, "NEWBORN", original.model(),
                List.of(), original.recruitment(), original.housingType());
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(corrected);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);

        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.noticeRuleSetKey()).isNull();
        assertThat(result.checks()).isEmpty();
    }

    @Test
    void comparesBothApplicantsFromOneReadEvenWhenApplyingAlone() {
        var self = profile(NOTICE.minusDays(1));
        var facts = new ProfileAnswersSnapshot.SpouseFacts(NOTICE.minusYears(3), false, false, false, null,
                false, null, NOTICE.minusYears(25), false, true, true, NOTICE.minusMonths(2));
        var area = new ProfileAnswersSnapshot.Residence("41", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, "41", NOTICE.minusYears(1), null, null);
        var account = new ProfileAnswersSnapshot.Subscription(true,
                ProfileAnswersSnapshot.AccountType.HOUSING_SUBSCRIPTION_SAVINGS, NOTICE.minusMonths(6),
                null, NOTICE.minusMonths(6), null, null, 1_000_000L, false);
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, self.applicant(), self.confirmationDates(),
                self.residence(), self.subscription(), new ProfileAnswersSnapshot.Spouse(facts, area, account),
                List.of(), List.of(), List.of());
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(input));

        var results = service.analyzeByApplicant(MEMBER, 1, 2, 3L);

        verify(announcements).requireEligibilitySource(1, 2, 3L);
        verify(profiles).findMemberAnswers(42);
        var applicant = results.get(ApplicantRole.SELF);
        var spouse = results.get(ApplicantRole.SPOUSE);
        assertThat(applicant.priorityGroup()).isEqualTo("LOCAL");
        assertThat(spouse.priorityGroup()).isEqualTo("METROPOLITAN_OTHER");
        assertThat(check(applicant, "HOUSEHOLDER").status()).isEqualTo("MET");
        assertThat(check(spouse, "HOUSEHOLDER").status()).isEqualTo("NOT_MET");
        assertThat(check(applicant, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo("MET");
        assertThat(check(spouse, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo("NOT_MET");
        assertThat(check(spouse, "HOUSEHOLD_HOMELESS")).isEqualTo(check(applicant, "HOUSEHOLD_HOMELESS"));
        // ALONE에서는 이전 배우자 이력이 남아 있어도 제58조 답변으로 사용하지 않는다.
        assertThat(check(spouse, "DISQUALIFIED_WIN").status()).isEqualTo("NOT_ANSWERED");
        assertThat(ApplicantRole.SPOUSE.personal(input).paidIncomeTaxForFiveYears()).isTrue();
        assertThat(ApplicantRole.SELF.personal(input).paidIncomeTaxForFiveYears()).isNull();
    }

    @Test
    void missingSpouseNeverUsesMembersPersonalAnswers() {
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));
        var result = service.analyzeSupply(MEMBER, 1, 2, 3L, ApplicantRole.SPOUSE);
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(check(result, "DISQUALIFIED_WIN").unknownCause()).isNull();
        assertThat(result.checks())
                .isNotEmpty().allSatisfy(check -> assertThat(check.status()).isEqualTo("NOT_ANSWERED"));
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
    }

    @Test
    void missingDepositCannotDemoteToSecond() {
        var result = rankWith(NOTICE.minusYears(2), null, "11");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_AMOUNT").status()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void oneDayShortOfTwoYearsStillAllowsSecond() {
        var result = rankWith(NOTICE.minusYears(2).plusDays(1), 3_000_000L, "11");
        assertThat(result.rankGroup()).isEqualTo("SECOND");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo("NOT_MET");
    }

    @Test
    void openedAfterNoticeCannotUseSecond() {
        var result = rankWith(NOTICE.plusDays(1), 3_000_000L, "11");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_AVAILABLE").status()).isEqualTo("NOT_MET");
    }

    @Test
    void usesApplicantsProvinceForDeposit() {
        assertThat(rankWith(NOTICE.minusYears(2), 1_999_999L, "41").rankGroup()).isEqualTo("SECOND");
        assertThat(rankWith(NOTICE.minusYears(2), 2_000_000L, "41").rankGroup()).isEqualTo("FIRST");
        assertThat(rankWith(NOTICE.minusYears(2), 2_499_999L, "28").rankGroup()).isEqualTo("SECOND");
        assertThat(rankWith(NOTICE.minusYears(2), 2_500_000L, "28").rankGroup()).isEqualTo("FIRST");
    }

    @Test
    void distinguishesRecentWinFromActiveRestrictionAndMissingHistory() {
        var won = NOTICE.minusYears(2);
        assertThat(rankWithWin(won, NOTICE.minusDays(1)).rankGroup()).isEqualTo("SECOND");
        assertThat(rankWithWin(won, NOTICE.plusYears(1)).rankGroup()).isEqualTo("UNKNOWN");
        assertThat(rankWithWin(NOTICE.minusYears(6), NOTICE.minusYears(1)).rankGroup()).isEqualTo("FIRST");
        assertThat(rankWithWin(null, null).rankGroup()).isEqualTo("UNKNOWN");
    }

    private EligibilityResult rankWithWin(LocalDate won, LocalDate until) {
        var base = profile(NOTICE.minusDays(1));
        var facts = new ProfileAnswersSnapshot.WinningFacts(won, null, null, null, until);
        var win = new ProfileAnswersSnapshot.Winning(ProfileAnswersSnapshot.WinningOwner.APPLICANT, null, facts);
        var applicant = new ProfileAnswersSnapshot.Applicant(NOTICE.minusYears(35), true, false, false, null,
                true, 1, 0, true, (short) 0, true, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), applicant,
                base.confirmationDates(), base.residence(), base.subscription(), null, List.of(), List.of(), List.of(win));
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(input));
        return service.analyzeSupply(MEMBER, 1, 2, 3L);
    }

    private EligibilityResult rankWith(LocalDate joined, Long amount, String sido) {
        var base = profile(NOTICE.minusDays(1));
        var area = new ProfileAnswersSnapshot.Residence(sido, null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, sido, NOTICE.minusYears(3), null, null);
        var account = new ProfileAnswersSnapshot.Subscription(true,
                ProfileAnswersSnapshot.AccountType.HOUSING_SUBSCRIPTION_SAVINGS, joined, null, joined,
                null, null, amount, false);
        var profile = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), base.applicant(),
                base.confirmationDates(), area, account, null, List.of(), List.of(), List.of());
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile));
        return service.analyzeSupply(MEMBER, 1, 2, 3L);
    }

    private static ConditionCheck check(EligibilityResult result, String code) {
        return result.checks().stream().filter(c -> code.equals(c.conditionCode())).findFirst().orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSTITUTION_RECOMMENDATION", "RELOCATED_INSTITUTION"})
    void institutionalSupplyKeepsOriginalNoticeForBothApplicants(String type) {
        String url = "https://example.com/" + type;
        var source = noticeSource(type, NOTICE, url, "ACTIVE");
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));
        var results = service.analyzeByApplicant(MEMBER, 1, 2, 3L);
        for (var role : ApplicantRole.values()) {
            var result = results.get(role);
            assertThat(result.applicant()).isEqualTo(role);
            assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
            assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
            assertThat(result.officialUrl()).isEqualTo(url);
            assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY);
            assertThat(result.checks()).isEmpty();
            assertThat(result.receiptRouteScheduleIds()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSTITUTION_RECOMMENDATION", "RELOCATED_INSTITUTION"})
    void unavailableInstitutionalLinkRetainsOtherDeferralsAndCancellationPriority(String type) {
        var future = LocalDate.of(2026, 12, 20);
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(
                noticeSource(type, future, "  ", "ACTIVE"),
                noticeSource(type, NOTICE, null, "ACTIVE"),
                noticeSource(type, NOTICE, null, "CANCELED_CONFIRMED"));
        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.officialUrl()).isNull();
        assertThat(result.evaluationBasis()).isEqualTo(EligibilityResult.EvaluationBasis.PROJECTED_FUTURE);
        assertThat(result.deferralCauses()).containsExactlyInAnyOrder(EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY,
                EligibilityResult.DeferralCause.NOTICE_DATA_MISSING, EligibilityResult.DeferralCause.USER_INPUT_MISSING,
                EligibilityResult.DeferralCause.FUTURE_REFERENCE_DATE);
        var missing = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(missing.deferralCauses()).containsExactlyInAnyOrder(EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY,
                EligibilityResult.DeferralCause.NOTICE_DATA_MISSING, EligibilityResult.DeferralCause.USER_INPUT_MISSING);
        var canceled = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(canceled.reason()).isEqualTo("NOTICE_CANCELED");
        assertThat(canceled.deferralCauses()).doesNotContain(EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY);
    }

    @Test
    void blankGeneralNoticeLinkIsNullWithoutOverridingCancellation() {
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(
                noticeSource("GENERAL", NOTICE, "  ", "ACTIVE"),
                noticeSource("GENERAL", NOTICE, "  ", "CANCELED_CONFIRMED"));

        var missing = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(missing.officialUrl()).isNull();
        assertThat(missing.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(missing.deferralCauses()).contains(EligibilityResult.DeferralCause.NOTICE_DATA_MISSING);

        var canceled = service.analyzeSupply(MEMBER, 1, 2, 3L);
        assertThat(canceled.officialUrl()).isNull();
        assertThat(canceled.reason()).isEqualTo("NOTICE_CANCELED");
    }

    private static EligibilitySource noticeSource(String type, LocalDate date, String url, String status) {
        var base = source(date, HousingType.PRIVATE_APT);
        return new EligibilitySource(1, 2, "example:institution", date, url, base.region(), status, "PRIVATE",
                List.of("11"), 2, type, base.model(), List.of(), base.recruitment(), base.housingType());
    }

    private static final Model AVAILABLE = new Model(3101, new BigDecimal("84.9409"), 51, "CONFIRMED");
    private static final LocalDate RECEIPT = LocalDate.of(2026, 11, 24);
    private static final Schedule FIRST_LOCAL = new Schedule(4103, "PRIORITY_1_RECEIPT", RECEIPT, RECEIPT, "LOCAL");
    private static final MemberEligibilityDecision MET =
            new MemberEligibilityDecision("MET", "ALL_REQUIRED_CONDITIONS_MET", List.of());

    @Test
    void receiptRequiresConfirmedPositiveQuantity() {
        for (var model : java.util.Arrays.asList(null, new Model(3101, null, null, "CONFIRMED"),
                new Model(3101, null, 0, "CONFIRMED"), new Model(3101, null, 1, "UNKNOWN"))) {
            assertThat(routes(model, "FIRST", "LOCAL", MET, FIRST_LOCAL)).isEmpty();
        }
    }

    @Test
    void summaryAndCommonSpecialSchedulesNeverReplaceRankedReceipt() {
        var summary = new Schedule(4101, "RECEIPT", RECEIPT, RECEIPT, null);
        var special = new Schedule(4102, "SPECIAL_RECEIPT", RECEIPT, RECEIPT, null);
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, summary, special)).isEmpty();
        assertThat(routes(AVAILABLE, "UNKNOWN", "LOCAL", MET, FIRST_LOCAL)).isEmpty();
        assertThat(routes(AVAILABLE, "SECOND", "LOCAL", MET, FIRST_LOCAL)).isEmpty();
        assertThat(routes(AVAILABLE, "FIRST", "UNKNOWN", MET, FIRST_LOCAL)).isEmpty();
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, summary, special, FIRST_LOCAL)).containsExactly("4103");
    }

    @Test
    void onlyOneUnambiguousAreaSlotCanMatch() {
        var common = new Schedule(1, FIRST_LOCAL.type(), RECEIPT, RECEIPT, null);
        var other = new Schedule(2, FIRST_LOCAL.type(), RECEIPT, RECEIPT, "OTHER_AREA");
        var province = new Schedule(3, FIRST_LOCAL.type(), RECEIPT, RECEIPT, "PROVINCE");
        var duplicate = new Schedule(4, FIRST_LOCAL.type(), RECEIPT, RECEIPT, "LOCAL");
        assertThat(routes(AVAILABLE, "FIRST", "UNKNOWN", MET, common)).containsExactly("1");
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, common, FIRST_LOCAL)).isEmpty();
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, duplicate, FIRST_LOCAL)).isEmpty();
        assertThat(routes(AVAILABLE, "FIRST", "METROPOLITAN_OTHER", MET, province, other)).isEmpty();
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, province, other, FIRST_LOCAL)).containsExactly("4103");
    }

    @Test
    void incompleteOrContradictoryScheduleCannotProduceCandidate() {
        for (var slot : List.of(new Schedule(0, FIRST_LOCAL.type(), RECEIPT, RECEIPT, "LOCAL"),
                new Schedule(1, FIRST_LOCAL.type(), null, RECEIPT, "LOCAL"),
                new Schedule(2, FIRST_LOCAL.type(), RECEIPT, null, "LOCAL"),
                new Schedule(3, FIRST_LOCAL.type(), RECEIPT, RECEIPT.minusDays(1), "LOCAL"),
                new Schedule(4, FIRST_LOCAL.type(), NOTICE.minusDays(1), RECEIPT, "LOCAL"))) {
            assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, slot)).isEmpty();
        }
    }

    @Test
    void failedOrUnverifiedApplicationDoesNotSuggestReceipt() {
        var failed = new MemberEligibilityDecision("NOT_MET", "REQUIRED_CONDITION_NOT_MET", List.of());
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", failed, FIRST_LOCAL)).isEmpty();
        for (String reason : List.of("MORE_INPUT_REQUIRED", "MISSING_NOTICE_EVIDENCE", "FUTURE_REFERENCE_DATE",
                "UNSUPPORTED_SUPPLY", "NOTICE_CANCELED", "RULE_NOT_VERIFIED")) {
            var review = new MemberEligibilityDecision("NEEDS_REVIEW", reason, List.of());
            assertThat(routes(AVAILABLE, "FIRST", "LOCAL", review, FIRST_LOCAL)).as(reason).isEmpty();
        }
    }

    private static List<String> routes(Model model, String rank, String priority, MemberEligibilityDecision decision,
                                       Schedule... slots) {
        var source = new EligibilitySource(1024, 1, "fixture:2026000560", NOTICE, "https://example.com/notice",
                "SEOUL", "ACTIVE", "PRIVATE", List.of("11"), 2050, "GENERAL", model, List.of(slots),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null), HousingType.PRIVATE_APT);
        return MemberEligibilityService.receiptRoutes(source, rank, priority, decision);
    }

    private static EligibilitySource source(LocalDate notice, HousingType type) {
        return new EligibilitySource(1, 1, "fixture:2026000560", notice, "https://example.com/notice",
                "SEOUL", "ACTIVE", "PRIVATE", List.of("11"), 2, "GENERAL",
                new EligibilitySource.Model(3, new BigDecimal("84.9409"), 1, "CONFIRMED"), List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null), type);
    }

    private static ProfileAnswersSnapshot profile(LocalDate sale) {
        return profile(sale, null);
    }

    @Test
    void sameNonHeadHasDifferentRanksByRegulation() {
        var input = profile(NOTICE.minusDays(1), false, false, NOTICE);
        var regulated = service.evaluate(collected(RegulationStatus.REGULATED), input, ApplicantRole.SELF, NOTICE);
        var exempt = service.evaluate(collected(RegulationStatus.NOT_REGULATED), input, ApplicantRole.SELF, NOTICE);

        assertThat(regulated.rankGroup()).isEqualTo("SECOND");
        assertThat(check(regulated, "HOUSEHOLDER").status()).isEqualTo("NOT_MET");
        assertThat(exempt.rankGroup()).isEqualTo("FIRST");
        assertThat(exempt.checks()).extracting(ConditionCheck::conditionCode)
                .doesNotContain("HOUSEHOLDER", "HOUSEHOLD_UNDER_TWO_HOMES", "NO_RECENT_WIN");
        assertThat(check(exempt, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
    }

    @Test
    void unregulatedExemptionDoesNotRemoveDisqualifiedWinRestriction() {
        var input = profile(NOTICE.minusDays(1), null, true, NOTICE);
        var source = collected(RegulationStatus.NOT_REGULATED);
        var cancellations = new DisqualifiedWinPolicy.Answers(
                new DisqualifiedWinPolicy.History(true, NOTICE.minusMonths(6)), null);
        var result = service.evaluate(source, input, ApplicantRole.SELF, NOTICE, cancellations);

        assertThat(check(result, "REWINNING_RESTRICTION").status()).isEqualTo("MET");
        assertThat(check(result, "DISQUALIFIED_WIN").status()).isEqualTo("NOT_MET");
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(service.evaluate(source, input, ApplicantRole.SELF, NOTICE).rankGroup()).isEqualTo("UNKNOWN");
        var unconfirmed = service.evaluate(source, profile(NOTICE.minusDays(1)), ApplicantRole.SELF, NOTICE, cancellations);
        assertThat(check(unconfirmed, "DISQUALIFIED_WIN").status()).isEqualTo("UNKNOWN");
        assertThat(unconfirmed.rankGroup()).isEqualTo("UNKNOWN");
    }

    @Test
    void commonScoreReportsConfirmedShortfallAndRegulatedPeriodOnly() {
        var input = profile(NOTICE.minusDays(1), false, true, NOTICE);
        var joined = NOTICE.minusMonths(18);
        var account = new ProfileAnswersSnapshot.Subscription(true,
                ProfileAnswersSnapshot.AccountType.HOUSING_SUBSCRIPTION_SAVINGS, joined, null, joined,
                null, null, 2_900_000L, false);
        var answers = new ProfileAnswersSnapshot(input.applyingWith(), input.maritalStatus(), input.applicant(),
                input.confirmationDates(), input.residence(), account, null, List.of(), List.of(), List.of());
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(answers));
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(collected(RegulationStatus.REGULATED),
                collected(RegulationStatus.NOT_REGULATED), collected(RegulationStatus.UNKNOWN));

        var regulated = service.score(MEMBER, 1, 2);
        assertThat(regulated.rank()).isEqualTo("SECOND");
        assertThat(regulated.improvementHints()).anyMatch(h -> "SUBSCRIPTION_ACCOUNT_PERIOD".equals(h.conditionCode())
                && joined.plusMonths(24).equals(h.estimatedEligibleOn()));
        assertThat(regulated.improvementHints()).anyMatch(h -> "SUBSCRIPTION_ACCOUNT_AMOUNT".equals(h.conditionCode())
                && "3000000".equals(h.targetValue()));
        var unregulated = service.score(MEMBER, 1, 2);
        assertThat(unregulated.improvementHints()).allMatch(h -> h.estimatedEligibleOn() == null);
        assertThat(unregulated.improvementHints()).anyMatch(h -> "3000000".equals(h.targetValue()));
        var unknown = service.score(MEMBER, 1, 2);
        assertThat(unknown.rank()).isEqualTo("UNKNOWN");
        assertThat(unknown.improvementHints()).extracting(h -> h.conditionCode())
                .doesNotContain("SUBSCRIPTION_ACCOUNT_AMOUNT", "SUBSCRIPTION_ACCOUNT_PERIOD");
    }

    @Test
    void commonScoreAggregatesModelsWithoutAssumingNoticeSpecificScoring() {
        var base = collected(RegulationStatus.REGULATED);
        var larger = new EligibilitySource(1, 1, "collected", NOTICE, base.officialUrl(), "SEOUL", "ACTIVE",
                "PRIVATE", List.of("11"), 2, "GENERAL", new Model(4, new BigDecimal("102"), 1, "CONFIRMED"),
                List.of(), base.recruitment(), base.housingType(), base.regulatedArea());
        var candidate = mock(AnnouncementQueryService.CandidateNotice.class);
        when(candidate.announcementId()).thenReturn(1L);
        when(candidate.revision()).thenReturn(1L);
        when(candidate.eligibilitySources()).thenReturn(List.of(base)).thenReturn(List.of(base, larger));
        when(announcements.findActiveCandidatesByIds(List.of(1L))).thenReturn(List.of(candidate));
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(base);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1), false, true, NOTICE)));

        var single = service.score(MEMBER, 1, 2);
        assertThat(single.rank()).isEqualTo("FIRST");
        assertThat(single.status()).isEqualTo(EligibilityMvpContract.ScoreResultStatus.NEEDS_REVIEW);
        assertThat(single.items()).isNotEmpty();
        var mixed = service.score(MEMBER, 1, 2);
        assertThat(mixed.rank()).isEqualTo("UNKNOWN");
        assertThat(mixed.improvementHints()).extracting(h -> h.conditionCode())
                .doesNotContain("SUBSCRIPTION_ACCOUNT_AMOUNT");
    }

    private static EligibilitySource collected(RegulationStatus status) {
        var base = source(NOTICE, HousingType.PRIVATE_APT);
        return new EligibilitySource(1, 1, "collected", NOTICE, base.officialUrl(), "SEOUL", "ACTIVE",
                "PRIVATE", List.of("11"), 2, "GENERAL", base.model(), List.of(), base.recruitment(),
                base.housingType(), new EligibilitySource.RegulatedArea(status, status));
    }

    private static ProfileAnswersSnapshot profile(LocalDate sale, Boolean cancelled) {
        return profile(sale, cancelled, true, null);
    }

    private static ProfileAnswersSnapshot profile(LocalDate sale, Boolean cancelled, boolean head, LocalDate housingDate) {
        var applicant = new ProfileAnswersSnapshot.Applicant(NOTICE.minusYears(30), head, false, true, sale,
                false, 1, 0, true, (short) 0, true, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, cancelled, null);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(NOTICE, NOTICE, housingDate, null,
                sale.isAfter(NOTICE) ? sale : NOTICE, null, null);
        var residence = new ProfileAnswersSnapshot.Residence("11", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, "11", NOTICE.minusYears(3), null, null);
        var account = new ProfileAnswersSnapshot.Subscription(true,
                ProfileAnswersSnapshot.AccountType.HOUSING_SUBSCRIPTION_SAVINGS, NOTICE.minusYears(3),
                null, NOTICE.minusYears(3), null, null, 3_000_000L, false);
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.SINGLE, applicant, dates, residence, account,
                null, List.of(), List.of(), List.of());
    }



    @Test
    void rejectsNullIdentityWhenSummarizing() {
        assertThatThrownBy(() -> service.summarize(null))
                .isInstanceOfSatisfying(ApiException.class, MemberEligibilityServiceTest::assertAuthenticationRequired);
        verifyNoInteractions(profiles);
    }



    @Test
    void rejectsNullIdentityBeforeLookingUpValidSupply() {
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));

        assertThatThrownBy(() -> service.score(null, 1, 2))
                .isInstanceOfSatisfying(ApiException.class, MemberEligibilityServiceTest::assertAuthenticationRequired);
        verifyNoInteractions(announcements, profiles);
    }



    @Test
    void rejectsAnonymousIdentityBeforeLookingUpMissingSupply() {
        // 인증되지 않은 요청에는 공고·공급의 존재 여부를 노출하지 않는다.
        var anonymous = new AnalysisIdentity.Anonymous();
        when(announcements.requireEligibilitySource(1, 2, null)).thenThrow(ApiException.resourceNotFound());

        assertThatThrownBy(() -> service.score(anonymous, 1, 2))
                .isInstanceOfSatisfying(ApiException.class, MemberEligibilityServiceTest::assertAuthenticationRequired);
        verifyNoInteractions(announcements, profiles);
    }



    private static void assertAuthenticationRequired(ApiException exception) {
        assertThat(exception.status()).isEqualTo(401);
        assertThat(exception.error().code()).isEqualTo("AUTHENTICATION_REQUIRED");
    }
}
