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
        return new Spouse(new SpouseFacts(married, false, true, false, null, null, null, null, null, null,
                null, null), null, null);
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
