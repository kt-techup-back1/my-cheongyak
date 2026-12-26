package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasis;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisApplicantRole;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CandidateBasisBasisStatus;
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

    /** 조건을 하나도 판정하지 않은 결과라 {@code checks}가 비어 있고 이 사유만 옵니다(#316 합의). */
    private static final String QUANTITY_UNCONFIRMED = "SUPPLY_QUANTITY_UNCONFIRMED";

    static NoticeAnalysis of(CandidateNotice notice, List<SupplyEligibilityResult> results) {
        var open = results.stream().filter(result -> !confirmed(result, "NOT_MET")).toList();
        var bases = open.stream().map(NoticeAnalysis::basis).distinct().toList();
        var items = confirmationItems(open.stream().filter(result -> !confirmed(result, "MET")).toList());
        var projected = results.stream()
                .anyMatch(result -> result.evaluationBasis() == EvaluationBasis.PROJECTED_FUTURE);
        var evaluationBasis = projected ? MatchItemEvaluationBasis.PROJECTED_FUTURE
                : results.stream().anyMatch(result -> result.evaluationBasis() == EvaluationBasis.CONFIRMED)
                        ? MatchItemEvaluationBasis.CONFIRMED : null;
        if (open.stream().anyMatch(result -> confirmed(result, "MET"))) {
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
        if (projected) {
            // 수량 미확인처럼 조건을 판정하지 않은 결과에는 이 원인이 없습니다.
            causes.add(DeferralCause.FUTURE_REFERENCE_DATE);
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
    private static MatchItemAnalysisState deferredState(List<SupplyEligibilityResult> open, boolean incomplete) {
        var supported = open.stream()
                .filter(result -> !result.deferralCauses().contains(DeferralCause.UNSUPPORTED_SUPPLY)).toList();
        if (supported.stream().anyMatch(result -> result.deferralCauses().contains(DeferralCause.USER_INPUT_MISSING))) {
            return MatchItemAnalysisState.USER_INPUT_NEEDED;
        }
        return supported.isEmpty() && !incomplete
                ? MatchItemAnalysisState.UNSUPPORTED : MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED;
    }

    /** 공급이 없거나 일부 공급·주택형의 결과가 빠졌으면 전체를 미충족으로 확정할 수 없습니다. */
    private static boolean coversEveryRoute(CandidateNotice notice, List<SupplyEligibilityResult> results) {
        var sources = notice.eligibilitySources();
        return !results.isEmpty() && !sources.isEmpty() && sources.stream().allMatch(source -> results.stream()
                .anyMatch(result -> source.supplyId() == result.supplyId()
                        && Objects.equals(source.model() == null ? null : source.model().id(),
                                result.housingModelId())));
    }

    /** 공고일이 지난 확정 분석의 상태만 충족·미충족으로 인정합니다. */
    private static boolean confirmed(SupplyEligibilityResult result, String expected) {
        return result.evaluationBasis() == EvaluationBasis.CONFIRMED && expected.equals(result.status());
    }

    /**
     * 현재 상태로 추정한 충족은 상태를 바꾸지 않고 근거마다 추정 그룹을 남깁니다(06-1 기준 시점).
     * 순위·우선공급·접수 일정은 {@code SupplyEligibilityResult}에 없어 확인된 값처럼 채우지 않습니다.
     */
    private static CandidateBasis basis(SupplyEligibilityResult result) {
        var status = result.evaluationBasis() == EvaluationBasis.PROJECTED_FUTURE
                ? CandidateBasisBasisStatus.PROJECTED_FUTURE
                : confirmed(result, "MET") ? CandidateBasisBasisStatus.ELIGIBLE : CandidateBasisBasisStatus.NEEDS_REVIEW;
        return new CandidateBasis(CandidateBasisApplicantRole.valueOf(result.applicant().name()),
                Long.toString(result.supplyId()),
                result.housingModelId() == null ? null : Long.toString(result.housingModelId()), status, null, null,
                result.assumedCurrentStateGroups().stream()
                        .map(group -> CandidateBasisAssumedCurrentStateGroupItem.valueOf(group.name())).toList(),
                List.of());
    }

    /** 같은 공급의 같은 조건은 명의·주택형이 달라도 한 번만 안내합니다. */
    private static List<ConfirmationItem> confirmationItems(List<SupplyEligibilityResult> deferred) {
        var items = new LinkedHashMap<List<Object>, ConfirmationItem>();
        for (var result : deferred) {
            String supplyId = Long.toString(result.supplyId());
            if (QUANTITY_UNCONFIRMED.equals(result.reason())) {
                items.putIfAbsent(List.of(supplyId, QUANTITY_UNCONFIRMED), new ConfirmationItem(supplyId,
                        QUANTITY_UNCONFIRMED, ConfirmationItemAction.OFFICIAL_NOTICE,
                        "공급 수량을 확인할 수 없어 판정을 보류했습니다."));
            }
            for (var check : result.checks()) {
                if (NOT_REQUIRED_SCOPES.contains(check.scope())
                        || "MET".equals(check.status()) || "NOT_MET".equals(check.status())) {
                    continue;
                }
                var action = needsUserInput(check)
                        ? ConfirmationItemAction.USER_INPUT : ConfirmationItemAction.OFFICIAL_NOTICE;
                items.putIfAbsent(List.of(supplyId, check.conditionCode(), action),
                        new ConfirmationItem(supplyId, check.conditionCode(), action, check.reason()));
            }
        }
        return List.copyOf(items.values());
    }

    private static boolean needsUserInput(SupplyEligibilityResult.Check check) {
        return "NOT_ANSWERED".equals(check.status())
                || check.unknownCause() != null && USER_CAUSES.contains(check.unknownCause());
    }
}
