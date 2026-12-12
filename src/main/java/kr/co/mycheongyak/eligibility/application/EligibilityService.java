package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 자격 분석의 처리 순서를 맡습니다. 담당: 박상민(자격 분석).
 *
 * <p>다른 도메인은 그 도메인의 Service만 부릅니다(Repository 직접 사용 금지, {@code ArchitectureTest}).
 * 결과는 저장하지 않고 요청 때마다 계산합니다.
 */
@Service
public class EligibilityService {
    private final GuestDraftService drafts;
    private final AnnouncementQueryService announcements;
    private final RuleSetCatalog rules;
    private final EligibilityEvaluator evaluator;

    public EligibilityService(GuestDraftService drafts, AnnouncementQueryService announcements,
                              RuleSetCatalog rules, EligibilityEvaluator evaluator) {
        this.drafts = drafts;
        this.announcements = announcements;
        this.rules = rules;
        this.evaluator = evaluator;
    }

    /**
     * @param announcementId 공고 ID
     * @param supplyId 공급 ID
     * @param housingModelId 선택 주택형 ID(선택하지 않으면 null)
     * @param cookieToken 임시 입력 쿠키의 토큰(없으면 null). 로그에 남기지 않습니다
     * @return 조건별 분석 결과
     * @throws ApiException 초안이 없거나 만료됐거나 유효한 공고·공급·주택형 조합이 없으면 404
     */
    public EligibilityResult analyze(long announcementId, long supplyId, Long housingModelId, String cookieToken) {
        // 공고 조회 전에 활성 초안을 확인합니다(03 보안 요구사항 1절).
        var answers = drafts.requireActiveAnswers(cookieToken);
        var source = announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);

        if (!"ACTIVE".equals(source.sourceStatus())) {
            String reason = "CANCELED_CONFIRMED".equals(source.sourceStatus())
                    ? "NOTICE_CANCELED" : "MISSING_NOTICE_EVIDENCE";
            return result(source, new RuleSetCatalog.Selection(null, null),
                    new EligibilityEvaluator.Evaluation(List.of(), reason, "UNKNOWN"));
        }

        var selection = rules.select(source);
        return result(source, selection, evaluator.evaluate(source, answers, selection));
    }

    private static EligibilityResult result(EligibilitySource source, RuleSetCatalog.Selection selection,
                                            EligibilityEvaluator.Evaluation evaluation) {
        String housingModelId = source.model() == null ? null : Long.toString(source.model().id());
        return new EligibilityResult(Long.toString(source.announcementId()), Long.toString(source.supplyId()),
                housingModelId, List.of(), source.noticeDate(), source.officialUrl(), "NEEDS_REVIEW",
                evaluation.reason(), evaluation.checks(), source.revision(), selection.lawRuleSetKey(),
                selection.noticeRuleSetKey(), "UNKNOWN", evaluation.priorityGroup(), null);
    }
}
