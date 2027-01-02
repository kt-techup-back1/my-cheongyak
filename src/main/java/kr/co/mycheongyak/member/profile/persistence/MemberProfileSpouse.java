package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;

/** 법령상 세대 판정에도 쓰는 배우자 사실입니다. 분석 명의 변경만으로 삭제하지 않습니다. */
@Entity
@Table(name = "member_profile_spouse")
public class MemberProfileSpouse {
    @Id
    private Long memberId;
    @Embedded
    private Facts facts;
    @Embedded
    private ProfileResidence residence;
    @Embedded
    private ProfileSubscription subscription;

    protected MemberProfileSpouse() {
    }

    public MemberProfileSpouse(long memberId, Facts facts, ProfileResidence residence,
                               ProfileSubscription subscription) {
        this.memberId = memberId;
        this.facts = facts;
        this.residence = residence;
        this.subscription = subscription;
    }

    public Facts facts() {
        return facts;
    }

    public ProfileResidence residence() {
        return residence;
    }

    public ProfileSubscription subscription() {
        return subscription;
    }

    @Embeddable
    public record Facts(
            LocalDate marriedOn, Boolean sameResidentRegisterAsApplicant, Boolean ownsHome,
            Boolean ownedHomePreviously, LocalDate disposedHomeOn, Boolean hasWinningHistory,
            Boolean hasDisqualifiedWinCancellation, LocalDate disqualifiedWonOn,
            Long monthlyIncomeWon, LocalDate birthDate, Boolean isHouseholder, Boolean paidIncomeTaxForFiveYears,
            Boolean remarriedToSamePerson) {
    }
}
