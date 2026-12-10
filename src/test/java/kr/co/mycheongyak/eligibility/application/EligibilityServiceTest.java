package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 처리 순서의 단위 테스트(담당: 박상민). 두 제공자 서비스는 Mock으로 둡니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: RuleSetCatalog·EligibilityEvaluator도 {@code @Mock}으로 선언해 서비스를 직접 만듭니다.
 * MockitoExtension은 쓰지 않은 stub이 있으면 실패하므로 그 시나리오에서 호출되는 것만 설정합니다.
 */
@ExtendWith(MockitoExtension.class)
class EligibilityServiceTest {
    @Mock
    GuestDraftService drafts;

    @Mock
    AnnouncementQueryService announcements;

    @Mock
    RuleSetCatalog rules;

    @Mock
    EligibilityEvaluator evaluator;

    /** 초안이 없으면 공고를 조회하지 않는다. */
    @Test
    void skipsNoticeWhenDraftIsMissing() {
        var service = new EligibilityService(drafts, announcements, rules, evaluator);
        var missingDraft = ApiException.guestDraftNotFound();
        when(drafts.requireActiveAnswers(null)).thenThrow(missingDraft);

        assertThatThrownBy(() -> service.analyze(1024, 2050, 3101L, null)).isSameAs(missingDraft);

        verify(drafts).requireActiveAnswers(null);
        verifyNoInteractions(announcements, rules, evaluator);
    }

    @ParameterizedTest
    @CsvSource({"2059,", "2050, 3109"})
    void checksDraftBeforeRejectingSupplyOrHousingModelOutsideTheNotice(long supplyId, Long housingModelId) {
        var service = new EligibilityService(drafts, announcements, rules, evaluator);
        var resourceNotFound = ApiException.resourceNotFound();
        String cookieToken = "test-token";
        when(drafts.requireActiveAnswers(cookieToken)).thenReturn(mock(GuestAnswers.class));
        when(announcements.requireEligibilitySource(1024, supplyId, housingModelId)).thenThrow(resourceNotFound);

        assertThatThrownBy(() -> service.analyze(1024, supplyId, housingModelId, cookieToken))
                .isSameAs(resourceNotFound);

        var order = inOrder(drafts, announcements);
        order.verify(drafts).requireActiveAnswers(cookieToken);
        order.verify(announcements).requireEligibilitySource(1024, supplyId, housingModelId);
        verifyNoInteractions(rules, evaluator);
    }

    /** 취소는 NOTICE_CANCELED, 미확인은 MISSING_NOTICE_EVIDENCE와 빈 checks. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void skipsEvaluationForCanceledOrMissingNotice() {
        // TODO(박상민, #71): [자격 2] 평가기를 호출하지 않는지 확인한다.

        // Given: drafts는 가상 답변을, announcements.requireEligibilitySource는 sourceStatus가
        //   CANCELED_CONFIRMED인 경우와 MISSING_UNCONFIRMED인 경우의 EligibilitySource를 돌려주도록 설정한다.
        // When: 두 경우에 analyze를 호출한다.
        // Then:
        //   - reason은 각각 NOTICE_CANCELED, MISSING_NOTICE_EVIDENCE이고 status는 NEEDS_REVIEW, checks는 빈 목록이다.
        //   - announcementRevision은 source의 revision이다.
        //   - receiptRouteScheduleIds 빈 목록, rankGroup·priorityGroup UNKNOWN, score null,
        //     적용한 규칙이 없으므로 lawRuleSetKey·noticeRuleSetKey는 null이다.
        //   - evaluator는 호출되지 않는다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }
}
