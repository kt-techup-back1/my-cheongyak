package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisApplicantRole;

import java.util.List;
import java.util.Map;

/**
 * 추천에 필요한 자격 결과를 공고 여러 건 단위로 읽는 자리입니다.
 *
 * <p>공고마다 조회하지 않도록 이미 읽은 공고를 한 번에 넘깁니다. 판정은 {@code eligibility}가 맡고
 * 여기서는 결과만 받습니다. 결과가 없는 공고는 미충족이 아니라 확인 필요로 처리됩니다.
 */
interface NoticeEligibilityReader {
    // TODO(김한욱, #195): #316의 공고 단위 자격 결과 조회가 병합되면 연결합니다.
    /** @return 공고 ID별 신청 경로 결과. 공고마다 신청 명의·공급·주택형 조합당 하나입니다 */
    Map<Long, List<RouteResult>> read(AnalysisIdentity identity, List<CandidateNotice> notices);

    /** 신청 명의·공급·주택형 하나의 자격 결과입니다. {@code status}는 MET·NEEDS_REVIEW·NOT_MET입니다. */
    record RouteResult(CandidateBasisApplicantRole applicant, String supplyId, String housingModelId, String status,
                       EvaluationBasis evaluationBasis, List<DeferralCause> deferralCauses,
                       List<AssumedGroup> assumedGroups, String rankGroup, String priorityGroup,
                       List<String> receiptScheduleIds, List<Condition> conditions) {
        boolean confirmed(String expected) {
            return evaluationBasis == EvaluationBasis.CONFIRMED && expected.equals(status);
        }
    }

    record Condition(String code, String scope, String status, String unknownCause, String message) {
    }
}
