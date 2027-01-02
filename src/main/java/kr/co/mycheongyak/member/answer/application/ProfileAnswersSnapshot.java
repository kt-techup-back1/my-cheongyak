package kr.co.mycheongyak.member.answer.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 분석에 쓰는 답변 사실과 확인일입니다. null은 확인되지 않은 값을 뜻합니다. */
public record ProfileAnswersSnapshot(ApplyingWith applyingWith, MaritalStatus maritalStatus,
                                     Applicant applicant, ConfirmationDates confirmationDates,
                                     Residence residence, Subscription subscription, Spouse spouse,
                                     List<HouseholdMember> household, List<Home> homes, List<Winning> winnings) {
    public ProfileAnswersSnapshot {
        household = List.copyOf(household);
        homes = List.copyOf(homes);
        winnings = List.copyOf(winnings);
    }

    @Override
    public String toString() {
        return "ProfileAnswersSnapshot";
    }

    public record Spouse(SpouseFacts facts, Residence residence, Subscription subscription) { }

    public record HouseholdMember(String memberKey, HouseholdFacts facts) { }

    public record Home(String homeKey, HomeOwner role, String memberKey, HomeFacts facts,
                       boolean ownershipNeedsReconfirmation) { }

    public record Winning(WinningOwner role, String memberKey, WinningFacts facts) { }

    public record Applicant(LocalDate birthDate, Boolean isHouseholder, Boolean ownsHome, Boolean
                            ownedHomePreviously, LocalDate disposedHomeOn, Boolean hasWinningHistory, Integer
                            householdSize, Integer childCount, Boolean householdMembersComplete, Short
                            householdOwnedHomeCount, Boolean ownedHomesComplete, Long monthlyApplicantIncomeWon,
                            Short unbornChildCount, Boolean isSingleParentHousehold, LocalDate employmentStartedOn,
                            Short totalEmploymentMonths, LocalDate marriagePlannedOn, Boolean
                            paidIncomeTaxForFiveYears, Long monthlyHouseholdIncomeWon, Long householdAssetsWon, Long
                            realEstateAssetsWon, Long carValueWon, Boolean dualIncome, YouthStatus youthStatus,
                            LocalDate graduatedOn, Long monthlyParentIncomeWon, Long parentAssetsWon, String
                            supportStatus, Boolean hasDisqualifiedWinCancellation, LocalDate disqualifiedWonOn) {
    }

    public record ConfirmationDates(LocalDate factAsOfDate, LocalDate householdConfirmedOn, LocalDate
                                    housingConfirmedOn, LocalDate incomeAssetConfirmedOn, LocalDate
                                    subscriptionConfirmedOn, Short incomeReferenceYear, Short assetReferenceYear) {
    }

    public record SpouseFacts(LocalDate marriedOn, Boolean sameResidentRegisterAsApplicant, Boolean ownsHome,
                              Boolean ownedHomePreviously, LocalDate disposedHomeOn, Boolean hasWinningHistory,
                              Long monthlyIncomeWon, LocalDate birthDate, Boolean isHouseholder, Boolean
                              paidIncomeTaxForFiveYears, Boolean hasDisqualifiedWinCancellation, LocalDate disqualifiedWonOn,
                              Boolean remarriedToSamePerson) {
        public SpouseFacts(LocalDate marriedOn, Boolean sameResidentRegisterAsApplicant, Boolean ownsHome,
                           Boolean ownedHomePreviously, LocalDate disposedHomeOn, Boolean hasWinningHistory,
                           Long monthlyIncomeWon, LocalDate birthDate, Boolean isHouseholder, Boolean paidIncomeTaxForFiveYears,
                           Boolean hasDisqualifiedWinCancellation, LocalDate disqualifiedWonOn) {
            this(marriedOn, sameResidentRegisterAsApplicant, ownsHome, ownedHomePreviously, disposedHomeOn,
                    hasWinningHistory, monthlyIncomeWon, birthDate, isHouseholder, paidIncomeTaxForFiveYears,
                    hasDisqualifiedWinCancellation, disqualifiedWonOn, null);
        }
    }

    public record HouseholdFacts(Relationship relationship, LocalDate birthDate, Boolean ownsHome, LocalDate
                                 joinedHouseholdOn, Boolean ownsHomePreviously, LocalDate disposedHomeOn, Boolean
                                 sameResidentRegister, RegisteredWith registeredWith, Boolean
                                 actuallyResidingTogether, Boolean isUnmarried, OverseasStay overseasStayExceeded,
                                 Boolean spouseOwnsHome, Boolean isAdopted, LocalDate adoptedOn) {
    }

    public record HomeFacts(AssetKind assetKind, HousingKind housingKind, BigDecimal exclusiveAreaM2, Long
                            officialPriceWon, Short officialPriceBaseYear, Long acquisitionPriceWon, BigDecimal
                            ownershipSharePercent, AcquisitionReason acquisitionReason, Boolean
                            acquiredFromOriginalSupply, Boolean locatedInMetroArea, Boolean
                            locatedInNonUrbanOrMyeon, Boolean relocatedFromLocation, Boolean
                            livedInBeforeAcquisitionOneYear, LocalDate useApprovedOn, Short builtYear, LocalDate
                            acquiredOn, Boolean hasDifferingCoOwnerTerms) {
    }

    public record WinningFacts(LocalDate wonOn, String type, SupplyCategory supplyCategory, SpecialSupplyExemption
                               specialSupplyExemptionType, LocalDate rewinningRestrictionUntil) {
    }

    public record Residence(String currentSidoCode, String currentSigunguCode, OverseasStay overseasStayExceeded,
                            Boolean overseasStayBusinessExempt, Boolean currentlyInKorea, String
                            continuousSidoCode, LocalDate continuousSidoSince, String continuousHousingAreaCode,
                            LocalDate continuousHousingAreaSince) {
    }

    public record Subscription(Boolean accountHasAccount, AccountType accountType, LocalDate
                               accountQualifyingJoinedOn, Long accountRecognizedAmountWon, LocalDate
                               accountOpenedOn, Integer accountRecognizedPaymentCount, Long
                               accountRecognizedPaymentWon, Long accountDepositWon, Boolean
                               accountWasUsedForWinning) {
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

    public enum Relationship {
        LINEAL_ASCENDANT, SPOUSE_LINEAL_ASCENDANT, LINEAL_DESCENDANT, OTHER
    }

    public enum RegisteredWith {
        APPLICANT, SPOUSE, BOTH
    }

    public enum HomeOwner {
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

    public enum WinningOwner {
        APPLICANT, SPOUSE, HOUSEHOLD_MEMBER
    }

    public enum SupplyCategory {
        GENERAL_POINT, GENERAL_LOTTERY, SP_FIRST, SP_MARRY, SP_MULTI, SP_ELDER, SP_NEW, SP_YOUTH,
        SP_ORG, PUBLIC_RENTAL, OTHER
    }

    public enum SpecialSupplyExemption {
        NONE, PRE_MARRIAGE_NEWLYWED, CHILDBIRTH_EXTRA_ONCE
    }

    public enum OverseasStay {
        YES, NO
    }

    public enum AccountType {
        HOUSING_SUBSCRIPTION_SAVINGS, SUBSCRIPTION_DEPOSIT, SUBSCRIPTION_INSTALLMENT, NONE
    }
}
