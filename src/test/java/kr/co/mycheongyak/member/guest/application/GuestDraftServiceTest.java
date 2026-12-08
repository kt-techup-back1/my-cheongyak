package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.fail;

/**
 * 초안 서비스의 단위 테스트(담당: 심민승). Repository는 Mock, 시각은 {@code Clock.fixed}를 씁니다.
 *
 * <p>작성 방법: 시나리오를 채운 뒤 {@code @Disabled}를 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
 */
@Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
@ExtendWith(MockitoExtension.class)
class GuestDraftServiceTest {
    @Mock
    GuestDraftRepository repository;

    /** 만료 1초 전은 유효, 만료 정각부터 GUEST_DRAFT_NOT_FOUND. */
    @Test
    void expiresExactlyAt168Hours() {
        // TODO: [임시 2] Clock.fixed로 두 경계를 재현한다.
        fail("[임시 2] 시나리오를 작성하세요.");
    }

    /** requireActiveAnswers는 최신 답변의 사본을 돌려준다. */
    @Test
    void returnsDefensiveCopyOfLatestAnswers() {
        // TODO: [임시 2] 반환값을 수정해도 저장값이 바뀌지 않는지 확인한다.
        fail("[임시 2] 시나리오를 작성하세요.");
    }
}
