package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMember;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMemberRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfile;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecord;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecordRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 프로필 교체 전에 버전, 키 소속, 구버전 데이터 손실과 재확인 유실 여부를 검사합니다. */
@Component
class ProfileWritePreflight {
    private final MemberProfileRepository profiles;
    private final MemberHouseholdMemberRepository households;
    private final MemberOwnedHomeRepository homes;
    private final MemberWinningRecordRepository winnings;

    ProfileWritePreflight(MemberProfileRepository profiles, MemberHouseholdMemberRepository households,
                          MemberOwnedHomeRepository homes, MemberWinningRecordRepository winnings) {
        this.profiles = profiles;
        this.households = households;
        this.homes = homes;
        this.winnings = winnings;
    }

    /** HTTP 입구의 기존 상태 검사입니다. 실제 쓰기에서는 동일 규칙과 CAS를 쓰기 트랜잭션 안에서 적용합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void check(long memberId, MemberProfileService.ProfileUpdate update) {
        Long actualRevision = profiles.findById(memberId).map(MemberProfile::revision).orElse(null);
        if (!Objects.equals(actualRevision, update.revision())) {
            throw ApiException.stateConflict();
        }
        var answers = update.answers();
        var household = households.findByMemberIdOrderBySortOrder(memberId);
        var owned = homes.findByMemberIdOrderBySortOrder(memberId);
        if (update.clientSchemaVersion() == 1) {
            rejectLegacyOverwrite(answers, household, owned, winnings.findByMemberIdOrderById(memberId));
        }

        Set<String> householdKeys = household.stream().map(MemberHouseholdMember::memberKey).collect(Collectors.toSet());
        Set<String> homeKeys = owned.stream().map(MemberOwnedHome::homeKey).collect(Collectors.toSet());
        for (var item : answers.path("household")) {
            checkExistingKey(item.path("memberKey"), householdKeys);
        }
        var requestedHomeKeys = new java.util.HashSet<String>();
        for (var home : answers.path("ownedHomes")) {
            var key = home.path("homeKey");
            checkExistingKey(key, homeKeys);
            checkExistingKey(home.path("ownerMemberKey"), householdKeys);
            if (key.isString()) {
                requestedHomeKeys.add(key.asString());
            }
        }
        if (update.clientSchemaVersion() == 2 && answers.has("ownedHomes") && owned.stream()
                .anyMatch(home -> home.ownershipNeedsReconfirmation() && !requestedHomeKeys.contains(home.homeKey()))) {
            throw ApiException.stateConflict();
        }
    }

    private static void rejectLegacyOverwrite(JsonNode input, List<MemberHouseholdMember> household,
                                              List<MemberOwnedHome> homes, List<MemberWinningRecord> winnings) {
        boolean unkeyedHousehold = false;
        if (input.has("household")) {
            var requested = input.path("household");
            unkeyedHousehold = requested.isNull() || requested.isEmpty();
            for (var member : requested) {
                unkeyedHousehold |= !member.path("memberKey").isString();
            }
        }
        if (unkeyedHousehold && (household.stream().anyMatch(ProfileWritePreflight::hasExtendedFacts)
                || homes.stream().anyMatch(home -> home.householdMemberId() != null)
                || winnings.stream().anyMatch(win -> win.householdMemberId() != null))) {
            throw ApiException.stateConflict();
        }
        if (input.has("winningHistory") && winnings.stream().anyMatch(ProfileWritePreflight::hasExtendedWin)) {
            throw ApiException.stateConflict();
        }
    }

    private static boolean hasExtendedFacts(MemberHouseholdMember member) {
        var facts = member.facts();
        return facts != null && (facts.ownedHomePreviously() != null || facts.disposedHomeOn() != null
                || facts.sameResidentRegister() != null || facts.registeredWith() != null
                || facts.actuallyResidingTogether() != null || facts.isUnmarried() != null
                || facts.overseasStayExceeded() != null || facts.spouseOwnsHome() != null
                || facts.isAdopted() != null || facts.adoptedOn() != null);
    }

    private static boolean hasExtendedWin(MemberWinningRecord win) {
        var facts = win.facts();
        return win.ownerRole() != MemberWinningRecord.OwnerRole.APPLICANT || (facts != null
                && (facts.supplyCategory() != null || facts.specialSupplyExemptionType() != null
                || facts.rewinningRestrictionUntil() != null));
    }

    private static void checkExistingKey(JsonNode value, Set<String> existing) {
        if (value.isString() && !existing.contains(value.asString())) {
            throw ApiException.invalidRequest();
        }
    }
}
