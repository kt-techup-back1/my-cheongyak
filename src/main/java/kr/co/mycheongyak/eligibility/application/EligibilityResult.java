package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ConditionCheck;

import java.time.LocalDate;
import java.util.List;

/**
 * 분석 응답. 필드 이름과 의미는 OpenAPI {@code FirstEligibilityResult}와 1:1로 맞춥니다.
 * 1차 통합 계약에서 status는 NEEDS_REVIEW, score는 null, rankGroup은 UNKNOWN, receiptRouteScheduleIds는 빈 배열입니다.
 * 0점과 "계산 안 함"은 다른 뜻이라 score를 0으로 채우지 않습니다.
 */
public record EligibilityResult(String announcementId, String supplyId, String housingModelId,
                                List<String> receiptRouteScheduleIds, LocalDate referenceDate, String officialUrl,
                                String status, String reason, List<ConditionCheck> checks, long announcementRevision,
                                String lawRuleSetKey, String noticeRuleSetKey, String rankGroup, String priorityGroup,
                                Integer score) { }
