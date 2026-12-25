package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 자격 분석 서비스의 처리 순서를 확인하는 단위 테스트입니다(담당: 박상민). 초안·공고 서비스는 Mock입니다.
 * <p>판정을 맡는 MemberEligibilityService는 실제 객체이고, 그 의존성은 {@code @Mock}입니다.
 * MockitoExtension은 안 쓰는 stub이 있으면 실패하므로 그 시나리오에서 호출되는 것만 설정합니다.
 */
@ExtendWith(MockitoExtension.class)
class EligibilityServiceTest {
    @Mock
    GuestDraftService drafts;

    @Mock
    AnnouncementQueryService announcements;

    @Mock
    ProfileAnswerReader profiles;

    @Mock
    RuleSetCatalog rules;

    @Mock
    EligibilityEvaluator evaluator;

    private EligibilityService service() {
        return new EligibilityService(drafts, new MemberEligibilityService(announcements, profiles, rules, evaluator,
                Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC)));
    }

    /** 입력한 초안이 없으면 공고 조회·판정을 시작하지 않는지 확인합니다. */
    @Test
    void skipsNoticeWhenDraftIsMissing() {
        var service = service();
        var missingDraft = ApiException.guestDraftNotFound();
        when(drafts.requireActiveAnswers(null)).thenThrow(missingDraft);

        assertThatThrownBy(() -> service.analyze(1024, 2050, 3101L, ApplicantRole.SELF, null)).isSameAs(missingDraft);

        verify(drafts).requireActiveAnswers(null);
        verifyNoInteractions(announcements, rules, evaluator);
    }

    /** 초안을 먼저 확인한 뒤에 "다른 공고의 공급·주택형" 오류를 주는지 확인합니다. */
    @ParameterizedTest
    @CsvSource({"2059,", "2050, 3109"})
    void checksDraftBeforeRejectingSupplyOrHousingModelOutsideTheNotice(long supplyId, Long housingModelId) {
        var service = service();
        var resourceNotFound = ApiException.resourceNotFound();
        String cookieToken = "test-token";
        when(drafts.requireActiveAnswers(cookieToken)).thenReturn(mock(GuestAnswers.class));
        when(announcements.requireEligibilitySource(1024, supplyId, housingModelId)).thenThrow(resourceNotFound);

        assertThatThrownBy(() -> service.analyze(1024, supplyId, housingModelId, ApplicantRole.SELF, cookieToken))
                .isSameAs(resourceNotFound);

        var order = inOrder(drafts, announcements);
        order.verify(drafts).requireActiveAnswers(cookieToken);
        order.verify(announcements).requireEligibilitySource(1024, supplyId, housingModelId);
        verifyNoInteractions(rules, evaluator);
    }

    /** 취소됐거나 원천에서 확인 안 되는 공고는 판정하지 않고 "확인 필요"와 그 사유만 주는지 확인합니다. */
    @ParameterizedTest
    @CsvSource({"CANCELED_CONFIRMED, NOTICE_CANCELED", "MISSING_UNCONFIRMED, MISSING_NOTICE_EVIDENCE"})
    void skipsEvaluationForCanceledOrUnconfirmedNotice(String sourceStatus, String expectedReason) {
        var service = service();
        var source = new EligibilitySource(1024, 7, null, null, null, "SEOUL", sourceStatus,
                "PRIVATE", null, 2050, "GENERAL", null, List.of(),
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.MAIN, null), HousingType.PRIVATE_APT);
        when(drafts.requireActiveAnswers("test-token")).thenReturn(mock(GuestAnswers.class));
        when(announcements.requireEligibilitySource(1024, 2050, null)).thenReturn(source);

        var result = service.analyze(1024, 2050, null, ApplicantRole.SELF, "test-token");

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

    /** 없는 공고면 판정을 시작하지 않고 그대로 404를 주는지 확인합니다. */
    @Test
    void skipsEvaluationWhenNoticeDoesNotExist() {
        var service = service();
        var missingNotice = ApiException.resourceNotFound();
        when(drafts.requireActiveAnswers("test-token")).thenReturn(mock(GuestAnswers.class));
        when(announcements.requireEligibilitySource(999999, 2050, null)).thenThrow(missingNotice);

        assertThatThrownBy(() -> service.analyze(999999, 2050, null, ApplicantRole.SELF, "test-token")).isSameAs(missingNotice);
        verifyNoInteractions(rules, evaluator);
    }
}
