package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.fail;

/**
 * 처리 순서의 단위 테스트(담당: 박상민). 두 제공자 서비스는 Mock으로 둡니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 시나리오를 채우고 그 메서드의 {@code @Disabled}만 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
 */
@ExtendWith(MockitoExtension.class)
class EligibilityServiceTest {
    @Mock
    GuestDraftService drafts;

    @Mock
    AnnouncementQueryService announcements;

    /** 초안이 없으면 공고를 조회하지 않는다. */
    @Test
    @Disabled("[자격 1] 기능 구현과 함께 작성합니다.")
    void checksDraftBeforeNotice() {
        // TODO(Sara03C, #69): [자격 1] Mockito의 호출 순서와 미호출을 확인한다.
        fail("[자격 1] 시나리오를 작성하세요.");
    }

    /** 취소는 NOTICE_CANCELED, 미확인은 MISSING_NOTICE_EVIDENCE와 빈 checks. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void skipsEvaluationForCanceledOrMissingNotice() {
        // TODO(Sara03C, #71): [자격 2] 평가기를 호출하지 않는지 확인한다.
        fail("[자격 2] 시나리오를 작성하세요.");
    }
}
