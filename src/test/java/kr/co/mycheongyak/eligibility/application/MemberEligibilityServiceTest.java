package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.Model;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.housing.application.EligibilitySource.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.EligibilitySource.Schedule;
import kr.co.mycheongyak.housing.application.EligibilitySource.SupplyQuantity;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void passesMembershipToEvaluatorForIdenticalAnswers(boolean member) {
        var evaluator = spy(new EligibilityEvaluator(rules));
        var analysis = new MemberEligibilityService(announcements, profiles, rules, evaluator,
                Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC));
        var source = source(NOTICE, HousingType.PRIVATE_APT);
        var input = profile(NOTICE.minusDays(1));
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source);
        var identity = identityWithAnswers(member, input);

        analysis.analyzeSupply(identity, 1, 2, 3L);

        verify(evaluator).evaluate(source, ApplicantRole.SELF.personal(input), rules.selectMember(source), member);
    }

    private AnalysisIdentity identityWithAnswers(boolean member, ProfileAnswersSnapshot input) {
        if (member) {
            when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(input));
            return MEMBER;
        }
        var answers = mock(GuestAnswers.class);
        when(profiles.fromGuestAnswers(answers)).thenReturn(input);
        return new AnalysisIdentity.Guest(answers);
    }

    @ParameterizedTest(name = "시도 {0}, 회원 {1}, 해외 체류 초과 {2} → {3}")
    @CsvSource({
            "11, true,  NO,  NOT_ANSWERED,",
            "41, true,  NO,  NOT_ANSWERED,",
            "28, false, NO,  NOT_ANSWERED,",
            "28, true,  YES, UNKNOWN, RULE_NOT_VERIFIED",
            "28, true,     , NOT_ANSWERED,"
    })
    void doesNotAssumeResidenceWhenStartDateExceptionIsUnavailable(
            String sido, boolean member, ProfileAnswersSnapshot.OverseasStay overseas,
            String expectedStatus, String expectedCause) {
        var base = profile(NOTICE.minusDays(1));
        var area = new ProfileAnswersSnapshot.Residence(sido, null, overseas, null, true, null, null, null, null);
        var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), base.applicant(),
                base.confirmationDates(), area, null, null, List.of(), List.of(), List.of());
        var identity = identityWithAnswers(member, input);
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));

        var result = service.analyzeSupply(identity, 1, 2, 3L);

        for (String code : List.of("APPLICATION_RESIDENCE", "REGIONAL_RESIDENCE_PRIORITY")) {
            var condition = check(result, code);
            assertThat(condition.status()).as(code).isEqualTo(expectedStatus);
            assertThat(condition.unknownCause()).as(code).isEqualTo(expectedCause);
            assertThat(condition.assumedCurrentState()).as(code).isNull();
            assertThat(condition.reason()).as(code).doesNotContain("추정");
        }
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.assumedCurrentStateGroups()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void assumesMetropolitanOtherForIncheonMemberWithoutResidenceStartDate(boolean withSubscription) {
        var base = profile(NOTICE.minusDays(1));
        var area = new ProfileAnswersSnapshot.Residence("28", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, null, null, null, null);
        var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), base.applicant(),
                base.confirmationDates(), area, withSubscription ? base.subscription() : null,
                null, List.of(), List.of(), List.of());
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(input));

        var result = service.analyzeSupply(MEMBER, 1, 2, 3L);

        var application = check(result, "APPLICATION_RESIDENCE");
        var priority = check(result, "REGIONAL_RESIDENCE_PRIORITY");
        assertThat(application.status()).isEqualTo("MET");
        assertThat(priority.status()).isEqualTo("NOT_MET");
        assertThat(result.priorityGroup()).isEqualTo("METROPOLITAN_OTHER");
        assertThat(application.assumedCurrentState()).isTrue();
        assertThat(priority.assumedCurrentState()).isTrue();
        assertThat(result.assumedCurrentStateGroups()).containsExactly(EligibilityResult.AssumedGroup.SUBSCRIPTION);
        assertThat(application.reason()).contains("현재 인천", "공고일", "신청 대상 지역", "추정");
        assertThat(priority.reason()).contains("현재 인천", "공고일", "수도권 기타지역", "추정");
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
        var input = profileWithWin(profile(NOTICE.minusDays(1)), won, until);
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source(NOTICE, HousingType.PRIVATE_APT));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(input));
        return service.analyzeSupply(MEMBER, 1, 2, 3L);
    }

    private static ProfileAnswersSnapshot profileWithWin(ProfileAnswersSnapshot base, LocalDate won, LocalDate until) {
        var facts = new ProfileAnswersSnapshot.WinningFacts(won, null, null, null, until);
        var win = new ProfileAnswersSnapshot.Winning(ProfileAnswersSnapshot.WinningOwner.APPLICANT, null, facts);
        var applicant = new ProfileAnswersSnapshot.Applicant(NOTICE.minusYears(35), true, false, false, null,
                true, 1, 0, true, (short) 0, true, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        return new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), applicant,
                base.confirmationDates(), base.residence(), base.subscription(), null, List.of(), List.of(), List.of(win));
    }

    @Test
    void activeRewinningRestrictionAppliesOnlyToRegulatedGeneralSupply() {
        var input = profileWithWin(profile(NOTICE.minusDays(1), false, true, NOTICE),
                NOTICE.minusYears(1), NOTICE.plusYears(1));
        var regulated = service.evaluate(collected(RegulationStatus.REGULATED), input, ApplicantRole.SELF, NOTICE, true);
        var exempt = service.evaluate(collected(RegulationStatus.NOT_REGULATED), input, ApplicantRole.SELF, NOTICE, true);

        assertThat(check(regulated, "REWINNING_RESTRICTION").status()).isEqualTo("NOT_MET");
        assertThat(check(exempt, "REWINNING_RESTRICTION").status()).isEqualTo("MET");
    }

    @ParameterizedTest
    @CsvSource({"2499999, NOT_MET", "2500000, MET"})
    void checksIncheonDepositWithoutResidenceStartDate(long amount, String expectedStatus) {
        var area = new ProfileAnswersSnapshot.Residence("28", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, null, null, null, null);

        var result = rankWithResidence(NOTICE.minusYears(2), amount, area);

        assertThat(check(result, "APPLICATION_RESIDENCE").assumedCurrentState()).isTrue();
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_AMOUNT").status()).isEqualTo(expectedStatus);
    }

    private EligibilityResult rankWith(LocalDate joined, Long amount, String sido) {
        var area = new ProfileAnswersSnapshot.Residence(sido, null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, sido, NOTICE.minusYears(3), null, null);
        return rankWithResidence(joined, amount, area);
    }

    private EligibilityResult rankWithResidence(LocalDate joined, Long amount, ProfileAnswersSnapshot.Residence area) {
        var base = profile(NOTICE.minusDays(1));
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

    // 공급 ID로 필터링된 일반 접수만 전달한다. 전체 접수 요약 제외는 AnnouncementSyncTest에서 검증한다.
    private static final Schedule GENERAL_RECEIPT =
            new Schedule(4201, "RECEIPT", RECEIPT, RECEIPT.plusDays(1), null);

    private static final List<String> INSTITUTIONAL_TYPES =
            List.of("INSTITUTION_RECOMMENDATION", "RELOCATED_INSTITUTION");

    private static Stream<Arguments> remainingSpecialSupplies() {
        var specialTypes = Stream.concat(Stream.of(FamilySupply.values()).map(FamilySupply::name),
                INSTITUTIONAL_TYPES.stream()).toList();
        return remainingCombinations(specialTypes);
    }

    private static Stream<RemainingSupplyKind> remainingKinds() {
        return Stream.of(RemainingSupplyKind.POST_UNRANKED, RemainingSupplyKind.ILLEGAL_RESUPPLY,
                RemainingSupplyKind.OPTIONAL_SUPPLY);
    }

    private static Stream<Arguments> remainingCombinations(List<String> specialTypes) {
        return remainingKinds().flatMap(kind -> specialTypes.stream().map(type -> Arguments.of(kind, type)));
    }

    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("remainingSpecialSupplies")
    void remainingSpecialSupplySkipsEligibilityChecksAndReceiptRoutes(RemainingSupplyKind kind, String supplyType) {
        var result = analyzeRemainingSpecialSupply(kind, supplyType, "https://example.com/notice", "ACTIVE");
        assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY);
        assertUnsupportedRemainingSupply(result);
    }

    private static Stream<Arguments> remainingFamilySuppliesWithMissingUrl() {
        return remainingSpecialSuppliesWithMissingUrl(Stream.of(FamilySupply.values()).map(FamilySupply::name).toList());
    }

    @ParameterizedTest(name = "{0} / {1} / active / URL=[{2}]")
    @MethodSource("remainingFamilySuppliesWithMissingUrl")
    void remainingFamilySupplyStaysUnsupportedWithoutOfficialUrl(
            RemainingSupplyKind kind, String supplyType, String officialUrl) {
        var result = analyzeRemainingSpecialSupply(kind, supplyType, officialUrl, "ACTIVE");

        assertThat(result.officialUrl()).isNull();
        assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY);
        assertUnsupportedRemainingSupply(result);
    }

    private static Stream<Arguments> remainingInstitutionalSuppliesWithMissingUrl() {
        return remainingSpecialSuppliesWithMissingUrl(INSTITUTIONAL_TYPES);
    }

    private static Stream<Arguments> remainingSpecialSuppliesWithMissingUrl(List<String> specialTypes) {
        return remainingKinds().flatMap(kind -> specialTypes.stream()
                .flatMap(type -> missingOfficialUrls().map(url -> Arguments.of(kind, type, url))));
    }

    @ParameterizedTest(name = "{0} / {1} / active / URL=[{2}]")
    @MethodSource("remainingInstitutionalSuppliesWithMissingUrl")
    void remainingInstitutionalSupplyAddsMissingEvidenceWithoutOfficialUrl(
            RemainingSupplyKind kind, String supplyType, String officialUrl) {
        var result = analyzeRemainingSpecialSupply(kind, supplyType, officialUrl, "ACTIVE");
        assertThat(result.officialUrl()).isNull();
        assertThat(result.deferralCauses()).containsExactlyInAnyOrder(
                EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY, EligibilityResult.DeferralCause.NOTICE_DATA_MISSING);
        assertUnsupportedRemainingSupply(result);
    }

    @ParameterizedTest(name = "{0} / {1} / canceled with official URL")
    @MethodSource("remainingSpecialSupplies")
    void cancellationTakesPriorityForRemainingSpecialSupplyWithUrl(RemainingSupplyKind kind, String supplyType) {
        String url = "https://example.com/notice";
        var result = analyzeRemainingSpecialSupply(kind, supplyType, url, "CANCELED_CONFIRMED");

        assertThat(result.officialUrl()).isEqualTo(url);
        assertCanceledRemainingSpecialSupply(result);
    }

    @ParameterizedTest(name = "{0} / {1} / canceled / URL=[{2}]")
    @MethodSource({"remainingInstitutionalSuppliesWithMissingUrl", "remainingFamilySuppliesWithMissingUrl"})
    void cancellationTakesPriorityForRemainingSpecialSupplyWithoutUrl(
            RemainingSupplyKind kind, String supplyType, String officialUrl) {
        var result = analyzeRemainingSpecialSupply(kind, supplyType, officialUrl, "CANCELED_CONFIRMED");

        assertThat(result.officialUrl()).isNull();
        assertCanceledRemainingSpecialSupply(result);
    }

    private static void assertCanceledRemainingSpecialSupply(EligibilityResult result) {
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("NOTICE_CANCELED");
        assertThat(result.deferralCauses()).isEmpty();
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    private EligibilityResult analyzeRemainingSpecialSupply(RemainingSupplyKind kind, String supplyType, String url,
                                                            String sourceStatus) {
        var recruitment = new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.REMAINING, kind);
        var special = new Schedule(4202, "SPECIAL_RECEIPT", RECEIPT, RECEIPT, null);
        var source = new EligibilitySource(1024, 1, "fixture:remaining-special", NOTICE, url,
                "SEOUL", sourceStatus, "PRIVATE", List.of("11"), 2050, supplyType, AVAILABLE, List.of(special),
                recruitment, HousingType.PRIVATE_APT);
        when(announcements.requireEligibilitySource(1024, 2050, 3101L)).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        return service.analyzeSupply(MEMBER, 1024, 2050, 3101L);
    }

    private static void assertUnsupportedRemainingSupply(EligibilityResult result) {
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
        assertThat(result.checks()).isEmpty();
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.score()).isNull();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @ParameterizedTest(name = "{0} / canceled general supply")
    @MethodSource("remainingKinds")
    void canceledRemainingGeneralSupplyBlocksReceiptForSelectedModel(RemainingSupplyKind kind) {
        String url = "https://example.com/notice";
        assertCanceledRemainingGeneralSupply(kind, url, url);
    }

    @ParameterizedTest(name = "{0} / canceled general supply / URL=[{1}]")
    @MethodSource("remainingKindsWithMissingUrl")
    void remainingGeneralCancellationTakesPriorityOverMissingNoticeEvidence(
            RemainingSupplyKind kind, String officialUrl) {
        assertCanceledRemainingGeneralSupply(kind, officialUrl, null);
    }

    private static Stream<String> missingOfficialUrls() {
        return Stream.of(null, "", "   ");
    }

    private static Stream<Arguments> remainingKindsWithMissingUrl() {
        return remainingKinds().flatMap(kind -> missingOfficialUrls().map(url -> Arguments.of(kind, url)));
    }

    @ParameterizedTest(name = "{0} / active general supply / URL=[{1}]")
    @MethodSource("remainingKindsWithMissingUrl")
    void activeRemainingGeneralSupplyWithoutOfficialUrlBlocksReceipt(RemainingSupplyKind kind, String officialUrl) {
        var result = analyzeRemainingGeneralSupply(kind, officialUrl, "ACTIVE");

        assertThat(result.officialUrl()).isNull();
        assertThat(result.housingModelId()).isEqualTo(Long.toString(AVAILABLE.id()));
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
        assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.NOTICE_DATA_MISSING);
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    private EligibilityResult analyzeRemainingGeneralSupply(RemainingSupplyKind kind, String officialUrl,
                                                            String sourceStatus) {
        var recruitment = new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.REMAINING, kind);
        var source = new EligibilitySource(1024, 1, "fixture:remaining-general", NOTICE, officialUrl,
                "SEOUL", sourceStatus, "PRIVATE", List.of("11"), 2050, "GENERAL",
                AVAILABLE, List.of(GENERAL_RECEIPT), recruitment, HousingType.PRIVATE_APT);
        when(announcements.requireEligibilitySource(1024, 2050, AVAILABLE.id())).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        return service.analyzeSupply(MEMBER, 1024, 2050, AVAILABLE.id());
    }

    private void assertCanceledRemainingGeneralSupply(RemainingSupplyKind kind, String officialUrl,
                                                      String expectedUrl) {
        var result = analyzeRemainingGeneralSupply(kind, officialUrl, "CANCELED_CONFIRMED");

        assertThat(result.officialUrl()).isEqualTo(expectedUrl);
        assertThat(result.housingModelId()).isEqualTo(Long.toString(AVAILABLE.id()));
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("NOTICE_CANCELED");
        assertThat(result.deferralCauses()).isEmpty();
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
    }

    @Test
    void remainingPostUsesGeneralReceiptWithoutRank() {
        assertThat(remainingRoutes(RemainingSupplyKind.POST_UNRANKED, "PRIVATE", "GENERAL",
                AVAILABLE, MET, GENERAL_RECEIPT)).containsExactly("4201");
    }

    @Test
    void illegalResupplyUsesGeneralReceiptWithoutRank() {
        assertThat(remainingRoutes(RemainingSupplyKind.ILLEGAL_RESUPPLY, "PRIVATE", "GENERAL",
                AVAILABLE, MET, GENERAL_RECEIPT)).containsExactly("4201");
    }

    @Test
    void optionalSupplySelectsOnlyGeneralReceiptWithoutRank() {
        assertThat(remainingRoutes(AVAILABLE, MET, FIRST_LOCAL, GENERAL_RECEIPT)).containsExactly("4201");
    }

    @Test
    void remainingReceiptRejectsFailedApplication() {
        var failed = new MemberEligibilityDecision("NOT_MET", "REQUIRED_CONDITION_NOT_MET", List.of());
        assertThat(remainingRoutes(AVAILABLE, failed, GENERAL_RECEIPT)).isEmpty();
    }

    @Test
    void remainingReceiptRejectsPartialRulesEvenWithConfirmedQuantity() {
        var partial = new MemberEligibilityDecision("NEEDS_REVIEW", "PARTIAL_RULES", List.of());
        assertThat(remainingRoutes(AVAILABLE, partial, GENERAL_RECEIPT)).isEmpty();
    }

    @Test
    void remainingReceiptRejectsUnverifiedEligibility() {
        for (String reason : List.of("RULE_NOT_VERIFIED", "MORE_INPUT_REQUIRED", "MISSING_NOTICE_EVIDENCE",
                "FUTURE_REFERENCE_DATE", "UNSUPPORTED_SUPPLY", "NOTICE_CANCELED")) {
            var review = new MemberEligibilityDecision("NEEDS_REVIEW", reason, List.of());
            assertThat(remainingRoutes(AVAILABLE, review, GENERAL_RECEIPT)).as(reason).isEmpty();
        }
    }

    @Test
    void remainingReceiptRequiresSelectedModel() {
        assertThat(remainingRoutes(null, MET, GENERAL_RECEIPT)).isEmpty();
    }

    @Test
    void remainingReceiptRequiresKnownConfirmedQuantity() {
        for (var model : List.of(new Model(3101, null, 1, "UNKNOWN"), new Model(3101, null, null, "CONFIRMED"))) {
            assertThat(remainingRoutes(model, MET, GENERAL_RECEIPT)).as("model=%s", model).isEmpty();
        }
    }

    @Test
    void remainingReceiptRejectsNonPositiveQuantity() {
        for (int count : List.of(0, -1)) {
            var model = new Model(3101, null, count, "CONFIRMED");
            assertThat(remainingRoutes(model, MET, GENERAL_RECEIPT)).as("count=%s", count).isEmpty();
        }
    }

    @Test
    void remainingReceiptRequiresSupplySchedule() {
        assertThat(remainingRoutes(AVAILABLE, MET)).isEmpty();
    }

    @Test
    void remainingReceiptNeverFallsBackToSpecialOrRankedSlots() {
        var special = new Schedule(4202, "SPECIAL_RECEIPT", RECEIPT, RECEIPT, null);
        var second = new Schedule(4203, "PRIORITY_2_RECEIPT", RECEIPT, RECEIPT, null);
        for (var slot : List.of(special, FIRST_LOCAL, second)) {
            assertThat(remainingRoutes(AVAILABLE, MET, slot)).as(slot.type()).isEmpty();
        }
    }

    @Test
    void remainingReceiptRejectsAmbiguousGeneralSlots() {
        var duplicate = new Schedule(4202, "RECEIPT", RECEIPT, RECEIPT.plusDays(1), null);
        assertThat(remainingRoutes(AVAILABLE, MET, GENERAL_RECEIPT, duplicate)).isEmpty();
    }

    @Test
    void remainingReceiptRejectsInvalidIdOrDates() {
        for (var slot : List.of(new Schedule(0, "RECEIPT", RECEIPT, RECEIPT, null),
                new Schedule(4201, "RECEIPT", null, RECEIPT, null),
                new Schedule(4201, "RECEIPT", RECEIPT, null, null),
                new Schedule(4201, "RECEIPT", RECEIPT, RECEIPT.minusDays(1), null),
                new Schedule(4201, "RECEIPT", NOTICE.minusDays(1), RECEIPT, null))) {
            assertThat(remainingRoutes(AVAILABLE, MET, slot)).as("slot=%s", slot).isEmpty();
        }
    }

    @Test
    void remainingReceiptAllowsSingleDayWithOneAvailableHousehold() {
        var model = new Model(3101, null, 1, "CONFIRMED");
        var day = new Schedule(4204, "RECEIPT", RECEIPT, RECEIPT, null);
        assertThat(remainingRoutes(model, MET, day)).containsExactly("4204");
    }

    @Test
    void remainingReceiptRejectsUnsupportedSupplyOrClassification() {
        var optional = RemainingSupplyKind.OPTIONAL_SUPPLY;
        assertThat(remainingRoutes(optional, "PRIVATE", "NEWLYWED", AVAILABLE, MET, GENERAL_RECEIPT)).isEmpty();
        assertThat(remainingRoutes(optional, "UNKNOWN", "GENERAL", AVAILABLE, MET, GENERAL_RECEIPT)).isEmpty();
        assertThat(remainingRoutes(RemainingSupplyKind.UNKNOWN, "PRIVATE", "GENERAL",
                AVAILABLE, MET, GENERAL_RECEIPT)).isEmpty();
    }

    @Test
    void mainSupplyStillRequiresTheMatchingRankEvenWithGeneralReceipt() {
        var second = new Schedule(4203, "PRIORITY_2_RECEIPT", RECEIPT, RECEIPT, "LOCAL");
        var slots = new Schedule[] {GENERAL_RECEIPT, FIRST_LOCAL, second};
        assertThat(routes(AVAILABLE, "FIRST", "LOCAL", MET, slots)).containsExactly("4103");
        assertThat(routes(AVAILABLE, "SECOND", "LOCAL", MET, slots)).containsExactly("4203");
        assertThat(routes(AVAILABLE, "UNKNOWN", "LOCAL", MET, slots)).isEmpty();
    }

    private static List<String> remainingRoutes(Model model, MemberEligibilityDecision decision, Schedule... slots) {
        return remainingRoutes(RemainingSupplyKind.OPTIONAL_SUPPLY, "PRIVATE", "GENERAL", model, decision, slots);
    }

    private static List<String> remainingRoutes(RemainingSupplyKind kind, String classification, String supplyType,
                                                Model model, MemberEligibilityDecision decision, Schedule... slots) {
        var recruitment = new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.REMAINING, kind);
        var source = new EligibilitySource(1024, 1, "fixture:remaining", NOTICE, "https://example.com/notice",
                "SEOUL", "ACTIVE", classification, List.of("11"), 2050, supplyType, model, List.of(slots),
                recruitment, HousingType.PRIVATE_APT);
        return MemberEligibilityService.receiptRoutes(source, "UNKNOWN", "UNKNOWN", decision);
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
        var regulated = service.evaluate(collected(RegulationStatus.REGULATED), input, ApplicantRole.SELF, NOTICE, true);
        var exempt = service.evaluate(collected(RegulationStatus.NOT_REGULATED), input, ApplicantRole.SELF, NOTICE, true);

        assertThat(regulated.rankGroup()).isEqualTo("SECOND");
        assertThat(check(regulated, "HOUSEHOLDER").status()).isEqualTo("NOT_MET");
        assertThat(exempt.rankGroup()).isEqualTo("FIRST");
        assertThat(exempt.checks()).extracting(ConditionCheck::conditionCode)
                .doesNotContain("HOUSEHOLDER", "NO_RECENT_WIN");
        assertThat(check(exempt, "HOUSEHOLD_UNDER_TWO_HOMES").status()).isEqualTo("MET");
        assertThat(check(exempt, "DISQUALIFIED_WIN").status()).isEqualTo("MET");
    }

    @Test
    void unregulatedExemptionDoesNotRemoveDisqualifiedWinRestriction() {
        var input = profile(NOTICE.minusDays(1), null, true, NOTICE);
        var source = collected(RegulationStatus.NOT_REGULATED);
        var cancellations = new DisqualifiedWinPolicy.Answers(
                new DisqualifiedWinPolicy.History(true, NOTICE.minusMonths(6)), null);
        var result = service.evaluate(source, input, ApplicantRole.SELF, NOTICE, cancellations, true);

        assertThat(check(result, "REWINNING_RESTRICTION").status()).isEqualTo("MET");
        assertThat(check(result, "DISQUALIFIED_WIN").status()).isEqualTo("NOT_MET");
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(service.evaluate(source, input, ApplicantRole.SELF, NOTICE, true).rankGroup()).isEqualTo("UNKNOWN");
        var unconfirmed = service.evaluate(source, profile(NOTICE.minusDays(1)), ApplicantRole.SELF, NOTICE, cancellations, true);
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

    @ParameterizedTest
    @CsvSource({
            "41110, 2026-11-14, UNKNOWN, CHANGED_AFTER_REFERENCE_DATE",
            "41110, , NOT_ANSWERED, ",
            ", 2026-11-13, NOT_ANSWERED, ",
            "41130, 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "41110, 2026-11-13, NOT_MET, "
    })
    void selectsOtherAreaReceiptOnlyForConfirmedCityAtNotice(String city, LocalDate since,
                                                            String expectedStatus, String expectedCause) {
        var base = collected(RegulationStatus.REGULATED);
        var other = new Schedule(4104, "PRIORITY_1_RECEIPT", RECEIPT, RECEIPT, "OTHER_AREA");
        var seongnam = new EligibilitySource(1, 1, "seongnam", NOTICE, base.officialUrl(), "GYEONGGI", "ACTIVE",
                "PRIVATE", List.of("41130"), 2, "GENERAL", base.model(), List.of(FIRST_LOCAL, other),
                base.recruitment(), base.housingType(), base.regulatedArea());
        var input = profile(NOTICE.minusDays(1), false, true, NOTICE);
        // 경기도에는 계속 거주했지만 현재 주소는 수원시 장안구다.
        var residence = new ProfileAnswersSnapshot.Residence("41", "41111", ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, "41", NOTICE.minusYears(3), city, since);
        var member = new ProfileAnswersSnapshot(input.applyingWith(), input.maritalStatus(), input.applicant(),
                input.confirmationDates(), residence, input.subscription(), null, List.of(), List.of(), List.of());

        var result = service.evaluate(seongnam, member, ApplicantRole.SELF, NOTICE, true);

        assertThat(check(result, "APPLICATION_RESIDENCE").status()).isEqualTo("MET");
        assertThat(result.rankGroup()).isEqualTo("FIRST");
        var priority = check(result, "REGIONAL_RESIDENCE_PRIORITY");
        assertThat(priority.status()).isEqualTo(expectedStatus);
        assertThat(priority.unknownCause()).isEqualTo(expectedCause);
        if ("NOT_MET".equals(expectedStatus)) {
            assertThat(result.priorityGroup()).isEqualTo("METROPOLITAN_OTHER");
            assertThat(result.receiptRouteScheduleIds()).containsExactly("4104");
        } else {
            assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
            assertThat(result.receiptRouteScheduleIds()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"SEOUL", "GYEONGGI"})
    void assumesIncheonResidenceOnlyForMembersUnderCommonRules(String region) {
        var base = collected(RegulationStatus.REGULATED);
        var source = new EligibilitySource(1, 1, "collected", NOTICE, base.officialUrl(), region, "ACTIVE",
                "PRIVATE", null, 2, "GENERAL", base.model(), List.of(), base.recruitment(), base.housingType(),
                base.regulatedArea());
        var input = profile(NOTICE.minusDays(1), false, true, NOTICE);
        var residence = new ProfileAnswersSnapshot.Residence("28", null, ProfileAnswersSnapshot.OverseasStay.NO,
                null, true, null, null, null, null);
        var profile = new ProfileAnswersSnapshot(input.applyingWith(), input.maritalStatus(), input.applicant(),
                input.confirmationDates(), residence, input.subscription(), null, List.of(), List.of(), List.of());

        var member = service.evaluate(source, profile, ApplicantRole.SELF, NOTICE, true);
        var guest = service.evaluate(source, profile, ApplicantRole.SELF, NOTICE, false);

        assertThat(member.noticeRuleSetKey()).isNull();
        assertThat(check(member, "APPLICATION_RESIDENCE").status()).isEqualTo("MET");
        assertThat(check(member, "APPLICATION_RESIDENCE").assumedCurrentState()).isTrue();
        assertThat(check(member, "REGIONAL_RESIDENCE_PRIORITY").status()).isEqualTo("NOT_MET");
        assertThat(check(member, "REGIONAL_RESIDENCE_PRIORITY").assumedCurrentState()).isTrue();
        assertThat(member.priorityGroup()).isEqualTo("METROPOLITAN_OTHER");
        assertThat(member.assumedCurrentStateGroups()).contains(EligibilityResult.AssumedGroup.SUBSCRIPTION);
        assertThat(check(guest, "APPLICATION_RESIDENCE").status()).isEqualTo("NOT_ANSWERED");
        assertThat(guest.priorityGroup()).isEqualTo("UNKNOWN");
    }

    @ParameterizedTest
    @CsvSource({
            "FIRST_TIME_BUYER, NOT_REGULATED, false",
            "NEWBORN, NOT_REGULATED, false",
            "ELDERLY_PARENT_SUPPORT, NOT_REGULATED, true",
            "FIRST_TIME_BUYER, REGULATED, true",
            "NEWBORN, REGULATED, true"
    })
    void checksNonHeadByFamilyAndRegulation(FamilySupply family, RegulationStatus status, boolean headRequired) {
        var base = collected(status);
        var source = new EligibilitySource(1, 1, "collected", NOTICE, base.officialUrl(), base.region(), "ACTIVE",
                "PRIVATE", base.housingAreaCodes(), 2, family.name(), base.model(), List.of(), base.recruitment(),
                base.housingType(), base.regulatedArea());
        var input = profile(NOTICE.minusDays(1), false, false, NOTICE);

        var result = service.evaluate(source, input, ApplicantRole.SELF, NOTICE, true);
        var guest = service.evaluate(source, input, ApplicantRole.SELF, NOTICE, false);
        assertThat(guest).isEqualTo(result);

        var codes = result.checks().stream().map(ConditionCheck::conditionCode).toList();
        assertThat(codes).contains("SPECIAL_SUPPLY_ONCE", "DISQUALIFIED_WIN");
        assertThat(codes.contains("NO_RECENT_WIN")).isEqualTo(status == RegulationStatus.REGULATED);
        if (headRequired) {
            assertThat(check(result, "HOUSEHOLDER").status()).isEqualTo("NOT_MET");
        } else {
            assertThat(codes).doesNotContain("HOUSEHOLDER");
        }
    }

    @Test
    void skipsConfirmedZeroFamilyForBothApplicantsAndSingleAnalysis() {
        var base = collected(RegulationStatus.REGULATED);
        for (var family : FamilySupply.values()) {
            var zero = new EligibilitySource(1, 1, "collected", NOTICE, base.officialUrl(), "SEOUL", "ACTIVE",
                    "PRIVATE", null, 2, family.name(), new Model(3, null, 0, "CONFIRMED"), List.of(),
                    base.recruitment(), base.housingType(), base.regulatedArea());
            when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(zero);
            var single = service.analyzeSupply(MEMBER, 1, 2, 3L);
            var both = service.analyzeByApplicant(MEMBER, 1, 2, 3L);
            for (var result : List.of(single, both.get(ApplicantRole.SELF), both.get(ApplicantRole.SPOUSE))) {
                assertThat(result.reason()).isEqualTo("UNSUPPORTED_SUPPLY");
                assertThat(result.checks()).isEmpty();
                assertThat(result.lawRuleSetKey()).isNull();
            }
        }
    }

    private static EligibilitySource collectedFamily(FamilySupply family, Model model, SupplyQuantity quantity) {
        var base = collected(RegulationStatus.REGULATED);
        return new EligibilitySource(1, 1, "collected", NOTICE, base.officialUrl(), "SEOUL", "ACTIVE",
                "PRIVATE", null, 2, family.name(), model, List.of(), base.recruitment(), base.housingType(),
                base.regulatedArea(), quantity);
    }

    @Test
    void emptyFamilyQuantityDefersSingleBothApplicantsAndList() {
        var model = new Model(3, BigDecimal.valueOf(84), null, "SOURCE_EMPTY");
        var source = collectedFamily(FamilySupply.MULTI_CHILD, model, SupplyQuantity.UNKNOWN);
        var candidate = mock(AnnouncementQueryService.CandidateNotice.class);
        when(candidate.announcementId()).thenReturn(1L);
        when(candidate.eligibilitySources()).thenReturn(List.of(source));
        when(announcements.requireEligibilitySource(1, 2, 3L)).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        var single = service.analyzeSupply(MEMBER, 1, 2, 3L);
        var both = service.analyzeByApplicant(MEMBER, 1, 2, 3L);
        var listed = service.analyzeNotices(MEMBER, List.of(candidate)).get(1L).getFirst();

        assertThat(listed.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(listed.reason()).isEqualTo("SUPPLY_QUANTITY_UNCONFIRMED");
        for (var result : List.of(single, both.get(ApplicantRole.SELF), both.get(ApplicantRole.SPOUSE))) {
            assertThat(result.status()).isEqualTo(listed.status());
            assertThat(result.reason()).isEqualTo("MISSING_NOTICE_EVIDENCE");
            assertThat(result.deferralCauses()).containsExactly(EligibilityResult.DeferralCause.NOTICE_DATA_MISSING);
            assertThat(result.checks()).isEmpty();
        }
    }

    @Test
    void omittedModelStillEvaluatesFamilyWhenNotAllQuantitiesAreZero() {
        var source = collectedFamily(FamilySupply.MULTI_CHILD, null, SupplyQuantity.POSITIVE);
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        var result = service.analyzeSupply(MEMBER, 1, 2, null);

        assertThat(result.lawRuleSetKey()).endsWith(":MULTI_CHILD");
        assertThat(check(result, "SP-MULTI").status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(result, "SUBSCRIPTION_ACCOUNT_PERIOD").status()).isEqualTo("NOT_ANSWERED");
    }

    @ParameterizedTest
    @CsvSource({"ZERO, UNSUPPORTED_SUPPLY", "UNKNOWN, MISSING_NOTICE_EVIDENCE"})
    void omittedModelWithoutPositiveQuantitySkipsFamilyChecks(SupplyQuantity quantity, String reason) {
        var source = collectedFamily(FamilySupply.MULTI_CHILD, null, quantity);
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(source);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));
        var both = service.analyzeByApplicant(MEMBER, 1, 2, null);
        for (var result : both.values()) {
            assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
            assertThat(result.reason()).isEqualTo(reason);
            assertThat(result.checks()).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"MULTI_CHILD, NOT_APPLICABLE", "NEWLYWED, NOT_APPLICABLE", "FIRST_TIME_BUYER, NOT_APPLICABLE",
            "NEWBORN, NOT_APPLICABLE", "ELDERLY_PARENT_SUPPORT, NEEDS_REVIEW"})
    void zeroFamilyQuantityPreservesScoreApplicability(FamilySupply family,
                                                       EligibilityMvpContract.ScoreResultStatus expected) {
        when(announcements.requireEligibilitySource(1, 2, null)).thenReturn(collectedFamily(family, null, SupplyQuantity.ZERO));
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile(NOTICE.minusDays(1))));

        var score = service.score(MEMBER, 1, 2);

        assertThat(score.status()).isEqualTo(expected);
        assertThat(score.totalPoints()).isNull();
        if (expected == EligibilityMvpContract.ScoreResultStatus.NOT_APPLICABLE) {
            assertThat(score.notApplicableReason()).isNotBlank();
        } else {
            assertThat(score.notApplicableReason()).isNull();
        }
        verify(announcements).requireEligibilitySource(1, 2, null);
        verifyNoMoreInteractions(announcements);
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
