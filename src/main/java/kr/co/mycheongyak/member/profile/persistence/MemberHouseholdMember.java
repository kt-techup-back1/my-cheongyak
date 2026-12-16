package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;

/** 안정 키로 소유 주택과 당첨 이력을 연결하는 세대원 행입니다. */
@Entity
@Table(name = "member_household_member")
public class MemberHouseholdMember {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false)
    private long memberId;
    @Column(updatable = false)
    private String memberKey;
    private short sortOrder;
    @Embedded
    private Facts facts;

    protected MemberHouseholdMember() {
    }

    public MemberHouseholdMember(long memberId, String memberKey, short sortOrder, Facts facts) {
        this.memberId = memberId;
        this.memberKey = memberKey;
        apply(sortOrder, facts);
    }

    public void apply(short sortOrder, Facts facts) {
        this.sortOrder = sortOrder;
        this.facts = facts;
    }

    public Long id() {
        return id;
    }

    public String memberKey() {
        return memberKey;
    }

    public Facts facts() {
        return facts;
    }

    @Embeddable
    public record Facts(
            @Enumerated(EnumType.STRING) Relationship relationship,
            LocalDate birthDate, Boolean ownsHome, LocalDate joinedHouseholdOn,
            Boolean ownedHomePreviously, LocalDate disposedHomeOn, Boolean sameResidentRegister,
            @Enumerated(EnumType.STRING) RegisteredWith registeredWith,
            Boolean actuallyResidingTogether, Boolean isUnmarried,
            @Enumerated(EnumType.STRING) ProfileResidence.OverseasStay overseasStayExceeded,
            Boolean spouseOwnsHome, Boolean isAdopted, LocalDate adoptedOn) {
    }

    public enum Relationship {
        LINEAL_ASCENDANT, SPOUSE_LINEAL_ASCENDANT, LINEAL_DESCENDANT, OTHER
    }

    public enum RegisteredWith {
        APPLICANT, SPOUSE, BOTH
    }
}
