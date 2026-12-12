package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 처리 순서의 단위 테스트(담당: 박상민). 두 제공자 서비스는 Mock으로 둡니다.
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
    @ParameterizedTest
    @CsvSource({"CANCELED_CONFIRMED, NOTICE_CANCELED", "MISSING_UNCONFIRMED, MISSING_NOTICE_EVIDENCE"})
    void skipsEvaluationForCanceledOrUnconfirmedNotice(String sourceStatus, String expectedReason) {
        var service = new EligibilityService(drafts, announcements, rules, evaluator);
        var source = new EligibilitySource(1024, 7, null, null, null, "SEOUL", sourceStatus,
                "PRIVATE", null, 2050, "GENERAL", null, List.of());
        when(drafts.requireActiveAnswers("test-token")).thenReturn(mock(GuestAnswers.class));
        when(announcements.requireEligibilitySource(1024, 2050, null)).thenReturn(source);

        var result = service.analyze(1024, 2050, null, "test-token");

        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo(expectedReason);
        assertThat(result.announcementRevision()).isEqualTo(source.revision());
        assertThat(result.checks()).isEmpty();
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
        assertThat(result.rankGroup()).isEqualTo("UNKNOWN");
        assertThat(result.priorityGroup()).isEqualTo("UNKNOWN");
        assertThat(result.score()).isNull();
        assertThat(result.lawRuleSetKey()).isNull();
        assertThat(result.noticeRuleSetKey()).isNull();
        verifyNoInteractions(rules, evaluator);
    }

    @Test
    void skipsEvaluationWhenNoticeDoesNotExist() {
        var service = new EligibilityService(drafts, announcements, rules, evaluator);
        var missingNotice = ApiException.resourceNotFound();
        when(drafts.requireActiveAnswers("test-token")).thenReturn(mock(GuestAnswers.class));
        when(announcements.requireEligibilitySource(999999, 2050, null)).thenThrow(missingNotice);

        assertThatThrownBy(() -> service.analyze(999999, 2050, null, "test-token")).isSameAs(missingNotice);
        verifyNoInteractions(rules, evaluator);
    }
}
