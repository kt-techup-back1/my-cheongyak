package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HouseholdHomePolicyTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private final Applicant applicant = mock(Applicant.class);
    private final ProfileAnswersSnapshot.ConfirmationDates dates =
            new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, DATE, null, null, null, null);
    private final HouseholdHomePolicy policy = new HouseholdHomePolicy(new ReferenceDatePolicy(DATE, dates),
            new Article53(DATE, Article53.Purpose.GENERAL, 2026));

    HouseholdHomePolicyTest() {
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.ownedHomesComplete()).thenReturn(true);
        when(applicant.ownsHome()).thenReturn(false);
        when(applicant.ownedHomePreviously()).thenReturn(false);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);
    }

    @Test
    void separatedSpouseIsIncludedEvenWhenApplyingAlone() {
        var home = home("a", HomeOwner.SPOUSE, 90, DATE);
        assertThat(check(spouse(DATE), home).status()).isEqualTo("NOT_MET");
        assertThat(check(spouse(DATE.plusDays(1)), home).status()).isEqualTo("MET");
        assertThat(check(spouse(null), home).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void separatedChildDoesNotMaskConfirmedApplicantHome() {
        assertCoupleHomeFailure(HomeOwner.APPLICANT);
    }

    @Test
    void separatedChildDoesNotMaskConfirmedSpouseHome() {
        assertCoupleHomeFailure(HomeOwner.SPOUSE);
    }

    @Test
    void separatedChildDoesNotMaskTwoSmallHomesOwnedByCouple() {
        var input = separatedFamily(home("a", HomeOwner.APPLICANT, 59, DATE),
                home("b", HomeOwner.SPOUSE, 59, DATE));
        assertThat(policy.evaluate(input, ApplicantRole.SELF).status()).isEqualTo("NOT_MET");
        assertThat(policy.evaluate(input, ApplicantRole.SPOUSE).status()).isEqualTo("NOT_MET");
    }

    @Test
    void separatedChildDoesNotMaskTwoConfirmedHomesForSpouseRank() {
        var input = separatedFamily(home("a", HomeOwner.APPLICANT, 90, DATE),
                home("b", HomeOwner.SPOUSE, 90, DATE));
        var result = policy.fewerThanTwo(input, ApplicantRole.SPOUSE);
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.unknownCause()).isNull();
        assertThat(result.assumedCurrentState()).isFalse();
    }

    @Test
    void missingSmallHomePriceDoesNotHideTwoHomesOwnedBySeparatedCouple() {
        var small = home("small", HomeOwner.SPOUSE, 59, DATE);
        when(small.facts().officialPriceWon()).thenReturn(null);
        var article = new Article53(DATE, Article53.Purpose.GENERAL, 2026);
        assertThat(article.smallAndCheap(small.facts())).isEqualTo(ReferenceDatePolicy.Exemption.UNKNOWN);

        // 소형·저가 1호 예외는 부부 소유만으로 2채가 확인되면 적용되지 않는다.
        var input = separatedFamily(small, home("other", HomeOwner.APPLICANT, 90, DATE));
        var result = policy.fewerThanTwo(input, ApplicantRole.SPOUSE);
        assertThat(result.status()).isEqualTo("NOT_MET");
        assertThat(result.unknownCause()).isNull();
        assertThat(result.assumedCurrentState()).isFalse();
    }

    @Test
    void missingOwnershipAnswerPrecedesSeparatedChildReview() {
        var input = separatedFamily(home("partner", HomeOwner.SPOUSE, 90, DATE));
        when(applicant.ownsHome()).thenReturn(null);
        var result = policy.fewerThanTwo(input, ApplicantRole.SPOUSE);
        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("NOT_ANSWERED");
        assertThat(result.assumedCurrentState()).isFalse();
    }

    @Test
    void laterDisposalPrecedesSeparatedChildReview() {
        var input = separatedFamily(home("partner", HomeOwner.SPOUSE, 90, DATE));
        when(applicant.ownedHomePreviously()).thenReturn(true);
        when(applicant.disposedHomeOn()).thenReturn(DATE.plusDays(1));
        var result = policy.fewerThanTwo(input, ApplicantRole.SPOUSE);
        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        assertThat(result.assumedCurrentState()).isFalse();
    }

    @Test
    void separatedChildHomeCannotBeCountedAsSecondSpouseHouseholdHome() {
        var facts = home("held", HomeOwner.HOUSEHOLD_MEMBER, 90, DATE).facts();
        var input = separatedFamily(home("a", HomeOwner.APPLICANT, 90, DATE),
                new Home("held", HomeOwner.HOUSEHOLD_MEMBER, "child", facts, false));
        var result = policy.fewerThanTwo(input, ApplicantRole.SPOUSE);
        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    private void assertCoupleHomeFailure(HomeOwner owner) {
        var input = separatedFamily(home("held", owner, 90, DATE));
        for (var role : ApplicantRole.values()) {
            var result = policy.evaluate(input, role);
            assertThat(result.status()).as(role.name()).isEqualTo("NOT_MET");
            assertThat(result.unknownCause()).isNull();
            assertThat(result.assumedCurrentState()).isFalse();
        }
        assertThat(policy.fewerThanTwo(input, ApplicantRole.SPOUSE).unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void separatedChildStillRequiresReviewWithoutConfirmedCoupleHome() {
        var input = separatedFamily();
        assertThat(policy.evaluate(input, ApplicantRole.SELF).status()).isEqualTo("MET");
        assertSpouseReview(input);
        assertSpouseReview(separatedFamily(home("future", HomeOwner.SPOUSE, 90, DATE.plusDays(1))));
        assertSpouseReview(separatedFamily(home("exempt", HomeOwner.APPLICANT, 20, DATE)));
    }

    @Test
    void separatedChildOwnershipAloneCannotProveSpouseHouseholdOwnership() {
        var facts = home("held", HomeOwner.HOUSEHOLD_MEMBER, 90, DATE).facts();
        var input = separatedFamily(new Home("held", HomeOwner.HOUSEHOLD_MEMBER, "child", facts, false));
        assertThat(policy.evaluate(input, ApplicantRole.SELF).status()).isEqualTo("NOT_MET");
        assertSpouseReview(input);
    }

    private void assertSpouseReview(ProfileAnswersSnapshot input) {
        var result = policy.evaluate(input, ApplicantRole.SPOUSE);
        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    private ProfileAnswersSnapshot separatedFamily(Home... homes) {
        var inventory = List.of(homes);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) inventory.size());
        when(applicant.ownsHome()).thenReturn(inventory.stream().anyMatch(ApplicantRole.SELF::owns));
        var partner = new Spouse(new SpouseFacts(DATE.minusYears(3), false,
                inventory.stream().anyMatch(ApplicantRole.SPOUSE::owns), false, null, null, null, null, null, null, null, null),
                null, null);
        var child = relative("child", false, null);
        when(child.facts().registeredWith()).thenReturn(ProfileAnswersSnapshot.RegisteredWith.APPLICANT);
        when(child.facts().ownsHome()).thenReturn(inventory.stream().anyMatch(h -> "child".equals(h.memberKey())));
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.MARRIED,
                applicant, dates, null, null, partner, List.of(child), inventory, List.of());
    }

    @Test
    void jointHomeCountsOnceAndReconfirmationBlocksAutomaticDecision() {
        when(applicant.ownsHome()).thenReturn(true);
        var joint = home("joint", HomeOwner.JOINT_APPLICANT_SPOUSE, 20, DATE);
        assertThat(check(spouse(DATE), joint).status()).isEqualTo("MET");
        var pending = new Home("joint", joint.role(), null, joint.facts(), true);
        assertThat(check(spouse(DATE), pending).status()).isEqualTo("UNKNOWN");
        when(joint.facts().hasDifferingCoOwnerTerms()).thenReturn(true);
        assertThat(check(spouse(DATE), joint).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void missingOrInconsistentInventoryDoesNotProveHomelessness() {
        when(applicant.ownsHome()).thenReturn(true);
        assertThat(check(null).status()).isEqualTo("UNKNOWN");
        var large = home("a", HomeOwner.APPLICANT, 90, DATE);
        when(applicant.ownedHomesComplete()).thenReturn(false);
        assertThat(check(null, large).status()).isEqualTo("UNKNOWN");
        when(applicant.ownedHomesComplete()).thenReturn(true);
        when(applicant.householdMembersComplete()).thenReturn(false);
        assertThat(check(null, large).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void saleWithUnknownAcquisitionCannotOverrideConfirmedOwnership() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.ownedHomePreviously()).thenReturn(true);
        when(applicant.disposedHomeOn()).thenReturn(DATE.plusDays(7));
        assertThat(check(null, home("a", HomeOwner.APPLICANT, 90, DATE)).status()).isEqualTo("NOT_MET");
        assertThat(check(null, home("a", HomeOwner.APPLICANT, 90, DATE.plusDays(1))).unknownCause())
                .isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
    }

    @Test
    void singleHomeExceptionRequiresKnownCountAtNotice() {
        when(applicant.ownsHome()).thenReturn(true);
        var tiny = home("tiny", HomeOwner.APPLICANT, 20, null);
        assertThat(check(null, tiny).status()).isEqualTo("UNKNOWN");
        when(tiny.facts().acquiredOn()).thenReturn(DATE);
        assertThat(check(null, tiny).status()).isEqualTo("MET");
        when(applicant.ownedHomePreviously()).thenReturn(true);
        when(applicant.disposedHomeOn()).thenReturn(DATE);
        assertThat(check(null, tiny).unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
    }

    @Test
    void mixedTinyAndLowPriceHomesAreDeferred() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 2);
        var tiny = home("tiny", HomeOwner.APPLICANT, 20, DATE);
        var cheap = home("cheap", HomeOwner.APPLICANT, 60, DATE);
        assertThat(check(null, tiny, cheap).unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        when(cheap.facts().officialPriceWon()).thenReturn(160_000_001L);
        assertThat(check(null, tiny, cheap).status()).isEqualTo("NOT_MET");
    }

    @Test
    void onlyRegisteredFamilyAtNoticeAffectsTheResult() {
        var facts = mock(ProfileAnswersSnapshot.HouseholdFacts.class);
        when(facts.relationship()).thenReturn(ProfileAnswersSnapshot.Relationship.LINEAL_DESCENDANT);
        when(facts.sameResidentRegister()).thenReturn(true);
        when(facts.ownsHome()).thenReturn(true);
        when(facts.joinedHouseholdOn()).thenReturn(DATE.plusDays(1));
        var member = new ProfileAnswersSnapshot.HouseholdMember("child", facts);
        var home = new Home("a", HomeOwner.HOUSEHOLD_MEMBER, "child",
                home("a", HomeOwner.APPLICANT, 90, DATE).facts(), false);
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.SINGLE,
                applicant, dates, null, null, null, List.of(member), List.of(home), List.of());
        assertThat(policy.evaluate(input).status()).isEqualTo("MET");
        when(facts.joinedHouseholdOn()).thenReturn(DATE);
        assertThat(policy.evaluate(input).status()).isEqualTo("NOT_MET");
        when(facts.relationship()).thenReturn(ProfileAnswersSnapshot.Relationship.OTHER);
        assertThat(policy.evaluate(input).status()).isEqualTo("MET");
    }

    @Test
    void twoConfirmedHomesOverrideUncertainThirdHomeInEitherOrder() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 3);
        var first = home("first", HomeOwner.APPLICANT, 90, DATE);
        var second = home("second", HomeOwner.APPLICANT, 84, DATE);
        var small = home("small", HomeOwner.APPLICANT, 59, DATE);
        when(small.facts().officialPriceWon()).thenReturn(null);
        assertThat(rankCount(first, second, small).status()).isEqualTo("NOT_MET");

        // 여러 주택이면 소형·저가 1호 예외가 배제되므로 취득 사유도 미확인으로 둔다.
        when(small.facts().acquisitionReason()).thenReturn(null);
        assertThat(rankCount(small, first, second).status()).isEqualTo("NOT_MET");
        assertThat(rankCount(first, second, small).status()).isEqualTo("NOT_MET");
    }

    @Test
    void uncertainSecondHomeStillRequiresExemptionReview() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 2);
        var first = home("first", HomeOwner.APPLICANT, 90, DATE);
        var second = home("second", HomeOwner.APPLICANT, 59, DATE);
        when(second.facts().acquisitionReason()).thenReturn(null);
        var count = rankCount(first, second);
        assertThat(count.status()).isEqualTo("UNKNOWN");
        assertThat(count.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void confirmedApplicantHomeDoesNotMaskMissingSpouseConfirmation() {
        when(applicant.ownsHome()).thenReturn(true);
        var partial = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, null, null, null, null, null);
        var incomplete = new HouseholdHomePolicy(new ReferenceDatePolicy(DATE, partial),
                new Article53(DATE, Article53.Purpose.GENERAL, 2026));
        var partner = new Spouse(new SpouseFacts(DATE, false, false, null, null, null, null, null, null, null, null, null),
                null, null);
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.MARRIED,
                applicant, partial, null, null, partner, List.of(),
                List.of(home("self", HomeOwner.APPLICANT, 90, DATE)), List.of());
        var household = incomplete.evaluate(input);
        assertThat(household.status()).isEqualTo("NOT_MET");
        var count = incomplete.fewerThanTwo(input, ApplicantRole.SELF);
        assertThat(count.status()).isEqualTo("UNKNOWN");
        assertThat(count.unknownCause()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void completeSingleHomeInventoryDoesNotRequireAcquisitionDateForRank() {
        when(applicant.ownsHome()).thenReturn(true);
        var only = home("only", HomeOwner.APPLICANT, 90, null);
        var count = rankCount(only);
        assertThat(count.status()).isEqualTo("MET");
        assertThat(count.assumedCurrentState()).isFalse();
        when(applicant.ownedHomesComplete()).thenReturn(false);
        assertThat(rankCount(only).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void uncertainSingleSmallHomeDoesNotBlockRankButDisposalDoes() {
        when(applicant.ownsHome()).thenReturn(true);
        var small = home("small", HomeOwner.APPLICANT, 59, null);
        assertThat(check(null, small).status()).isEqualTo("UNKNOWN");
        assertThat(rankCount(small).status()).isEqualTo("MET");
        when(applicant.ownedHomePreviously()).thenReturn(true);
        when(applicant.disposedHomeOn()).thenReturn(DATE);
        assertThat(rankCount(small).unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
    }

    private ReferenceDatePolicy.Check rankCount(Home... homes) {
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.SINGLE,
                applicant, dates, null, null, null, List.of(), List.of(homes), List.of());
        return policy.fewerThanTwo(input, ApplicantRole.SELF);
    }

    @Test
    void rankCountsOnlyHomesAcquiredByNoticeAcrossSeparatedSpouses() {
        when(applicant.ownsHome()).thenReturn(true);
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 2);
        var first = home("self", HomeOwner.APPLICANT, 90, DATE.minusYears(1));
        var second = home("partner", HomeOwner.SPOUSE, 90, DATE);
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.MARRIED,
                applicant, dates, null, null, spouse(DATE), List.of(), List.of(first, second), List.of());

        assertThat(policy.fewerThanTwo(input, ApplicantRole.SELF).status()).isEqualTo("NOT_MET");
        when(second.facts().acquiredOn()).thenReturn(DATE.plusDays(1));
        assertThat(policy.fewerThanTwo(input, ApplicantRole.SELF).status()).isEqualTo("MET");
        when(second.facts().acquiredOn()).thenReturn(null);
        assertThat(policy.fewerThanTwo(input, ApplicantRole.SELF).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void firstPurchaseIncludesOnlyLegalMembersAtNoticeAndDefersUnreconstructableDisposal() {
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 0);
        var facts = mock(ProfileAnswersSnapshot.HouseholdFacts.class);
        when(facts.relationship()).thenReturn(ProfileAnswersSnapshot.Relationship.LINEAL_DESCENDANT);
        when(facts.ownsHomePreviously()).thenReturn(true);
        when(facts.sameResidentRegister()).thenReturn(true);
        when(facts.isUnmarried()).thenReturn(true);
        when(facts.actuallyResidingTogether()).thenReturn(true);
        when(facts.joinedHouseholdOn()).thenReturn(DATE);
        when(facts.disposedHomeOn()).thenReturn(DATE.minusYears(1));
        var member = new ProfileAnswersSnapshot.HouseholdMember("child", facts);
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.SINGLE,
                applicant, dates, null, null, null, List.of(member), List.of(), List.of());

        assertThat(policy.firstPurchaseHistory(input, ApplicantRole.SELF).status()).isEqualTo("NOT_MET");
        when(facts.disposedHomeOn()).thenReturn(DATE.plusDays(1));
        assertThat(policy.firstPurchaseHistory(input, ApplicantRole.SELF).unknownCause())
                .isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        when(facts.joinedHouseholdOn()).thenReturn(DATE.plusDays(1));
        assertThat(policy.firstPurchaseHistory(input, ApplicantRole.SELF).status()).isEqualTo("MET");
    }

    @Test
    void missingHousingAnswerAndUnverifiedExemptionKeepDifferentCauses() {
        when(applicant.householdOwnedHomeCount()).thenReturn((short) 0);
        when(applicant.ownedHomePreviously()).thenReturn(null);
        var partial = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, null, null, null, null, null);
        var incomplete = new HouseholdHomePolicy(new ReferenceDatePolicy(DATE, partial),
                new Article53(DATE, Article53.Purpose.GENERAL, 2026));
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.SINGLE,
                applicant, partial, null, null, null, List.of(), List.of(), List.of());
        assertThat(incomplete.evaluate(input).unknownCause()).isEqualTo("NOT_ANSWERED");

        when(applicant.householdOwnedHomeCount()).thenReturn((short) 1);
        when(applicant.ownsHome()).thenReturn(true);
        var small = home("small", HomeOwner.APPLICANT, 59, DATE.minusYears(1));
        when(small.facts().officialPriceWon()).thenReturn(null);
        var uncertain = check(null, small);
        assertThat(uncertain.status()).isEqualTo("UNKNOWN");
        assertThat(uncertain.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void firstPurchaseHistoryIsIndependentOfMemberOrder() {
        var changed = relative("changed", true, DATE.plusDays(1));
        var missing = relative("missing", null, null);
        var prior = relative("prior", true, DATE.minusYears(1));
        assertThat(history(List.of(missing)).unknownCause()).isEqualTo("NOT_ANSWERED");
        for (var members : List.of(List.of(changed, missing), List.of(missing, changed))) {
            var result = history(members);
            assertThat(result.status()).isEqualTo("UNKNOWN");
            assertThat(result.unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        }
        for (var members : List.of(List.of(prior, missing, changed), List.of(changed, missing, prior))) {
            var result = history(members);
            assertThat(result.status()).isEqualTo("NOT_MET");
            assertThat(result.unknownCause()).isNull();
        }
    }

    private ReferenceDatePolicy.Check history(List<ProfileAnswersSnapshot.HouseholdMember> members) {
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE, MaritalStatus.SINGLE,
                applicant, dates, null, null, null, members, List.of(), List.of());
        return policy.firstPurchaseHistory(input, ApplicantRole.SELF);
    }

    private static ProfileAnswersSnapshot.HouseholdMember relative(String key, Boolean previous, LocalDate disposed) {
        var facts = mock(ProfileAnswersSnapshot.HouseholdFacts.class);
        when(facts.relationship()).thenReturn(ProfileAnswersSnapshot.Relationship.LINEAL_DESCENDANT);
        when(facts.sameResidentRegister()).thenReturn(true);
        when(facts.isUnmarried()).thenReturn(true);
        when(facts.actuallyResidingTogether()).thenReturn(true);
        when(facts.joinedHouseholdOn()).thenReturn(DATE.minusYears(2));
        when(facts.ownsHomePreviously()).thenReturn(previous);
        when(facts.disposedHomeOn()).thenReturn(disposed);
        return new ProfileAnswersSnapshot.HouseholdMember(key, facts);
    }

    private ReferenceDatePolicy.Check check(Spouse partner, Home... homes) {
        return policy.evaluate(new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                partner == null ? MaritalStatus.SINGLE : MaritalStatus.MARRIED, applicant, dates,
                null, null, partner, List.of(), List.of(homes), List.of()));
    }

    private static Spouse spouse(LocalDate married) {
        return new Spouse(new SpouseFacts(married, false, true, false, null, null, null, null, null, null, null, null), null, null);
    }

    private static Home home(String key, HomeOwner role, int area, LocalDate acquired) {
        var facts = mock(HomeFacts.class);
        when(facts.assetKind()).thenReturn(ProfileAnswersSnapshot.AssetKind.HOUSE);
        when(facts.housingKind()).thenReturn(ProfileAnswersSnapshot.HousingKind.APARTMENT);
        when(facts.acquisitionReason()).thenReturn(ProfileAnswersSnapshot.AcquisitionReason.PURCHASE);
        when(facts.acquiredOn()).thenReturn(acquired);
        when(facts.exclusiveAreaM2()).thenReturn(BigDecimal.valueOf(area));
        when(facts.officialPriceWon()).thenReturn(160_000_000L);
        when(facts.officialPriceBaseYear()).thenReturn((short) 2026);
        when(facts.locatedInMetroArea()).thenReturn(true);
        return new Home(key, role, null, facts, false);
    }
}
