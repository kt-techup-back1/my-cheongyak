package kr.co.mycheongyak.eligibility.application;

import java.time.LocalDate;
import java.util.List;

/** 공고별 집계 전에 다른 모듈에 전달하는 신청 명의·공급·주택형 한 조합의 판정이다. */
public record SupplyEligibilityResult(
        long supplyId,
        Long housingModelId,
        Applicant applicant,
        String status,
        String reason,
        LocalDate referenceDate,
        EligibilityResult.EvaluationBasis evaluationBasis,
        List<EligibilityResult.DeferralCause> deferralCauses,
        List<EligibilityResult.AssumedGroup> assumedCurrentStateGroups,
        List<Check> checks) {
    public enum Applicant { SELF, SPOUSE }

    public record Check(String conditionCode, String label, String scope, String status,
                        String reason, String unknownCause, Boolean assumedCurrentState) {
    }
}
