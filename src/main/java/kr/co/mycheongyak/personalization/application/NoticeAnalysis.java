package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.personalization.application.NoticeEligibilityReader.Condition;
import kr.co.mycheongyak.personalization.application.NoticeEligibilityReader.RouteResult;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasis;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisBasisStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisPriorityGroup;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisRankGroup;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ConfirmationItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ConfirmationItemAction;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemAnalysisState;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemDeferralCauseItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemEligibilityStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemEvaluationBasis;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 명의·공급·주택형별 자격 결과를 공고 하나의 상태로 합칩니다(04 기능 정의서 3-0절, #195 상세 구현 기준).
 *
 * <p>자격을 새로 판정하지 않고 {@code eligibility}가 돌려준 결과만 셉니다. 공고를 제외하는 조건은
 * "모든 신청 경로가 확정 미충족" 하나이며, 결과가 빠진 경로가 있으면 제외하지 않습니다.
 */
record NoticeAnalysis(MatchItemAnalysisState state, MatchItemEvaluationBasis evaluationBasis,
                      List<MatchItemDeferralCauseItem> deferralCauses, List<CandidateBasis> candidateBases,
                      List<ConfirmationItem> confirmationItems) {
    /** 미충족이어도 신청할 수 있어 자격 확인 안내에서 뺍니다(06 청약 규칙). */
    private static final Set<String> NOT_REQUIRED_SCOPES = Set.of("REGIONAL_PRIORITY", "RANK", "SCORE");
    private static final Set<String> USER_CAUSES = Set.of("USER_UNSURE", "CHANGED_AFTER_REFERENCE_DATE");

    static NoticeAnalysis of(CandidateNotice notice, List<RouteResult> results) {
        var open = results.stream().filter(result -> !result.confirmed("NOT_MET")).toList();
        var bases = open.stream().map(NoticeAnalysis::basis).toList();
        var items = confirmationItems(open.stream().filter(result -> !result.confirmed("MET")).toList());
        var projected = results.stream()
                .anyMatch(result -> result.evaluationBasis() == EvaluationBasis.PROJECTED_FUTURE);
        var evaluationBasis = projected ? MatchItemEvaluationBasis.PROJECTED_FUTURE
                : results.stream().anyMatch(result -> result.evaluationBasis() == EvaluationBasis.CONFIRMED)
                        ? MatchItemEvaluationBasis.CONFIRMED : null;
        if (open.stream().anyMatch(result -> result.confirmed("MET"))) {
            return new NoticeAnalysis(MatchItemAnalysisState.ELIGIBLE, MatchItemEvaluationBasis.CONFIRMED,
                    List.of(), bases, items);
        }
        boolean incomplete = !coversEveryRoute(notice, results);
        if (open.isEmpty() && !incomplete) {
            return new NoticeAnalysis(MatchItemAnalysisState.INELIGIBLE, evaluationBasis, List.of(), bases, items);
        }
        var causes = EnumSet.noneOf(DeferralCause.class);
        open.forEach(result -> causes.addAll(result.deferralCauses()));
        if (incomplete) {
            causes.add(DeferralCause.NOTICE_DATA_MISSING);
        }
        return new NoticeAnalysis(deferredState(open, incomplete), evaluationBasis,
                causes.stream().map(cause -> MatchItemDeferralCauseItem.valueOf(cause.name())).toList(), bases, items);
    }

    MatchItemEligibilityStatus eligibilityStatus() {
        return switch (state) {
            case ELIGIBLE -> MatchItemEligibilityStatus.MET;
            case INELIGIBLE -> MatchItemEligibilityStatus.NOT_MET;
            case USER_INPUT_NEEDED, NOTICE_RULE_CHECK_NEEDED, UNSUPPORTED -> MatchItemEligibilityStatus.NEEDS_REVIEW;
        };
    }

    /** 미지원 공급은 답변을 더 받아도 분석할 수 없으므로, 분석 가능한 공급의 사유로 상태를 정합니다. */
    private static MatchItemAnalysisState deferredState(List<RouteResult> open, boolean incomplete) {
        var supported = open.stream()
                .filter(result -> !result.deferralCauses().contains(DeferralCause.UNSUPPORTED_SUPPLY)).toList();
        if (supported.stream().anyMatch(result -> result.deferralCauses().contains(DeferralCause.USER_INPUT_MISSING))) {
            return MatchItemAnalysisState.USER_INPUT_NEEDED;
        }
        return supported.isEmpty() && !incomplete
                ? MatchItemAnalysisState.UNSUPPORTED : MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED;
    }

    /** 공급이 없거나 일부 공급·주택형의 결과가 빠졌으면 전체를 미충족으로 확정할 수 없습니다. */
    private static boolean coversEveryRoute(CandidateNotice notice, List<RouteResult> results) {
        var sources = notice.eligibilitySources();
        return !results.isEmpty() && !sources.isEmpty() && sources.stream().allMatch(source -> results.stream()
                .anyMatch(result -> Long.toString(source.supplyId()).equals(result.supplyId())
                        && Objects.equals(source.model() == null ? null : Long.toString(source.model().id()),
                                result.housingModelId())));
    }

    private static CandidateBasis basis(RouteResult result) {
        var status = result.evaluationBasis() == EvaluationBasis.PROJECTED_FUTURE
                ? CandidateBasisBasisStatus.PROJECTED_FUTURE
                : result.confirmed("MET") ? CandidateBasisBasisStatus.ELIGIBLE : CandidateBasisBasisStatus.NEEDS_REVIEW;
        return new CandidateBasis(result.applicant(), result.supplyId(),
                result.housingModelId(), status, CandidateBasisRankGroup.valueOf(result.rankGroup()),
                CandidateBasisPriorityGroup.valueOf(result.priorityGroup()),
                result.assumedGroups().stream()
                        .map(group -> CandidateBasisAssumedCurrentStateGroupItem.valueOf(group.name())).toList(),
                result.receiptScheduleIds());
    }

    /** 같은 공급의 같은 조건은 명의·주택형이 달라도 한 번만 안내합니다. */
    private static List<ConfirmationItem> confirmationItems(List<RouteResult> deferred) {
        var items = new LinkedHashMap<List<Object>, ConfirmationItem>();
        for (var result : deferred) {
            for (var check : result.conditions()) {
                if (NOT_REQUIRED_SCOPES.contains(check.scope())
                        || "MET".equals(check.status()) || "NOT_MET".equals(check.status())) {
                    continue;
                }
                var action = needsUserInput(check)
                        ? ConfirmationItemAction.USER_INPUT : ConfirmationItemAction.OFFICIAL_NOTICE;
                items.putIfAbsent(List.of(result.supplyId(), check.code(), action),
                        new ConfirmationItem(result.supplyId(), check.code(), action, check.message()));
            }
        }
        return List.copyOf(items.values());
    }

    private static boolean needsUserInput(Condition check) {
        return "NOT_ANSWERED".equals(check.status())
                || check.unknownCause() != null && USER_CAUSES.contains(check.unknownCause());
    }
}
