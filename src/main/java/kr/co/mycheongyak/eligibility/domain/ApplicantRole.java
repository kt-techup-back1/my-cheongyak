package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;

import java.time.LocalDate;

/** 신청 명의만 전환한다. 회원 ID와 원본의 주택·당첨 이력 소유자 키는 바뀌지 않는다. */
public enum ApplicantRole {
    SELF, SPOUSE;

    public record Personal(LocalDate birthDate, Boolean householder, Residence residence, Subscription subscription,
                           Boolean ownsHome, Boolean previouslyOwned, LocalDate disposedOn, Boolean paidIncomeTaxForFiveYears) {
        @Override
        public String toString() {
            return "Personal";
        }
    }

    public Personal personal(ProfileAnswersSnapshot profile) {
        if (this == SPOUSE) {
            var partner = profile.spouse();
            var facts = spouseFacts(profile);
            return new Personal(facts == null ? null : facts.birthDate(), facts == null ? null : facts.isHouseholder(),
                    partner == null ? null : partner.residence(), partner == null ? null : partner.subscription(),
                    facts == null ? null : facts.ownsHome(), facts == null ? null : facts.ownedHomePreviously(),
                    facts == null ? null : facts.disposedHomeOn(),
                    facts == null ? null : facts.paidIncomeTaxForFiveYears());
        }
        var facts = profile.applicant();
        return new Personal(facts == null ? null : facts.birthDate(), facts == null ? null : facts.isHouseholder(),
                profile.residence(), profile.subscription(), facts == null ? null : facts.ownsHome(),
                facts == null ? null : facts.ownedHomePreviously(), facts == null ? null : facts.disposedHomeOn(),
                facts == null ? null : facts.paidIncomeTaxForFiveYears());
    }

    public boolean owns(Home home) {
        if (home.role() == HomeOwner.JOINT_APPLICANT_SPOUSE) {
            return true;
        }
        return this == SPOUSE ? home.role() == HomeOwner.SPOUSE
                : home.role() == HomeOwner.APPLICANT || home.role() == HomeOwner.JOINT_WITH_HOUSEHOLD;
    }

    public boolean sharesHousehold(ProfileAnswersSnapshot profile, LocalDate date) {
        if (this == SELF) {
            return true;
        }
        var facts = spouseFacts(profile);
        return profile.maritalStatus() == MaritalStatus.MARRIED
                && facts != null && facts.marriedOn() != null && !facts.marriedOn().isAfter(date);
    }

    public HouseholdFacts relative(ProfileAnswersSnapshot profile, HouseholdFacts original) {
        if (this == SELF || original == null || original.relationship() == null) {
            return original;
        }
        var relationship = switch (original.relationship()) {
            case LINEAL_ASCENDANT -> Relationship.SPOUSE_LINEAL_ASCENDANT;
            case SPOUSE_LINEAL_ASCENDANT -> Relationship.LINEAL_ASCENDANT;
            default -> original.relationship();
        };
        var spouse = spouseFacts(profile);
        boolean shared = spouse != null && Boolean.TRUE.equals(spouse.sameResidentRegisterAsApplicant());
        var registered = switch (original.registeredWith()) {
            case APPLICANT -> RegisteredWith.SPOUSE;
            case SPOUSE -> RegisteredWith.APPLICANT;
            case BOTH -> RegisteredWith.BOTH;
            case null -> null;
        };
        Boolean same = shared ? original.sameResidentRegister() : null;
        if (registered != null) {
            same = registered != RegisteredWith.SPOUSE;
        }
        // 같은 등본이 확인돼야 기존 동거 사실과 기간을 배우자 관점에서도 사용할 수 있다.
        boolean reuse = shared && Boolean.TRUE.equals(same) && Boolean.TRUE.equals(original.sameResidentRegister());
        return new HouseholdFacts(relationship, original.birthDate(), original.ownsHome(),
                reuse ? original.joinedHouseholdOn() : null, original.ownsHomePreviously(), original.disposedHomeOn(),
                same, registered, reuse ? original.actuallyResidingTogether() : null, original.isUnmarried(),
                original.overseasStayExceeded(), original.spouseOwnsHome(), original.isAdopted(), original.adoptedOn());
    }

    private static SpouseFacts spouseFacts(ProfileAnswersSnapshot profile) {
        return profile.spouse() == null ? null : profile.spouse().facts();
    }
}
