package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 07 §4 #192 및 주택공급규칙 제2조. 명의를 바꿔도 저장된 가족 정보는 그대로 유지한다. */
class ApplicantRoleTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private static final ConfirmationDates DATES = new ConfirmationDates(DATE, DATE, DATE, null, DATE, null, null);
    private final ReferenceDatePolicy dates = new ReferenceDatePolicy(DATE, DATES);
    private final FamilyEligibilityPolicy families = new FamilyEligibilityPolicy(dates);
    private final ApplicantRole spouse = ApplicantRole.SPOUSE;

    @Test
    void swapsBothAscendantRelationshipsWithoutMutatingOriginal() {
        for (var relation : List.of(Relationship.LINEAL_ASCENDANT, Relationship.SPOUSE_LINEAL_ASCENDANT)) {
            var original = person(relation, RegisteredWith.BOTH, DATE.minusYears(70));
            var input = profile(original, true, DATE.minusYears(10));
            var viewed = spouse.relative(input, original);
            assertThat(viewed.relationship()).isEqualTo(relation == Relationship.LINEAL_ASCENDANT
                    ? Relationship.SPOUSE_LINEAL_ASCENDANT : Relationship.LINEAL_ASCENDANT);
            assertThat(ApplicantRole.SELF.relative(input, original)).isSameAs(original);
            assertThat(original.relationship()).isEqualTo(relation);
            assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse).status()).isEqualTo("MET");
        }
    }

    @Test
    void sharedRegisterMissingParentBirthRequiresAnswer() {
        var parent = person(Relationship.LINEAL_ASCENDANT, RegisteredWith.BOTH, null);
        var input = profile(parent, true, DATE.minusYears(10));
        for (var role : ApplicantRole.values()) {
            var result = families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, role);
            assertThat(result.status()).isEqualTo("UNKNOWN");
            assertThat(result.unknownCause()).isEqualTo("NOT_ANSWERED");
        }
    }

    @Test
    void separatedRegisterMissingParentBirthStillRequiresAnswer() {
        var parent = person(Relationship.LINEAL_ASCENDANT, RegisteredWith.SPOUSE, null);
        var input = profile(parent, false, DATE.minusYears(10));
        var result = families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse);
        assertThat(result.unknownCause()).isEqualTo("NOT_ANSWERED");
    }

    @Test
    void separatedRegistersDoNotTransferResidenceOrDuration() {
        var parent = person(Relationship.LINEAL_ASCENDANT, RegisteredWith.SPOUSE, DATE.minusYears(70));
        var input = profile(parent, false, DATE.minusYears(10));
        var viewed = spouse.relative(input, parent);
        assertThat(viewed.registeredWith()).isEqualTo(RegisteredWith.APPLICANT);
        assertThat(viewed.sameResidentRegister()).isTrue();
        assertThat(viewed.actuallyResidingTogether()).isNull();
        assertThat(viewed.joinedHouseholdOn()).isNull();
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse).unknownCause())
                .isEqualTo("RULE_NOT_VERIFIED");
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse).status()).isEqualTo("UNKNOWN");
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input).status()).isEqualTo("NOT_MET");
    }

    @Test
    void registrationWithSelfIsNotRegistrationWithSeparatedSpouse() {
        var parent = person(Relationship.LINEAL_ASCENDANT, RegisteredWith.APPLICANT, DATE.minusYears(70));
        var input = profile(parent, false, DATE.minusYears(10));
        assertThat(spouse.relative(input, parent).registeredWith()).isEqualTo(RegisteredWith.SPOUSE);
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse).status()).isEqualTo("NOT_MET");
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input).status()).isEqualTo("MET");
    }

    @Test
    void unknownRegisterCannotConfirmSupport() {
        var parent = person(Relationship.SPOUSE_LINEAL_ASCENDANT, null, DATE.minusYears(70));
        var input = profile(parent, null, DATE.minusYears(10));
        assertThat(spouse.relative(input, parent).sameResidentRegister()).isNull();
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void childOfPreviousMarriageIsNotAutomaticallySpousesChild() {
        var child = person(Relationship.LINEAL_DESCENDANT, RegisteredWith.BOTH, DATE.minusYears(1));
        var input = profile(child, true, DATE.minusMonths(6));
        assertThat(families.evaluate(FamilySupply.NEWBORN, input).status()).isEqualTo("MET");
        var result = families.evaluate(FamilySupply.NEWBORN, input, spouse);
        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    @Test
    void jointOwnershipKeepsTheOriginalOwnerKeys() {
        var joint = new ProfileAnswersSnapshot.Home("couple", ProfileAnswersSnapshot.HomeOwner.JOINT_APPLICANT_SPOUSE,
                null, null, false);
        var withRelative = new ProfileAnswersSnapshot.Home("family", ProfileAnswersSnapshot.HomeOwner.JOINT_WITH_HOUSEHOLD,
                "relative", null, false);
        assertThat(ApplicantRole.SELF.owns(joint)).isTrue();
        assertThat(spouse.owns(joint)).isTrue();
        assertThat(ApplicantRole.SELF.owns(withRelative)).isTrue();
        assertThat(spouse.owns(withRelative)).isFalse();
    }

    @Test
    void marriageAfterNoticeCannotMakeCurrentHouseholdSharedRetroactively() {
        var input = profile(person(Relationship.LINEAL_ASCENDANT, RegisteredWith.BOTH, DATE.minusYears(70)),
                true, DATE.plusDays(1));
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input, spouse).status()).isEqualTo("UNKNOWN");
        var home = new HouseholdHomePolicy(dates, new Article53(DATE, Article53.Purpose.GENERAL, 2026));
        assertThat(home.evaluate(input, spouse).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void plannedMarriageDoesNotEstablishSpousalHouseholdOrTransferWins() {
        var parent = person(Relationship.SPOUSE_LINEAL_ASCENDANT, RegisteredWith.BOTH, DATE.minusYears(70));
        var base = profile(parent, true, DATE.minusDays(1));
        when(base.applicant().hasWinningHistory()).thenReturn(false);
        var win = new ProfileAnswersSnapshot.Winning(ProfileAnswersSnapshot.WinningOwner.SPOUSE, null,
                new ProfileAnswersSnapshot.WinningFacts(DATE.minusYears(1), null, null, null, DATE.plusYears(1)));
        var input = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.FIANCE,
                ProfileAnswersSnapshot.MaritalStatus.PRE_MARRIED, base.applicant(), DATES, null, null,
                base.spouse(), base.household(), List.of(), List.of(win));
        assertThat(spouse.sharesHousehold(input, DATE)).isFalse();
        assertThat(families.evaluate(FamilySupply.ELDERLY_PARENT_SUPPORT, input).status()).isEqualTo("NOT_MET");
        var homes = new HouseholdHomePolicy(dates, new Article53(DATE, Article53.Purpose.GENERAL, 2026));
        var keys = homes.winningMemberKeys(input);
        assertThat(keys.orElseThrow()).isEmpty();
        assertThat(new GeneralRankPolicy(DATE).recentWins(input, dates, keys.orElseThrow()).status()).isEqualTo("MET");
        var checks = new SpecialWinningPolicy(dates, null, ApplicantRole.SELF, "notice").evaluate(input, keys);
        assertThat(checks).filteredOn(c -> "REWINNING_RESTRICTION".equals(c.conditionCode()))
                .singleElement().satisfies(c -> assertThat(c.status()).isEqualTo("MET"));
    }

    @Test
    void confirmedRecentWinTakesPrecedenceRegardlessOfRecordOrder() {
        var parent = person(Relationship.LINEAL_ASCENDANT, RegisteredWith.BOTH, DATE.minusYears(70));
        var base = profile(parent, true, DATE.minusYears(8));
        when(base.applicant().hasWinningHistory()).thenReturn(true);
        var owner = ProfileAnswersSnapshot.WinningOwner.APPLICANT;
        var unknown = new ProfileAnswersSnapshot.Winning(owner, null,
                new ProfileAnswersSnapshot.WinningFacts(null, null, null, null, null));
        var recent = new ProfileAnswersSnapshot.Winning(owner, null,
                new ProfileAnswersSnapshot.WinningFacts(DATE.minusYears(1), null, null, null, null));
        for (var wins : List.of(List.of(unknown), List.of(unknown, recent), List.of(recent, unknown))) {
            var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), base.applicant(),
                    DATES, null, null, base.spouse(), base.household(), List.of(), wins);
            var result = new GeneralRankPolicy(DATE).recentWins(input, dates, java.util.Set.of());
            assertThat(result.status()).isEqualTo(wins.contains(recent) ? "NOT_MET" : "UNKNOWN");
        }
    }

    @Test
    void memberWhoJoinedAfterNoticeCannotBlockFirstRankWithAnEarlierWin() {
        var parent = person(Relationship.LINEAL_ASCENDANT, RegisteredWith.BOTH, DATE.minusYears(70));
        var base = profile(parent, true, DATE.minusYears(8));
        when(base.applicant().hasWinningHistory()).thenReturn(false);
        var win = new ProfileAnswersSnapshot.Winning(ProfileAnswersSnapshot.WinningOwner.HOUSEHOLD_MEMBER, "relative",
                new ProfileAnswersSnapshot.WinningFacts(DATE.minusYears(1), null, null, null, DATE.plusYears(1)));
        var homes = new HouseholdHomePolicy(dates, new Article53(DATE, Article53.Purpose.GENERAL, 2026));
        for (int offset : List.of(0, 1)) {
            var facts = new HouseholdFacts(Relationship.LINEAL_ASCENDANT, DATE.minusYears(70), false,
                    DATE.plusDays(offset), false, null, true, RegisteredWith.BOTH, true, true, null, false, false, null);
            var input = new ProfileAnswersSnapshot(base.applyingWith(), base.maritalStatus(), base.applicant(),
                    DATES, null, null, base.spouse(), List.of(new HouseholdMember("relative", facts)), List.of(), List.of(win));
            var keys = homes.winningMemberKeys(input);
            String expected = offset == 0 ? "NOT_MET" : "MET";
            assertThat(new GeneralRankPolicy(DATE).recentWins(input, dates, keys.orElseThrow()).status()).isEqualTo(expected);
            var checks = new SpecialWinningPolicy(dates, null, ApplicantRole.SELF, "notice").evaluate(input, keys);
            assertThat(checks).filteredOn(c -> "REWINNING_RESTRICTION".equals(c.conditionCode()))
                    .singleElement().satisfies(c -> assertThat(c.status()).isEqualTo(expected));
        }
    }

    private static HouseholdFacts person(Relationship relation, RegisteredWith register, LocalDate born) {
        return new HouseholdFacts(relation, born, false, DATE.minusYears(4), false, null,
                register != RegisteredWith.SPOUSE, register, true, true, null, false, false, null);
    }

    private static ProfileAnswersSnapshot profile(HouseholdFacts relative, Boolean same, LocalDate married) {
        Applicant self = mock(Applicant.class);
        when(self.householdMembersComplete()).thenReturn(true);
        when(self.childCount()).thenReturn(null);
        var partner = new SpouseFacts(married, same, false, false, null, false, null, DATE.minusYears(35), false, true, null, null);
        return new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, self, DATES, null, null, new Spouse(partner, null, null),
                List.of(new HouseholdMember("relative", relative)), List.of(), List.of());
    }
}
