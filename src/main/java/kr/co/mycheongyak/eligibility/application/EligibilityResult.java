package kr.co.mycheongyak.eligibility.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;

import java.time.LocalDate;
import java.util.List;

/**
 * 분석 응답. 필드 이름과 의미는 OpenAPI {@code EligibilityResult}와 1:1로 맞추며 회원·비회원이 함께 씁니다.
 * 문래 일반공급의 순위는 신청 자격과 별도로 계산하며, 미확인 순위는 UNKNOWN입니다.
 * 0점과 "계산 안 함"은 다른 뜻이라 score를 0으로 채우지 않습니다.
 */
public record EligibilityResult(String announcementId, String supplyId, String housingModelId,
                                List<String> receiptRouteScheduleIds, LocalDate referenceDate, String officialUrl,
                                String status, String reason, List<ConditionCheck> checks, long announcementRevision,
                                String lawRuleSetKey, String noticeRuleSetKey, String rankGroup, String priorityGroup,
                                Integer score,
                                @JsonInclude(JsonInclude.Include.NON_NULL) EvaluationBasis evaluationBasis,
                                @JsonInclude(JsonInclude.Include.NON_NULL) List<DeferralCause> deferralCauses,
                                @JsonInclude(JsonInclude.Include.NON_NULL) List<AssumedGroup> assumedCurrentStateGroups,
                                @JsonInclude(JsonInclude.Include.NON_NULL) ApplicantRole applicant) {
    public EligibilityResult(String announcementId, String supplyId, String housingModelId,
                             List<String> receiptRouteScheduleIds, LocalDate referenceDate, String officialUrl,
                             String status, String reason, List<ConditionCheck> checks, long announcementRevision,
                             String lawRuleSetKey, String noticeRuleSetKey, String rankGroup, String priorityGroup,
                             Integer score) {
        this(announcementId, supplyId, housingModelId, receiptRouteScheduleIds, referenceDate, officialUrl, status,
                reason, checks, announcementRevision, lawRuleSetKey, noticeRuleSetKey, rankGroup, priorityGroup,
                score, null, null, null, null);
    }

    public enum EvaluationBasis { CONFIRMED, PROJECTED_FUTURE }

    public enum DeferralCause {
        USER_INPUT_MISSING, NOTICE_DATA_MISSING, RULE_UNVERIFIED, UNSUPPORTED_SUPPLY, FUTURE_REFERENCE_DATE
    }

    public enum AssumedGroup { HOUSEHOLD, HOUSING, SUBSCRIPTION }
}
