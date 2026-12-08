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
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 */
@ExtendWith(MockitoExtension.class)
class GuestDraftServiceTest {
    @Mock
    GuestDraftRepository repository;

    /** 만료 1초 전은 유효, 만료 정각부터 GUEST_DRAFT_NOT_FOUND. */
    @Test
    @Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
    void expiresExactlyAt168Hours() {
        // TODO(minseung0521, #66): [임시 2] Clock.fixed로 두 경계를 재현한다.

        // Given: 생성 시각을 정해(예: 2026-12-01T00:00:00Z) 만료가 정확히 168시간 뒤인 GuestDraft를 만들고,
        //   repository.findByTokenHash가 어떤 해시에도 그 초안을 돌려주도록 설정한다.
        //   Clock.fixed로 만료 1초 전, 만료 정각 두 시계를 준비한다.
        // When: 각 시계로 서비스를 만들어 get(가상 토큰)을 호출한다.
        // Then:
        //   - 1초 전: 저장한 answers와 expiresAt을 돌려준다.
        //   - 정각: ApiException status 404, code GUEST_DRAFT_NOT_FOUND.
        //   실패하면 만료 비교가 "이후"인지 "이상"인지 확인한다(정각부터 만료).

        fail("[임시 2] 시나리오를 작성하세요.");
    }

    /** requireActiveAnswers는 최신 답변의 사본을 돌려준다. */
    @Test
    @Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
    void returnsDefensiveCopyOfLatestAnswers() {
        // TODO(minseung0521, #66): [임시 2] 반환값을 수정해도 저장값이 바뀌지 않는지 확인한다.

        // Given: birthDate 값, residence는 null, subscriptionAccount 키는 없는 answers를 가진 유효한 초안을
        //   repository가 돌려주도록 설정하고, 시계는 만료 전으로 고정한다(Map.of는 null 값을 받지 않는다).
        // When: requireActiveAnswers를 호출해 json()으로 받은 객체의 값을 바꾼 뒤, 다시 호출한다.
        //   이어서 replaceAnswers로 초안의 답변을 바꾸고 한 번 더 호출한다.
        // Then:
        //   - 반환값을 바꿔도 초안의 answers와 다음 호출 결과는 그대로다.
        //   - 생략한 키는 없고 null인 키는 null이다.
        //   - 교체 뒤 호출은 새 답변을 돌려준다.

        fail("[임시 2] 시나리오를 작성하세요.");
    }
}
