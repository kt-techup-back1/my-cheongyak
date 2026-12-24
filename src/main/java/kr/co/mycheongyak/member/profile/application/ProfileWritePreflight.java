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

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
        requireRevision(actualRevision, update.revision());
        var answers = update.answers();
        var household = households.findByMemberIdOrderBySortOrder(memberId);
        var owned = homes.findByMemberIdOrderBySortOrder(memberId);
        if (update.clientSchemaVersion() == 1) {
            rejectLegacyOverwrite(answers, household, owned, winnings.findByMemberIdOrderById(memberId));
        }

        Set<String> householdKeys = household.stream().map(MemberHouseholdMember::memberKey).collect(Collectors.toSet());
        Set<String> homeKeys = owned.stream().map(MemberOwnedHome::homeKey).collect(Collectors.toSet());
        var requestedHomeKeys = checkKeys(answers, householdKeys, homeKeys);
        if (update.clientSchemaVersion() == 2 && owned.stream()
                .anyMatch(home -> home.ownershipNeedsReconfirmation() && !requestedHomeKeys.contains(home.homeKey()))) {
            throw ApiException.stateConflict();
        }
    }

    static void requireRevision(Long actual, Long expected) {
        if (!Objects.equals(actual, expected)) {
            throw ApiException.stateConflict();
        }
    }

    void checkDraft(long memberId, JsonNode answers) {
        var household = households.findByMemberIdOrderBySortOrder(memberId);
        var owned = homes.findByMemberIdOrderBySortOrder(memberId);
        // 초안과 회원 프로필은 키를 독립 발급하므로 같은 키만으로 기존 항목을 갱신할 수 없습니다.
        var existingMembers = household.stream().map(MemberHouseholdMember::memberKey).collect(Collectors.toSet());
        var existingHomes = owned.stream().map(MemberOwnedHome::homeKey).collect(Collectors.toSet());
        if (hasCollision(answers.path("household"), "memberKey", existingMembers)
                || hasCollision(answers.path("ownedHomes"), "homeKey", existingHomes)) {
            throw ApiException.stateConflict();
        }
        rejectLegacyOverwrite(answers, household, owned, winnings.findByMemberIdOrderById(memberId));
    }

    private static boolean hasCollision(JsonNode rows, String field, Set<String> existing) {
        return rows.valueStream().anyMatch(row -> existing.contains(row.path(field).asString("")));
    }

    static Set<String> checkKeys(JsonNode answers, Set<String> householdKeys, Set<String> homeKeys) {
        for (var item : answers.path("household")) {
            checkExistingKey(item.path("memberKey"), householdKeys);
        }
        var requestedHomeKeys = new HashSet<String>();
        for (var home : answers.path("ownedHomes")) {
            var key = home.path("homeKey");
            checkExistingKey(key, homeKeys);
            checkExistingKey(home.path("ownerMemberKey"), householdKeys);
            if (key.isString()) {
                requestedHomeKeys.add(key.asString());
            }
        }
        return requestedHomeKeys;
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
        boolean sendsWins = input.has("winningHistory")
                || (!input.path("spouseResetConfirmed").asBoolean(false) && input.path("spouse").has("winningHistory"))
                || input.path("household").valueStream().anyMatch(row -> row.has("winningHistory"));
        if (sendsWins && winnings.stream().anyMatch(ProfileWritePreflight::hasExtendedWin)) {
            throw ApiException.stateConflict();
        }
        if (input.has("household")) {
            var retained = input.path("household").valueStream().map(person -> person.path("memberKey").asString(""))
                    .collect(Collectors.toSet());
            for (var member : household) {
                if (!retained.contains(member.memberKey()) && (hasExtendedFacts(member)
                        || homes.stream().anyMatch(home -> member.id().equals(home.householdMemberId()))
                        || winnings.stream().anyMatch(win -> member.id().equals(win.householdMemberId())))) {
                    throw ApiException.stateConflict();
                }
            }
        }
    }

    private static boolean hasExtendedFacts(MemberHouseholdMember member) {
        var facts = member.facts();
        return facts != null && Stream.of(facts.ownsHomePreviously(), facts.disposedHomeOn(),
                facts.sameResidentRegister(), facts.registeredWith(), facts.actuallyResidingTogether(),
                facts.isUnmarried(), facts.overseasStayExceeded(), facts.spouseOwnsHome(),
                facts.isAdopted(), facts.adoptedOn()).anyMatch(Objects::nonNull);
    }

    private static boolean hasExtendedWin(MemberWinningRecord win) {
        var facts = win.facts();
        return win.ownerRole() != MemberWinningRecord.OwnerRole.APPLICANT || (facts != null
                && Stream.of(facts.supplyCategory(), facts.specialSupplyExemptionType(), facts.rewinningRestrictionUntil())
                .anyMatch(Objects::nonNull));
    }

    private static void checkExistingKey(JsonNode value, Set<String> existing) {
        if (value.isString() && !existing.contains(value.asString())) {
            throw ApiException.invalidRequest();
        }
    }
}
