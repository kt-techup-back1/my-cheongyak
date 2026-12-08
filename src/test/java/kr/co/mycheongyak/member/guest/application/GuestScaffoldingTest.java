package kr.co.mycheongyak.member.guest.application;

import java.time.Clock;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 뼈대 확인용: 미구현 메서드가 성공을 흉내 내지 않고 501을 던지는지 검사합니다.
 * 메서드를 구현하면 여기의 해당 줄을 지우고, 모두 구현하면 이 파일을 삭제합니다.
 */
class GuestScaffoldingTest {
    @Test
    void guestStubsDoNotFakeResults() {
        var service = new GuestDraftService(mock(GuestDraftRepository.class), Clock.systemUTC());
        notImplemented(() -> service.create(null, null));
        notImplemented(() -> service.get(null));
        notImplemented(() -> service.replace(null, null));
        notImplemented(() -> service.delete(null));
        notImplemented(() -> service.requireActiveAnswers(null));
    }

    /** 토큰 원문이 로그 문자열에 섞이지 않아야 합니다. 구현 후에도 유지할 검사이므로 GuestDraftServiceTest로 옮깁니다. */
    @Test
    void createdDraftNeverPrintsTheToken() {
        assertThat(new GuestDraftService.CreatedDraft("secret-token", null).toString()).doesNotContain("secret-token");
    }

    private static void notImplemented(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status()).isEqualTo(501));
    }
}
