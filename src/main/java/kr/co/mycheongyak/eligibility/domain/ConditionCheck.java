package kr.co.mycheongyak.eligibility.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 조건 하나의 판정입니다. 필드와 허용 값은 OpenAPI {@code FirstConditionCheck}, 조건 코드는 06 청약 규칙
 * "첫 통합 조건 코드와 사유"를 따릅니다. status가 UNKNOWN일 때만 unknownCause를 채웁니다.
 */
public record ConditionCheck(String conditionCode, String label, String scope, String status, String reason,
                             String evidenceUrl, String unknownCause,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean assumedCurrentState) {
    public ConditionCheck(String conditionCode, String label, String scope, String status, String reason,
                          String evidenceUrl, String unknownCause) {
        this(conditionCode, label, scope, status, reason, evidenceUrl, unknownCause, null);
    }
}
