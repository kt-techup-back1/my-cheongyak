package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;

import java.util.EnumMap;
import java.util.List;

/** MVP 기능 정의서 3-0절에 따라 명의·공급·주택형 판정을 종합한 공고만 한 번씩 센다. */
final class EligibilitySummary {
    enum Outcome {
        MET, NEEDS_REVIEW, NOT_MET;

        // 확정 충족이 하나라도 있으면 우선하고, 모든 판정이 확정 미충족일 때만 제외한다.
        Outcome include(EligibilityResult result) {
            if (this == MET) {
                return MET;
            }
            if (result.evaluationBasis() != EligibilityResult.EvaluationBasis.CONFIRMED) {
                return NEEDS_REVIEW;
            }
            return switch (result.status()) {
                case "MET" -> MET;
                case "NOT_MET" -> this;
                default -> NEEDS_REVIEW;
            };
        }
    }

    private final EnumMap<AnalysisGroupType, AnalysisGroup> groups = new EnumMap<>(AnalysisGroupType.class);

    EligibilitySummary() {
        for (var type : AnalysisGroupType.values()) {
            groups.put(type, new AnalysisGroup(type, 0, 0, 0, 0));
        }
    }

    void add(CandidateNotice notice, Outcome outcome) {
        var type = groupType(notice);
        if (type == null) {
            return;
        }
        var group = groups.get(type);
        groups.put(type, new AnalysisGroup(type, group.total() + 1,
                group.met() + (outcome == Outcome.MET ? 1 : 0),
                group.needsReview() + (outcome == Outcome.NEEDS_REVIEW ? 1 : 0),
                group.notMet() + (outcome == Outcome.NOT_MET ? 1 : 0)));
    }

    private static AnalysisGroupType groupType(CandidateNotice notice) {
        if (notice.recruitmentType() == RecruitmentType.REMAINING) {
            return AnalysisGroupType.REMAINING;
        }
        return switch (notice.housingType()) {
            case HAPPY_RENTAL, NATIONAL_RENTAL, PURCHASE_RENTAL, JEONSE_RENTAL -> AnalysisGroupType.RENTAL;
            default -> notice.recruitmentType() == RecruitmentType.MAIN ? AnalysisGroupType.MAIN : null;
        };
    }

    AnalysisCounts counts() {
        return new AnalysisCounts(List.copyOf(groups.values()));
    }
}
