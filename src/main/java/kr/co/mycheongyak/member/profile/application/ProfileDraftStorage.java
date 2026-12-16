package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMember;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMemberRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfile;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouse;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouseRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecord;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecordRepository;
import kr.co.mycheongyak.member.profile.persistence.ProfileResidence;
import kr.co.mycheongyak.member.profile.persistence.ProfileSubscription;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 검증된 이관 스냅샷을 관계형 프로필로 옮깁니다. 회원 잠금 뒤 최초 작성 여부를 확인합니다. 동의·멱등 키는 호출자 계약입니다. */
@Component
public class ProfileDraftStorage {
    private final ProfileDraftMapper mapper;
    private final MemberAccountAccess accounts;
    private final MemberProfileRepository profiles;
    private final MemberProfileSpouseRepository spouses;
    private final MemberHouseholdMemberRepository households;
    private final MemberOwnedHomeRepository homes;
    private final MemberWinningRecordRepository winnings;

    ProfileDraftStorage(ProfileDraftMapper mapper, MemberAccountAccess accounts, MemberProfileRepository profiles, MemberProfileSpouseRepository spouses,
                        MemberHouseholdMemberRepository households, MemberOwnedHomeRepository homes,
                        MemberWinningRecordRepository winnings) {
        this.mapper = mapper;
        this.accounts = accounts;
        this.profiles = profiles;
        this.spouses = spouses;
        this.households = households;
        this.homes = homes;
        this.winnings = winnings;
    }

    /**
     * 프로필이 없는 회원에 처음 저장합니다. 입력의 안정 키를 보존하고 내부 FK만 새로 연결합니다.
     * 호출자 트랜잭션이 완료 기록과 임시 입력을 같은 단위로 관리합니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void insert(long memberId, JsonNode answers, OffsetDateTime now) {
        var draft = mapper.map(answers);
        accounts.lock(memberId);
        if (profiles.findById(memberId).isPresent()) {
            throw ApiException.stateConflict();
        }
        var profile = new MemberProfile(memberId, draft.applyingWith(), draft.maritalStatus(), now);
        profile.replaceFacts(draft.facts(), draft.dates(), draft.residence(), draft.subscription(), now);
        profiles.save(profile);
        if (draft.spouse() != null) {
            var spouse = draft.spouse();
            spouses.save(new MemberProfileSpouse(memberId, spouse.facts(), spouse.residence(), spouse.subscription()));
        }
        Map<String, Long> householdIds = new HashMap<>();
        for (short i = 0; i < draft.household().size(); i++) {
            var member = draft.household().get(i);
            String key = stableKey(member.memberKey());
            var stored = households.save(new MemberHouseholdMember(memberId, key, i, member.facts()));
            householdIds.put(key, stored.id());
        }
        for (short i = 0; i < draft.homes().size(); i++) {
            var home = draft.homes().get(i);
            homes.save(new MemberOwnedHome(memberId, stableKey(home.homeKey()), i, home.role(),
                    resolveHousehold(householdIds, home.memberKey()), home.facts()));
        }
        for (var win : draft.winnings()) {
            winnings.save(new MemberWinningRecord(memberId, win.role(),
                    resolveHousehold(householdIds, win.memberKey()), win.facts()));
        }
    }

    private static Long resolveHousehold(Map<String, Long> ids, String memberKey) {
        if (memberKey == null) {
            return null;
        }
        Long id = ids.get(memberKey);
        if (id == null) {
            throw ApiException.invalidRequest();
        }
        return id;
    }

    private static String stableKey(String key) {
        return key == null ? UUID.randomUUID().toString() : key;
    }

    /** 버전과 읽기 전용 필드를 제거하고 구조 검증을 마친 이관 데이터입니다. */
    record Draft(MemberProfile.ApplyingWith applyingWith, MemberProfile.MaritalStatus maritalStatus,
                        MemberProfile.Facts facts, MemberProfile.ConfirmationDates dates, ProfileResidence residence,
                        ProfileSubscription subscription, Spouse spouse, List<HouseholdMember> household,
                        List<Home> homes, List<Winning> winnings) {
        public Draft {
            household = List.copyOf(household);
            homes = List.copyOf(homes);
            winnings = List.copyOf(winnings);
        }
    }

    record HouseholdMember(String memberKey, MemberHouseholdMember.Facts facts) {
    }

    record Home(String homeKey, MemberOwnedHome.OwnerRole role, String memberKey, MemberOwnedHome.Facts facts) {
    }

    record Winning(MemberWinningRecord.OwnerRole role, String memberKey, MemberWinningRecord.Facts facts) {
    }

    record Spouse(MemberProfileSpouse.Facts facts, ProfileResidence residence, ProfileSubscription subscription) {
    }
}
