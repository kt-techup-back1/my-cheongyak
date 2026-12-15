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

import java.math.BigDecimal;
import java.time.LocalDate;

/** 물리 주택당 한 행을 저장합니다. 서버가 정한 안정 키는 최초 생성 이후 유지합니다. */
@Entity
@Table(name = "member_owned_home")
public class MemberOwnedHome {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false)
    private long memberId;
    @Column(updatable = false)
    private String homeKey;
    private short sortOrder;
    @Enumerated(EnumType.STRING)
    private OwnerRole ownerRole;
    private Long householdMemberId;
    @Column(insertable = false, updatable = false)
    private boolean ownershipNeedsReconfirmation;
    @Embedded
    private Facts facts;

    protected MemberOwnedHome() {
    }

    public MemberOwnedHome(long memberId, String homeKey, short sortOrder, OwnerRole ownerRole,
                           Long householdMemberId, Facts facts) {
        this.memberId = memberId;
        this.homeKey = homeKey;
        apply(sortOrder, ownerRole, householdMemberId, facts);
    }

    /** 저장 순서와 확인 사실을 바꿉니다. 재확인 상태의 변경은 전용 저장 경로로 처리합니다. */
    public void apply(short sortOrder, OwnerRole ownerRole, Long householdMemberId, Facts facts) {
        this.sortOrder = sortOrder;
        this.ownerRole = ownerRole;
        this.householdMemberId = householdMemberId;
        this.facts = facts;
    }

    public String homeKey() {
        return homeKey;
    }

    public OwnerRole ownerRole() {
        return ownerRole;
    }

    public Long householdMemberId() {
        return householdMemberId;
    }

    public boolean ownershipNeedsReconfirmation() {
        return ownershipNeedsReconfirmation;
    }

    public Facts facts() {
        return facts;
    }

    /** 주소 없이 주택 소유 예외 판정에 필요한 확인 사실을 보존합니다. */
    @Embeddable
    public record Facts(
            @Enumerated(EnumType.STRING) AssetKind assetKind,
            @Enumerated(EnumType.STRING) HousingKind housingKind,
            BigDecimal exclusiveAreaM2,
            Long officialPriceWon,
            Short officialPriceBaseYear,
            Long acquisitionPriceWon,
            BigDecimal ownershipSharePercent,
            @Enumerated(EnumType.STRING) AcquisitionReason acquisitionReason,
            Boolean acquiredFromOriginalSupply,
            Boolean locatedInMetroArea,
            Boolean locatedInNonUrbanOrMyeon,
            Boolean relocatedFromLocation,
            Boolean livedInBeforeAcquisitionOneYear,
            LocalDate useApprovedOn,
            Short builtYear,
            LocalDate acquiredOn,
            Boolean hasDifferingCoOwnerTerms) {
    }

    public enum OwnerRole {
        APPLICANT, SPOUSE, JOINT_APPLICANT_SPOUSE, HOUSEHOLD_MEMBER, JOINT_WITH_HOUSEHOLD
    }

    public enum AssetKind {
        HOUSE, PRESALE_RIGHT, OCCUPANCY_RIGHT
    }

    public enum HousingKind {
        APARTMENT, DETACHED, MULTI_USER, MULTI_HOUSEHOLD, ROW_HOUSE, MULTI_FAMILY, URBAN_HOUSING, OFFICETEL, OTHER
    }

    public enum AcquisitionReason {
        PURCHASE, INHERITANCE, GIFT, FIRST_COME_UNSOLD, JEONSE_DEPOSIT_UNRETURNED_AUCTION,
        TENANT_LIFETIME_FIRST_PURCHASE, RELOCATION, OTHER
    }
}
