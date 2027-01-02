package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AcquisitionReason;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ApplyingWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AssetKind;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HousingKind;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpecialSupplyExemption;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SupplyCategory;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Winning;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.YouthStatus;
import kr.co.mycheongyak.member.profile.persistence.MemberProfile;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouse;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMember;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecord;
import kr.co.mycheongyak.member.profile.persistence.ProfileResidence;
import kr.co.mycheongyak.member.profile.persistence.ProfileSubscription;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouseRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMemberRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecordRepository;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Optional;

/** 회원과 비회원 답변을 같은 분석 값으로 변환합니다. 영속성 식별자는 밖으로 내보내지 않습니다. */
@Service
public class ProfileAnswerReader {
    private final MemberProfileRepository profiles;
    private final MemberProfileSpouseRepository spouses;
    private final MemberHouseholdMemberRepository households;
    private final MemberOwnedHomeRepository homes;
    private final MemberWinningRecordRepository winnings;
    private final GuestDraftService guests;
    private final ProfileDraftMapper mapper;
    private final ProfileCollectionPolicy privacy;

    ProfileAnswerReader(MemberProfileRepository profiles, MemberProfileSpouseRepository spouses,
                        MemberHouseholdMemberRepository households, MemberOwnedHomeRepository homes,
                        MemberWinningRecordRepository winnings, GuestDraftService guests, ProfileDraftMapper mapper,
                        ProfileCollectionPolicy privacy) {
        this.profiles = profiles;
        this.spouses = spouses;
        this.households = households;
        this.homes = homes;
        this.winnings = winnings;
        this.guests = guests;
        this.mapper = mapper;
        this.privacy = privacy;
    }

    /**
     * 별도 커밋 스냅샷을 반환합니다. 저장 직후에는 쓰기 트랜잭션을 커밋하고 호출하세요.
     * 목록·추천에서는 상위 조합 서비스에서 한 번 읽고 공급별 평가에 동일한 답변을 전달하세요.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public Optional<ProfileAnswersSnapshot> findMemberAnswers(long memberId) {
        return findVersionedAnswers(memberId).map(VersionedAnswers::answers);
    }

    // 조회 API는 같은 트랜잭션에서 읽은 revision과 답변을 함께 반환합니다.
    Optional<VersionedAnswers> findVersionedAnswers(long memberId) {
        return profiles.findById(memberId)
                .map(profile -> new VersionedAnswers(profile.revision(), readProfile(memberId, profile)));
    }

    record VersionedAnswers(long revision, ProfileAnswersSnapshot answers) { }

    private ProfileAnswersSnapshot readProfile(long memberId, MemberProfile profile) {
        var spouse = spouses.findById(memberId)
                .map(value -> new Spouse(convert(value.facts()), convert(value.residence()), convert(value.subscription())))
                .orElse(null);
        var keys = new HashMap<Long, String>();
        var members = households.findByMemberIdOrderBySortOrder(memberId).stream().map(value -> {
            keys.put(value.id(), value.memberKey());
            return new HouseholdMember(value.memberKey(), convert(value.facts()));
        }).toList();
        return new ProfileAnswersSnapshot(enumValue(profile.applyingWith(), ApplyingWith.class),
                enumValue(profile.maritalStatus(), MaritalStatus.class), convert(profile.facts()),
                convert(profile.confirmationDates()), convert(profile.residence()), convert(profile.subscription()),
                spouse, members,
                homes.findByMemberIdOrderBySortOrder(memberId).stream()
                        .map(value -> new Home(value.homeKey(), enumValue(value.ownerRole(), HomeOwner.class),
                                keys.get(value.householdMemberId()), convert(value.facts()),
                                value.ownershipNeedsReconfirmation())).toList(),
                winnings.findByMemberIdOrderById(memberId).stream()
                        .map(value -> new Winning(enumValue(value.ownerRole(), WinningOwner.class),
                                keys.get(value.householdMemberId()), convert(value.facts()))).toList());
    }

    public ProfileAnswersSnapshot requireGuestAnswers(String cookie) {
        return fromGuestAnswers(guests.requireActiveAnswers(cookie));
    }

    /** 저장한 뒤 수집 설정이 꺼진 항목은 분석 전체를 거절하지 않고 미입력으로 봅니다. */
    public ProfileAnswersSnapshot fromGuestAnswers(GuestAnswers answers) {
        var draft = mapper.map(privacy.withoutDisallowed(ProfileDraftMapper.withAccountOwnership(answers.json())));
        var spouse = draft.spouse();
        return new ProfileAnswersSnapshot(enumValue(draft.applyingWith(), ApplyingWith.class),
                enumValue(draft.maritalStatus(), MaritalStatus.class), convert(draft.facts()), convert(draft.dates()),
                convert(draft.residence()), convert(draft.subscription()), spouse == null ? null :
                new Spouse(convert(spouse.facts()), convert(spouse.residence()), convert(spouse.subscription())),
                draft.household().stream().map(value -> new HouseholdMember(value.memberKey(), convert(value.facts()))).toList(),
                draft.homes().stream().map(value -> new Home(value.homeKey(), enumValue(value.role(), HomeOwner.class),
                        value.memberKey(), convert(value.facts()), false)).toList(),
                draft.winnings().stream().map(value -> new Winning(enumValue(value.role(), WinningOwner.class),
                        value.memberKey(), convert(value.facts()))).toList());
    }

    private static <E extends Enum<E>> E enumValue(Enum<?> value, Class<E> target) {
        return value == null ? null : Enum.valueOf(target, value.name());
    }

    private static Applicant convert(MemberProfile.Facts value) {
        return value == null ? null : new Applicant(
                value.birthDate(), value.isHouseholder(), value.ownsHome(), value.ownedHomePreviously(),
                value.disposedHomeOn(), value.hasWinningHistory(), value.householdSize(), value.childCount(),
                value.householdMembersComplete(), value.householdOwnedHomeCount(), value.ownedHomesComplete(),
                value.monthlyApplicantIncomeWon(), value.unbornChildCount(), value.isSingleParentHousehold(),
                value.employmentStartedOn(), value.totalEmploymentMonths(), value.marriagePlannedOn(),
                value.paidIncomeTaxForFiveYears(), value.monthlyHouseholdIncomeWon(), value.householdAssetsWon(),
                value.realEstateAssetsWon(), value.carValueWon(), value.dualIncome(), enumValue(value.youthStatus(),
                YouthStatus.class), value.graduatedOn(), value.monthlyParentIncomeWon(), value.parentAssetsWon(),
                value.supportStatus(), value.hasDisqualifiedWinCancellation(), value.disqualifiedWonOn());
    }

    private static ConfirmationDates convert(MemberProfile.ConfirmationDates value) {
        return value == null ? null : new ConfirmationDates(
                value.factAsOfDate(), value.householdConfirmedOn(), value.housingConfirmedOn(),
                value.incomeAssetConfirmedOn(), value.subscriptionConfirmedOn(), value.incomeReferenceYear(),
                value.assetReferenceYear());
    }

    private static SpouseFacts convert(MemberProfileSpouse.Facts value) {
        return value == null ? null : new SpouseFacts(
                value.marriedOn(), value.sameResidentRegisterAsApplicant(), value.ownsHome(),
                value.ownedHomePreviously(), value.disposedHomeOn(), value.hasWinningHistory(),
                value.monthlyIncomeWon(), value.birthDate(), value.isHouseholder(), value.paidIncomeTaxForFiveYears(),
                value.hasDisqualifiedWinCancellation(), value.disqualifiedWonOn(), value.remarriedToSamePerson());
    }

    private static HouseholdFacts convert(MemberHouseholdMember.Facts value) {
        return value == null ? null : new HouseholdFacts(
                enumValue(value.relationship(), Relationship.class), value.birthDate(), value.ownsHome(),
                value.joinedHouseholdOn(), value.ownsHomePreviously(), value.disposedHomeOn(),
                value.sameResidentRegister(), enumValue(value.registeredWith(), RegisteredWith.class),
                value.actuallyResidingTogether(), value.isUnmarried(), enumValue(value.overseasStayExceeded(),
                OverseasStay.class), value.spouseOwnsHome(), value.isAdopted(), value.adoptedOn());
    }

    private static HomeFacts convert(MemberOwnedHome.Facts value) {
        return value == null ? null : new HomeFacts(
                enumValue(value.assetKind(), AssetKind.class), enumValue(value.housingKind(), HousingKind.class),
                value.exclusiveAreaM2(), value.officialPriceWon(), value.officialPriceBaseYear(),
                value.acquisitionPriceWon(), value.ownershipSharePercent(), enumValue(value.acquisitionReason(),
                AcquisitionReason.class), value.acquiredFromOriginalSupply(), value.locatedInMetroArea(),
                value.locatedInNonUrbanOrMyeon(), value.relocatedFromLocation(),
                value.livedInBeforeAcquisitionOneYear(), value.useApprovedOn(), value.builtYear(), value.acquiredOn(),
                value.hasDifferingCoOwnerTerms());
    }

    private static WinningFacts convert(MemberWinningRecord.Facts value) {
        return value == null ? null : new WinningFacts(
                value.wonOn(), value.type(), enumValue(value.supplyCategory(), SupplyCategory.class),
                enumValue(value.specialSupplyExemptionType(), SpecialSupplyExemption.class),
                value.rewinningRestrictionUntil());
    }

    private static Residence convert(ProfileResidence value) {
        return value == null ? null : new Residence(
                value.currentSidoCode(), value.currentSigunguCode(), enumValue(value.overseasStayExceeded(),
                OverseasStay.class), value.overseasStayBusinessExempt(), value.currentlyInKorea(),
                value.continuousSidoCode(), value.continuousSidoSince(), value.continuousHousingAreaCode(),
                value.continuousHousingAreaSince());
    }

    private static Subscription convert(ProfileSubscription value) {
        return value == null ? null : new Subscription(
                value.accountHasAccount(), enumValue(value.accountType(), AccountType.class),
                value.accountQualifyingJoinedOn(), value.accountRecognizedAmountWon(), value.accountOpenedOn(),
                value.accountRecognizedPaymentCount(), value.accountRecognizedPaymentWon(), value.accountDepositWon(),
                value.accountWasUsedForWinning());
    }
}
