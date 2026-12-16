package kr.co.mycheongyak.member.profile.persistence;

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

/** 신청자, 배우자 또는 확인된 세대원의 과거 당첨 사실과 특례 기록입니다. */
@Entity
@Table(name = "member_winning_record")
public class MemberWinningRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long memberId;
    @Enumerated(EnumType.STRING)
    private OwnerRole ownerRole;
    private Long householdMemberId;
    @Embedded
    private Facts facts;

    protected MemberWinningRecord() {
    }

    public MemberWinningRecord(long memberId, OwnerRole ownerRole, Long householdMemberId, Facts facts) {
        this.memberId = memberId;
        this.ownerRole = ownerRole;
        this.householdMemberId = householdMemberId;
        this.facts = facts;
    }

    public OwnerRole ownerRole() {
        return ownerRole;
    }

    public Long householdMemberId() {
        return householdMemberId;
    }

    public Facts facts() {
        return facts;
    }

    @Embeddable
    public record Facts(
            LocalDate wonOn,
            String type,
            @Enumerated(EnumType.STRING) SupplyCategory supplyCategory,
            @Enumerated(EnumType.STRING) SpecialSupplyExemption specialSupplyExemptionType,
            LocalDate rewinningRestrictionUntil) {
    }

    public enum OwnerRole {
        APPLICANT, SPOUSE, HOUSEHOLD_MEMBER
    }

    public enum SupplyCategory {
        GENERAL_POINT, GENERAL_LOTTERY, SP_FIRST, SP_MARRY, SP_MULTI, SP_ELDER, SP_NEW, SP_YOUTH,
        SP_ORG, PUBLIC_RENTAL, OTHER
    }

    public enum SpecialSupplyExemption {
        NONE, PRE_MARRIAGE_NEWLYWED, CHILDBIRTH_EXTRA_ONCE
    }
}
