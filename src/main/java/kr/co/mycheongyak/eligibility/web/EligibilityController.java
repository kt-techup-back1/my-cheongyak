package kr.co.mycheongyak.eligibility.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ApiInput;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

@RestController
@Profile(ScaffoldingProfiles.DEVELOPMENT)
public class EligibilityController {
    /**
     * TODO [자격 1] 분석 요청을 GuestDraftService → AnnouncementQueryService 순서로 검증한다.
     * TODO [자격 2] 공고 상태·개정·검증된 규칙으로 조건별 Result를 조립한다.
     * GuidedFixtureContractTest의 fixtures/s03.json 기대값을 바탕으로 신규 EligibilityEvaluatorTest·EligibilityApiTest를 작성해 실제 평가기를 연결한다.
     */
    @PostMapping("/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility")
    public Result analyzeGuestEligibility(@PathVariable String announcementId, @PathVariable String supplyId,
                                          HttpServletRequest request) {
        ApiInput.queryKeys(request, Set.of("housingModelId"));
        String model = request.getParameter("housingModelId");
        var query = new Query(ApiInput.id(announcementId), ApiInput.id(supplyId),
                model == null ? null : ApiInput.id(model));
        return analyze(query);
    }

    private Result analyze(Query query) {
        throw ApiException.notImplemented();
    }

    public record Query(long announcementId, long supplyId, Long housingModelId) { }

    public record Result(String announcementId, String supplyId, String housingModelId,
                         List<String> receiptRouteScheduleIds, LocalDate referenceDate, String officialUrl,
                         String status, String reason, List<ConditionCheck> checks, long announcementRevision,
                         String lawRuleSetKey, String noticeRuleSetKey, String rankGroup, String priorityGroup,
                         Integer score) { }

    public record ConditionCheck(String conditionCode, String label, String scope, String status, String reason,
                                 String evidenceUrl, String unknownCause) { }
}
