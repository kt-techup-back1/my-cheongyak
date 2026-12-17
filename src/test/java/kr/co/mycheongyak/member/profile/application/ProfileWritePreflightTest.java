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
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 잘못된 교체 요청 때문에 기존 세대원·주택 연결이나 재확인 대기 데이터가 사라지지 않게 지키는지 확인합니다. */
class ProfileWritePreflightTest {
    private final JsonMapper json = new JsonMapper();
    private final MemberProfileRepository profiles = mock(MemberProfileRepository.class);
    private final MemberHouseholdMemberRepository households = mock(MemberHouseholdMemberRepository.class);
    private final MemberOwnedHomeRepository homes = mock(MemberOwnedHomeRepository.class);
    private final MemberWinningRecordRepository winnings = mock(MemberWinningRecordRepository.class);
    private final ProfileWritePreflight guard = new ProfileWritePreflight(profiles, households, homes, winnings);

    /** 다른 화면에서 먼저 바뀐 프로필(옛 revision)은 덮어쓰지 못하는지 확인합니다. */
    @Test
    void checksRevisionBeforeChangingAProfile() {
        reject(1L, 1, "{}", 409);
        existing(3L);
        reject(null, 1, "{}", 409);
        reject(2L, 1, "{}", 409);
        assertThatCode(() -> guard.check(1L, update(3L, 1, "{}"))).doesNotThrowAnyException();
    }

    /** 옛 형식 요청이 주택 소유자·당첨 이력 연결을 끊는 변경은 거절하는지 확인합니다. */
    @Test
    void preventsLegacyChangesThatLoseHomeOrWinningRelationships() {
        var linkedHome = new MemberOwnedHome(1, "home", (short) 0, MemberOwnedHome.OwnerRole.HOUSEHOLD_MEMBER,
                2L, null);
        when(homes.findByMemberIdOrderBySortOrder(1)).thenReturn(List.of(linkedHome));
        reject(null, 1, "{\"household\":[{\"relationship\":\"OTHER\"}]}", 409);

        when(homes.findByMemberIdOrderBySortOrder(1)).thenReturn(List.of());
        var linkedWin = new MemberWinningRecord(1, MemberWinningRecord.OwnerRole.HOUSEHOLD_MEMBER, 2L, null);
        when(winnings.findByMemberIdOrderById(1)).thenReturn(List.of(linkedWin));
        reject(null, 1, "{\"household\":null}", 409);

        var expandedWin = new MemberWinningRecord(1, MemberWinningRecord.OwnerRole.APPLICANT, null,
                new MemberWinningRecord.Facts(null, null, MemberWinningRecord.SupplyCategory.SP_MARRY, null, null));
        when(winnings.findByMemberIdOrderById(1)).thenReturn(List.of(expandedWin));
        reject(null, 1, "{\"winningHistory\":[]}", 409);

        when(winnings.findByMemberIdOrderById(1)).thenReturn(List.of(
                new MemberWinningRecord(1, MemberWinningRecord.OwnerRole.APPLICANT, null, null)));
        assertThatCode(() -> guard.check(1L, update(null, 1, "{\"winningHistory\":[]}"))).doesNotThrowAnyException();
    }

    /** 재확인 대기 주택은 지울 수 없고, 주택 소유자는 실제 있는 세대원이어야 하는지 확인합니다. */
    @Test
    void versionTwoCannotRemovePendingHomeAndReferencesRequireExistingOwnerKeys() {
        var pendingHome = mock(MemberOwnedHome.class);
        when(pendingHome.homeKey()).thenReturn("pending");
        when(pendingHome.ownershipNeedsReconfirmation()).thenReturn(true);
        when(homes.findByMemberIdOrderBySortOrder(1)).thenReturn(List.of(pendingHome));
        var household = new MemberHouseholdMember(1, "known", (short) 0, null);
        when(households.findByMemberIdOrderBySortOrder(1)).thenReturn(List.of(household));

        reject(null, 2, "{\"ownedHomes\":[]}", 409);
        reject(null, 2, "{\"household\":[{\"memberKey\":\"other\"}]}", 400);
        reject(null, 2, "{\"ownedHomes\":[{\"homeKey\":\"other\"}]}", 400);
        reject(null, 2, "{\"ownedHomes\":[{\"homeKey\":\"pending\",\"ownerMemberKey\":\"other\"}]}", 400);
        assertThatCode(() -> guard.check(1L, update(null, 2, """
                {"household":[{"memberKey":"known"}],"ownedHomes":[{"homeKey":"pending","ownerMemberKey":"known"}]}
                """))).doesNotThrowAnyException();
        assertThatCode(() -> guard.check(1L, update(null, 2, "{}"))).doesNotThrowAnyException();
    }

    private void existing(long version) {
        var saved = mock(MemberProfile.class);
        when(saved.revision()).thenReturn(version);
        when(profiles.findById(1)).thenReturn(Optional.of(saved));
    }

    private MemberProfileService.ProfileUpdate update(Long revision, int version, String body) {
        return new MemberProfileService.ProfileUpdate(revision, version, false, json.readTree(body));
    }

    private void reject(Long revision, int version, String body, int status) {
        assertThatThrownBy(() -> guard.check(1, update(revision, version, body)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(status));
    }
}
