package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static kr.co.mycheongyak.eligibility.domain.FamilySupply.ELDERLY_PARENT_SUPPORT;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.MULTI_CHILD;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.NEWBORN;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.NEWLYWED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 문래 06-3 §7(4-2, 4-3, 4-4, 4-6)의 가족 조건만 비교한다. */
class FamilyEligibilityPolicyTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private final Applicant applicant = mock(Applicant.class);
    private final ConfirmationDates dates = new ConfirmationDates(DATE, DATE, DATE, null, null, null, null);
    private final FamilyEligibilityPolicy policy = new FamilyEligibilityPolicy(new ReferenceDatePolicy(DATE, dates));

    FamilyEligibilityPolicyTest() {
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.unbornChildCount()).thenReturn((short) 0);
        when(applicant.childCount()).thenReturn(null);
    }

    @Test
    void elderIncludesBirthdayAndThirdAnniversary() {
        var parent = parent();
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("MET");
        when(parent.birthDate()).thenReturn(DATE.minusYears(65).plusDays(1));
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("NOT_MET");
        when(parent.birthDate()).thenReturn(DATE.minusYears(65));
        when(parent.joinedHouseholdOn()).thenReturn(DATE.minusYears(3).plusDays(1));
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("NOT_MET");
    }

    @Test
    void registrationAndActualResidenceAreIndependent() {
        var parent = parent();
        when(parent.actuallyResidingTogether()).thenReturn(false);
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("NOT_MET");
        when(parent.actuallyResidingTogether()).thenReturn(true);
        when(parent.sameResidentRegister()).thenReturn(false);
        when(parent.registeredWith()).thenReturn(RegisteredWith.SPOUSE);
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("NOT_MET");
    }

    @Test
    void elderSpouseAndMissingDatesAreNotAssumed() {
        var parent = parent();
        when(parent.spouseOwnsHome()).thenReturn(null);
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("UNKNOWN");
        when(parent.spouseOwnsHome()).thenReturn(true);
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("NOT_MET");
        when(parent.spouseOwnsHome()).thenReturn(false);
        when(parent.joinedHouseholdOn()).thenReturn(null);
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent)).status()).isEqualTo("UNKNOWN");
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input(parent, parent())).status()).isEqualTo("MET");
    }

    @Test
    void inLawMustBeRelatedByMarriageAtNotice() {
        var inLaw = parent();
        when(inLaw.relationship()).thenReturn(Relationship.SPOUSE_LINEAL_ASCENDANT);
        var spouse = mock(ProfileAnswersSnapshot.SpouseFacts.class);
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, dates, null, null,
                new ProfileAnswersSnapshot.Spouse(spouse, null, null), input(inLaw).household(), List.of(), List.of());
        when(spouse.marriedOn()).thenReturn(DATE.minusYears(4));
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, profile).status()).isEqualTo("MET");
        when(spouse.marriedOn()).thenReturn(DATE.plusDays(1));
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, profile).status()).isEqualTo("NOT_MET");
    }

    @Test
    void excludesNineteenthBirthdayAndIncludesDayBefore() {
        var first = child(DATE.minusYears(8));
        var second = child(DATE.minusYears(19));
        assertThat(policy.evaluate(MULTI_CHILD, input(first)).status()).isEqualTo("NOT_MET");
        assertThat(policy.evaluate(MULTI_CHILD, input(first, second)).status()).isEqualTo("NOT_MET");
        when(second.birthDate()).thenReturn(DATE.minusYears(19).plusDays(1));
        assertThat(policy.evaluate(MULTI_CHILD, input(first, second)).status()).isEqualTo("MET");
    }

    @Test
    void secondBirthdayIsIncludedButFollowingDayIsNot() {
        assertThat(policy.evaluate(NEWBORN, input(child(DATE.minusYears(2)))).status()).isEqualTo("MET");
        assertThat(policy.evaluate(NEWBORN, input(child(DATE.minusYears(2).minusDays(1)))).status()).isEqualTo("NOT_MET");
        assertThat(policy.evaluate(NEWBORN, input(child(DATE.plusDays(1)))).status()).isEqualTo("NOT_MET");
    }

    @Test
    void incompleteAgesAndSummaryCountsCannotProveEligibility() {
        when(applicant.childCount()).thenReturn(2);
        assertThat(policy.evaluate(MULTI_CHILD, input()).status()).isEqualTo("UNKNOWN");
        assertThat(policy.evaluate(NEWBORN, input(child(null))).status()).isEqualTo("UNKNOWN");
        when(applicant.householdMembersComplete()).thenReturn(false);
        assertThat(policy.evaluate(ELDERLY_PARENT_SUPPORT, input()).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void defersOnlyWhenUnverifiedPregnancyOrAdoptionMatters() {
        var adopted = child(DATE.minusYears(1));
        when(adopted.isAdopted()).thenReturn(true);
        when(adopted.adoptedOn()).thenReturn(DATE);
        assertThat(policy.evaluate(NEWBORN, input(adopted)).unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        when(adopted.adoptedOn()).thenReturn(DATE.plusDays(1));
        assertThat(policy.evaluate(NEWBORN, input(adopted)).status()).isEqualTo("NOT_MET");
        when(applicant.unbornChildCount()).thenReturn((short) 1);
        assertThat(policy.evaluate(MULTI_CHILD, input(child(DATE))).unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(policy.evaluate(NEWBORN, input(child(DATE))).status()).isEqualTo("MET");
        when(applicant.unbornChildCount()).thenReturn(null);
        assertThat(policy.evaluate(NEWBORN, input()).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void newlywedRequiresRegistrationByNoticeEvenForEngagedApplicants() {
        var reference = new ReferenceDatePolicy(DATE, dates);
        var married = ProfileAnswersSnapshot.MaritalStatus.MARRIED;
        assertThat(reference.newlywed(married, DATE).status()).isEqualTo("MET");
        assertThat(reference.newlywed(married, DATE.plusDays(1)).status()).isEqualTo("NOT_MET");
        assertThat(reference.newlywed(ProfileAnswersSnapshot.MaritalStatus.PRE_MARRIED, null).status())
                .isEqualTo("NOT_MET");
        assertThat(reference.newlywed(ProfileAnswersSnapshot.MaritalStatus.SINGLE, null).status()).isEqualTo("NOT_MET");
        assertThat(reference.newlywed(null, null).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void marriedApplicantWithoutMarriageDateNeedsAnAnswer() {
        var reference = new ReferenceDatePolicy(DATE, dates);
        var result = reference.newlywed(ProfileAnswersSnapshot.MaritalStatus.MARRIED, null);

        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("NOT_ANSWERED");
        assertThat(result.assumedCurrentState()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "2019-11-14, MET",
            "2019-11-13, MET",
            "2019-11-12, NOT_MET"
    })
    void newlywedIncludesTheSeventhAnniversary(LocalDate marriedOn, String expected) {
        var reference = new ReferenceDatePolicy(DATE, dates);
        var result = reference.newlywed(ProfileAnswersSnapshot.MaritalStatus.MARRIED, marriedOn);

        assertThat(result.status()).isEqualTo(expected);
        assertThat(result.unknownCause()).isNull();
        assertThat(result.assumedCurrentState()).isFalse();
    }

    @Test
    void marriageIsSharedAcrossApplicantsAndIndependentOfChildRoster() {
        when(applicant.householdMembersComplete()).thenReturn(null);
        var facts = mock(ProfileAnswersSnapshot.SpouseFacts.class);
        when(facts.marriedOn()).thenReturn(DATE.minusYears(7));
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, dates, null, null,
                new ProfileAnswersSnapshot.Spouse(facts, null, null), List.of(), List.of(), List.of());
        for (var role : ApplicantRole.values()) {
            assertThat(policy.evaluate(NEWLYWED, profile, role).status()).isEqualTo("MET");
        }
    }

    @Test
    void adoptionAfterNoticeCannotQualifyEvenWithMissingBirthOrLaterMove() {
        var adopted = child(null);
        when(adopted.isAdopted()).thenReturn(true);
        when(adopted.adoptedOn()).thenReturn(DATE.plusDays(1));
        assertThat(policy.evaluate(NEWBORN, input(adopted)).status()).isEqualTo("NOT_MET");
        when(adopted.birthDate()).thenReturn(DATE.minusYears(1));
        when(adopted.joinedHouseholdOn()).thenReturn(DATE.plusDays(2));
        assertThat(policy.evaluate(MULTI_CHILD, input(child(DATE), adopted)).status()).isEqualTo("NOT_MET");
    }

    @Test
    void mixedEvidenceDoesNotReplaceMissingFactsOrOverrideConfirmedChildren() {
        var adopted = child(DATE.minusMonths(6));
        when(adopted.isAdopted()).thenReturn(true);
        when(adopted.adoptedOn()).thenReturn(DATE);
        when(applicant.unbornChildCount()).thenReturn((short) 1);
        var both = policy.evaluate(MULTI_CHILD, input(adopted));
        assertThat(both.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(both.guidance()).contains("임신진단서", "입양관계증명서");
        assertThat(policy.evaluate(MULTI_CHILD, input(child(DATE), child(DATE), adopted)).status()).isEqualTo("MET");
        when(adopted.adoptedOn()).thenReturn(null);
        assertThat(policy.evaluate(MULTI_CHILD, input(adopted)).unknownCause()).isEqualTo("NOT_ANSWERED");
    }

    private HouseholdFacts parent() {
        var facts = mock(HouseholdFacts.class);
        when(facts.relationship()).thenReturn(Relationship.LINEAL_ASCENDANT);
        when(facts.birthDate()).thenReturn(DATE.minusYears(65));
        when(facts.joinedHouseholdOn()).thenReturn(DATE.minusYears(3));
        when(facts.sameResidentRegister()).thenReturn(true);
        when(facts.actuallyResidingTogether()).thenReturn(true);
        when(facts.spouseOwnsHome()).thenReturn(false);
        return facts;
    }

    private HouseholdFacts child(LocalDate birth) {
        var facts = mock(HouseholdFacts.class);
        when(facts.relationship()).thenReturn(Relationship.LINEAL_DESCENDANT);
        when(facts.birthDate()).thenReturn(birth);
        when(facts.isAdopted()).thenReturn(false);
        return facts;
    }

    private ProfileAnswersSnapshot input(HouseholdFacts... facts) {
        var members = new java.util.ArrayList<HouseholdMember>();
        for (var person : facts) {
            members.add(new HouseholdMember("member-" + members.size(), person));
        }
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.SINGLE, applicant, dates, null, null, null, members,
                List.of(), List.of());
    }
}
