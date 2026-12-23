package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 회원의 저장된 사실과 프로필 revision입니다. 교체 시 JPA 버전 조건으로 동시 쓰기를 차단합니다. */
@Entity
@Table(name = "member_profile")
public class MemberProfile {
    @Id
    private Long memberId;
    @Version
    private Long revision;
    private OffsetDateTime updatedAt;
    @Enumerated(EnumType.STRING)
    private ApplyingWith applyingWith;
    @Enumerated(EnumType.STRING)
    private MaritalStatus maritalStatus;
    @Embedded
    private Facts facts;
    @Embedded
    private ConfirmationDates confirmationDates;
    @Embedded
    private ProfileResidence residence;
    @Embedded
    private ProfileSubscription subscription;

    protected MemberProfile() {
    }

    public MemberProfile(long memberId, ApplyingWith applyingWith, MaritalStatus maritalStatus, OffsetDateTime now) {
        this.memberId = memberId;
        this.applyingWith = applyingWith;
        this.maritalStatus = maritalStatus;
        updatedAt = now;
    }

    /** 검증·병합이 끝난 사실을 저장합니다. 이 메서드는 배우자·세대원 관계를 바꾸지 않습니다. */
    public void replaceFacts(Facts facts, ConfirmationDates confirmationDates, ProfileResidence residence,
                             ProfileSubscription subscription, OffsetDateTime now) {
        this.facts = facts;
        this.confirmationDates = confirmationDates;
        this.residence = residence;
        this.subscription = subscription;
        updatedAt = now;
    }

    /** 법적 혼인 상태와 분석 명의를 별도 값으로 유지합니다. */
    public void recordMaritalStatus(MaritalStatus status, ApplyingWith mode, OffsetDateTime now) {
        maritalStatus = status;
        applyingWith = mode;
        updatedAt = now;
    }

    public Long revision() {
        return revision;
    }

    public ApplyingWith applyingWith() {
        return applyingWith;
    }

    public MaritalStatus maritalStatus() {
        return maritalStatus;
    }

    public Facts facts() {
        return facts;
    }

    public ConfirmationDates confirmationDates() {
        return confirmationDates;
    }

    public ProfileResidence residence() {
        return residence;
    }

    public ProfileSubscription subscription() {
        return subscription;
    }

    /** 값이 비어 있으면 미응답 상태를 유지합니다. */
    @Embeddable
    public record Facts(
            LocalDate birthDate, Boolean isHouseholder, Boolean ownsHome, Boolean ownedHomePreviously,
            LocalDate disposedHomeOn, Boolean hasWinningHistory,
            Boolean hasDisqualifiedWinCancellation, LocalDate disqualifiedWonOn,
            Integer householdSize, Integer childCount,
            Boolean householdMembersComplete, Short householdOwnedHomeCount, Boolean ownedHomesComplete,
            Long monthlyApplicantIncomeWon, Short unbornChildCount, Boolean isSingleParentHousehold,
            LocalDate employmentStartedOn, Short totalEmploymentMonths, LocalDate marriagePlannedOn,
            Boolean paidIncomeTaxForFiveYears, Long monthlyHouseholdIncomeWon, Long householdAssetsWon,
            Long realEstateAssetsWon, Long carValueWon, Boolean dualIncome,
            @Enumerated(EnumType.STRING) YouthStatus youthStatus,
            LocalDate graduatedOn, Long monthlyParentIncomeWon, Long parentAssetsWon, String supportStatus) {
    }

    /** 그룹 확인일과 산정 기준연도입니다. null 그룹을 임의로 보정하지 않습니다. */
    @Embeddable
    public record ConfirmationDates(
            LocalDate factAsOfDate, LocalDate householdConfirmedOn, LocalDate housingConfirmedOn,
            LocalDate incomeAssetConfirmedOn, LocalDate subscriptionConfirmedOn,
            Short incomeReferenceYear, Short assetReferenceYear) {
    }

    public enum ApplyingWith {
        ALONE, SPOUSE, FIANCE
    }

    public enum MaritalStatus {
        SINGLE, PRE_MARRIED, MARRIED, DIVORCED, WIDOWED
    }

    public enum YouthStatus {
        STUDYING, GRADUATED, EMPLOYED, OTHER
    }
}
