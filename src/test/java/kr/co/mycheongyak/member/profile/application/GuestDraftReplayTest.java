package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.persistence.MemberPreferenceRepository;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImport;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImportRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class GuestDraftReplayTest {
    @Test
    void completedRequestReadsCurrentProfileWithoutConsumingNewDraft() {
        var accounts = mock(MemberAccountAccess.class);
        var imports = mock(ProfileDraftImportRepository.class);
        var drafts = mock(GuestDraftService.class);
        var privacy = mock(ProfileCollectionPolicy.class);
        var replacement = mock(ProfileReplacement.class);
        var preferences = mock(MemberPreferenceRepository.class);
        var service = spy(new MemberProfileService(drafts, privacy, imports, preferences,
                mock(ProfileAnswerReader.class), mock(ProfileResponseMapper.class), accounts, java.time.Clock.systemUTC(),
                mock(ProfileDraftStorage.class), replacement));
        var key = UUID.randomUUID();
        var input = new MemberProfileService.DraftImport(false, null);
        var completed = new ProfileDraftImport(1L, key.toString(), input.requestHash(), OffsetDateTime.now());
        when(imports.findByMemberIdAndIdempotencyKey(1L, key.toString())).thenReturn(Optional.of(completed));
        var current = new JsonMapper().createObjectNode().put("revision", 3);
        doReturn(current).when(service).profile(1L);

        var result = service.importDraft(1L, key, input, "new-draft");

        assertThat(result.profile()).isEqualTo(current);
        assertThat(result.expireGuestCookie()).isFalse();
        var order = inOrder(accounts, imports, service);
        order.verify(accounts).lock(1L);
        order.verify(imports).findByMemberIdAndIdempotencyKey(1L, key.toString());
        order.verify(service).profile(1L);
        verifyNoMoreInteractions(accounts, imports);
        verifyNoInteractions(drafts, privacy, replacement, preferences);
    }
}
