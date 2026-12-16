package kr.co.mycheongyak.eligibility.application;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/** MVP OpenAPI에 정의된 요청·응답 계약입니다. */
public final class EligibilityMvpContract {
    private EligibilityMvpContract() {
    }

    public record AnalysisCounts(
            List<AnalysisGroup> groups) {
    }

    public record AnalysisGroup(
            AnalysisGroupType type,
            Integer total,
            Integer met,
            Integer needsReview,
            Integer notMet) {
    }

    public enum AnalysisGroupType {
        MAIN,
        REMAINING,
        RENTAL
    }

    public record ScoreResult(
            ScoreResultStatus status,
            String notApplicableReason,
            String rank,
            Integer totalPoints,
            List<ScoreResultAssumedCurrentStateGroupItem> assumedCurrentStateGroups,
            ScoreResultScoreCompleteness scoreCompleteness,
            Integer partialConfirmedPoints,
            List<String> missingItemCodes,
            List<ImprovementHint> improvementHints,
            List<ScoreItem> items,
            String ruleVersion,
            LocalDate referenceDate,
            URI officialUrl) {
    }

    /** 공고와 무관하게 프로필만으로 산정한 기본 가점입니다. 공고별 {@link ScoreResult}와 구분합니다. */
    public record ProfileScore(
            ScoreResultStatus status,
            Integer totalPoints,
            List<ScoreResultAssumedCurrentStateGroupItem> assumedCurrentStateGroups,
            ScoreResultScoreCompleteness scoreCompleteness,
            Integer partialConfirmedPoints,
            List<String> missingItemCodes,
            List<ScoreItem> items,
            String ruleVersion,
            LocalDate referenceDate) {
    }

    public enum ScoreResultStatus {
        AVAILABLE,
        NEEDS_REVIEW,
        NOT_APPLICABLE
    }

    public enum ScoreResultAssumedCurrentStateGroupItem {
        HOUSEHOLD,
        HOUSING,
        SUBSCRIPTION
    }

    public enum ScoreResultScoreCompleteness {
        CONFIRMED,
        PARTIAL,
        UNKNOWN
    }

    public record ImprovementHint(
            String conditionCode,
            String currentValue,
            String targetValue,
            LocalDate estimatedEligibleOn,
            String summary,
            URI evidenceUrl) {
    }

    public record ScoreItem(
            String name,
            Integer points,
            String reason) {
    }
}
