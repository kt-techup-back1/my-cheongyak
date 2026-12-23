package kr.co.mycheongyak.member.profile.application;

import jakarta.persistence.EntityManager;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 회원 입력과 비회원 초안의 저장에 같은 회원 잠금과 관계형 저장 순서를 적용합니다. */
@Component
public class ProfileDraftStorage {
    private final ProfileDraftMapper mapper;
    private final MemberAccountAccess accounts;
    private final MemberProfileRepository profiles;
    private final MemberProfileSpouseRepository spouses;
    private final MemberHouseholdMemberRepository households;
    private final MemberOwnedHomeRepository homes;
    private final MemberWinningRecordRepository winnings;
    private final EntityManager entities;

    ProfileDraftStorage(ProfileDraftMapper mapper, MemberAccountAccess accounts, MemberProfileRepository profiles, MemberProfileSpouseRepository spouses,
                        MemberHouseholdMemberRepository households, MemberOwnedHomeRepository homes,
                        MemberWinningRecordRepository winnings, EntityManager entities) {
        this.entities = entities;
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
        lockUnwrittenProfile(memberId);
        persist(memberId, draft, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void insertMember(long memberId, JsonNode answers, OffsetDateTime now) {
        var draft = mapper.mapMember(answers);
        lockUnwrittenProfile(memberId);
        // 미작성 상태의 기대 버전은 생략 또는 null입니다. 0도 기존 프로필의 버전입니다.
        if (answers.path("revision").isIntegralNumber()) {
            throw ApiException.stateConflict();
        }
        ProfileWritePreflight.checkKeys(answers, Set.of(), Set.of());
        var saved = persist(memberId, draft, now);
        entities.flush();
        entities.refresh(saved);
    }

    private void lockUnwrittenProfile(long memberId) {
        accounts.lock(memberId);
        if (profiles.findById(memberId).isPresent()) {
            throw ApiException.stateConflict();
        }
    }

    private MemberProfile persist(long memberId, Draft draft, OffsetDateTime now) {
        var profile = new MemberProfile(memberId, draft.applyingWith(), draft.maritalStatus(), now);
        profile.replaceFacts(draft.facts(), draft.dates(), draft.residence(), draft.subscription(), now);
        var saved = profiles.save(profile);
        saveChildren(memberId, draft, List.of(), List.of());
        return saved;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    Map<String, Long> replaceChildren(long memberId, Draft draft, boolean resetPartner) {
        if (resetPartner) {
            homes.preserveJointHomesForReconfirmation(memberId);
        }
        var memberKeys = draft.household().stream().map(HouseholdMember::memberKey).toList();
        var homeKeys = draft.homes().stream().map(Home::homeKey).toList();
        for (var home : homes.findByMemberIdOrderBySortOrder(memberId)) {
            if (!homeKeys.contains(home.homeKey())
                    && (home.ownershipNeedsReconfirmation() || homes.deleteOrdinaryHome(memberId, home.homeKey()) != 1)) {
                throw ApiException.stateConflict();
            }
        }
        for (var role : MemberWinningRecord.OwnerRole.values()) {
            winnings.deleteByMemberIdAndOwnerRole(memberId, role);
        }
        if (resetPartner || draft.spouse() == null) {
            spouses.deleteById(memberId);
        }
        entities.flush();
        for (var member : households.findByMemberIdOrderBySortOrder(memberId)) {
            if (!memberKeys.contains(member.memberKey())
                    && households.deleteKeepingJointHomes(memberId, member.memberKey()) != 1) {
                throw ApiException.stateConflict();
            }
        }

        // 중간 삭제나 이전 처분이 남긴 순서 공백을 먼저 압축해야 최대 개수에서도 끝에 추가할 수 있습니다.
        var remainingMembers = households.findByMemberIdOrderBySortOrder(memberId).stream()
                .map(MemberHouseholdMember::memberKey).toList();
        var remainingHomes = homes.findByMemberIdOrderBySortOrder(memberId).stream()
                .map(MemberOwnedHome::homeKey).toList();
        if (!remainingMembers.isEmpty()) {
            remainingMembers = memberKeys.stream().filter(remainingMembers::contains).toList();
            households.reorderHouseholdMembers(memberId, remainingMembers);
        }
        if (!remainingHomes.isEmpty()) {
            remainingHomes = homeKeys.stream().filter(java.util.Objects::nonNull).filter(remainingHomes::contains).toList();
            homes.reorderOwnedHomes(memberId, remainingHomes);
        }
        return saveChildren(memberId, draft, remainingMembers, remainingHomes);
    }

    private Map<String, Long> saveChildren(long memberId, Draft draft, List<String> memberOrder, List<String> homeOrder) {
        if (draft.spouse() != null) {
            var spouse = draft.spouse();
            spouses.save(new MemberProfileSpouse(memberId, spouse.facts(), spouse.residence(), spouse.subscription()));
        }
        // native 변경은 컨텍스트를 비우므로 기존 행도 이 시점에서 새로 읽습니다.
        var existingMembers = new HashMap<String, MemberHouseholdMember>();
        if (!memberOrder.isEmpty()) {
            households.findByMemberIdOrderBySortOrder(memberId).forEach(row -> existingMembers.put(row.memberKey(), row));
        }
        var memberIds = new HashMap<String, Long>();
        var orderedMembers = new ArrayList<String>();
        short tail = (short) memberOrder.size();
        for (var member : draft.household()) {
            String key = stableKey(member.memberKey());
            var stored = existingMembers.get(key);
            if (stored == null) {
                stored = households.save(new MemberHouseholdMember(memberId, key, tail++, member.facts()));
            } else {
                stored.apply((short) memberOrder.indexOf(key), member.facts());
            }
            memberIds.put(key, stored.id());
            orderedMembers.add(key);
        }
        entities.flush();
        if (!memberOrder.isEmpty() && !memberOrder.equals(orderedMembers)) {
            households.reorderHouseholdMembers(memberId, orderedMembers);
        }

        var existingHomes = new HashMap<String, MemberOwnedHome>();
        if (!homeOrder.isEmpty()) {
            homes.findByMemberIdOrderBySortOrder(memberId).forEach(row -> existingHomes.put(row.homeKey(), row));
        }
        var orderedHomes = new ArrayList<String>();
        tail = (short) homeOrder.size();
        for (var home : draft.homes()) {
            var key = stableKey(home.homeKey());
            var owner = resolveHousehold(memberIds, home.memberKey());
            var stored = existingHomes.get(key);
            if (stored == null) {
                homes.save(new MemberOwnedHome(memberId, key, tail++, home.role(), owner, home.facts()));
            } else {
                short order = (short) homeOrder.indexOf(key);
                if (stored.ownershipNeedsReconfirmation()) {
                    stored.apply(order, stored.ownerRole(), stored.householdMemberId(), home.facts());
                } else {
                    stored.apply(order, home.role(), owner, home.facts());
                }
            }
            orderedHomes.add(key);
        }
        entities.flush();
        if (!homeOrder.isEmpty() && !homeOrder.equals(orderedHomes)) {
            homes.reorderOwnedHomes(memberId, orderedHomes);
        }
        for (var win : draft.winnings()) {
            winnings.save(new MemberWinningRecord(memberId, win.role(),
                    resolveHousehold(memberIds, win.memberKey()), win.facts()));
        }
        return memberIds;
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
