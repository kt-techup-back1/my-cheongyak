package kr.co.mycheongyak.eligibility;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityService;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 뼈대 확인용: 미구현 메서드가 성공을 흉내 내지 않고 501을 던지는지 검사합니다.
 * 메서드를 구현하면 여기의 해당 줄을 지우고, 모두 구현하면 이 파일을 삭제합니다.
 */
class EligibilityScaffoldingTest {
    @Test
    void eligibilityStubsDoNotFakeResults() {
        var catalog = new RuleSetCatalog();
        var evaluator = new EligibilityEvaluator();
        var service = new EligibilityService(mock(GuestDraftService.class), mock(AnnouncementQueryService.class),
                catalog, evaluator);
        notImplemented(() -> service.analyze(1024, 2050, null, null));
        notImplemented(() -> catalog.select(null));
        notImplemented(() -> evaluator.evaluate(null, null, null));
    }

    private static void notImplemented(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status()).isEqualTo(501));
    }
}
