package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult.Applicant;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult.Check;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.FUTURE_REFERENCE_DATE;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.NOTICE_DATA_MISSING;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.RULE_UNVERIFIED;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.USER_INPUT_MISSING;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.met;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.notMet;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.notice;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.quantityUnconfirmed;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.result;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.review;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * 공급별 판정을 공고 하나의 상태로 합치는 규칙입니다(#195 상세 구현 기준, 04 기능 정의서 3-0절).
 * 실패하면 신청할 수 있는 공고가 목록에서 사라지거나, 보류가 충족으로 보일 수 있습니다.
 */
class NoticeAnalysisTest {
    /** 공급은 두 개(GENERAL, NEWLYWED)입니다. */
    static Stream<Arguments> mixedCases() {
        return Stream.of(
                arguments("충족 + 추가 확인", List.of(met(1, 0), review(1, 1, USER_INPUT_MISSING)),
                        MatchItemAnalysisState.ELIGIBLE, List.of()),
                arguments("충족 + 미충족", List.of(notMet(1, 0), met(1, 1)),
                        MatchItemAnalysisState.ELIGIBLE, List.of()),
                arguments("사용자 부족 + 규칙 미확인",
                        List.of(review(1, 0, USER_INPUT_MISSING), review(1, 1, RULE_UNVERIFIED)),
                        MatchItemAnalysisState.USER_INPUT_NEEDED, List.of(USER_INPUT_MISSING, RULE_UNVERIFIED)),
                arguments("미충족 + 미지원", List.of(notMet(1, 0), review(1, 1, UNSUPPORTED_SUPPLY)),
                        MatchItemAnalysisState.UNSUPPORTED, List.of(UNSUPPORTED_SUPPLY)),
                arguments("전체 미지원", List.of(review(1, 0, UNSUPPORTED_SUPPLY), review(1, 1, UNSUPPORTED_SUPPLY)),
                        MatchItemAnalysisState.UNSUPPORTED, List.of(UNSUPPORTED_SUPPLY)),
                arguments("미지원 + 규칙 미확인", List.of(review(1, 0, RULE_UNVERIFIED), review(1, 1, UNSUPPORTED_SUPPLY)),
                        MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED, List.of(RULE_UNVERIFIED, UNSUPPORTED_SUPPLY)),
                arguments("분석 결과 없음", List.of(),
                        MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED, List.of(NOTICE_DATA_MISSING)),
                arguments("미충족 + 분석 누락", List.of(notMet(1, 0)),
                        MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED, List.of(NOTICE_DATA_MISSING)),
                arguments("미충족 + 추가 확인", List.of(notMet(1, 0), review(1, 1, NOTICE_DATA_MISSING)),
                        MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED, List.of(NOTICE_DATA_MISSING)),
                arguments("전체 미충족", List.of(notMet(1, 0), notMet(1, 1)),
                        MatchItemAnalysisState.INELIGIBLE, List.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mixedCases")
    void mergesSupplyResultsIntoOneNoticeState(String name, List<SupplyEligibilityResult> results,
                                               MatchItemAnalysisState state, List<DeferralCause> causes) {
        var analysis = NoticeAnalysis.of(notice(1).supplies("GENERAL", "NEWLYWED").build(), results);

        assertThat(analysis.state()).isEqualTo(state);
        assertThat(analysis.deferralCauses()).extracting(Enum::name)
                .containsExactlyInAnyOrderElementsOf(causes.stream().map(Enum::name).toList());
        assertThat(analysis.eligibilityStatus()).isEqualTo(switch (state) {
            case ELIGIBLE -> MatchItemEligibilityStatus.MET;
            case INELIGIBLE -> MatchItemEligibilityStatus.NOT_MET;
            default -> MatchItemEligibilityStatus.NEEDS_REVIEW;
        });
    }

    @Test
    void oneApplicantLeftOpenKeepsTheNotice() {
        // Given: 본인 명의는 확정 미충족, 배우자 명의는 입력이 부족하다.
        var results = List.of(notMet(1, 0), result(1, 0, Applicant.SPOUSE, "NEEDS_REVIEW",
                EvaluationBasis.CONFIRMED, List.of(USER_INPUT_MISSING), List.of()));

        var analysis = NoticeAnalysis.of(notice(1).build(), results);

        // Then: 제외하지 않고 배우자 근거만 남긴다.
        assertThat(analysis.state()).isEqualTo(MatchItemAnalysisState.USER_INPUT_NEEDED);
        assertThat(analysis.candidateBases()).extracting(CandidateBasis::applicantRole)
                .containsExactly(CandidateBasisApplicantRole.SPOUSE);
    }

    @Test
    void futureReferenceDateIsNeverConfirmedOrExcluded() {
        // Given: 공고일이 오지 않아 충족·미충족 어느 쪽도 확정할 수 없다. status가 확정값으로 와도 기준일이 우선한다.
        for (String status : List.of("MET", "NOT_MET", "NEEDS_REVIEW")) {
            var analysis = NoticeAnalysis.of(notice(1).build(), List.of(result(1, 0, Applicant.SELF, status,
                    EvaluationBasis.PROJECTED_FUTURE, List.of(FUTURE_REFERENCE_DATE), List.of())));

            assertThat(analysis.state()).isEqualTo(MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED);
            assertThat(analysis.evaluationBasis()).isEqualTo(MatchItemEvaluationBasis.PROJECTED_FUTURE);
            assertThat(analysis.deferralCauses()).containsExactly(MatchItemDeferralCauseItem.FUTURE_REFERENCE_DATE);
            assertThat(analysis.candidateBases()).singleElement().satisfies(basis -> {
                assertThat(basis.basisStatus()).isEqualTo(CandidateBasisBasisStatus.PROJECTED_FUTURE);
                assertThat(basis.assumedCurrentStateGroups())
                        .containsExactly(CandidateBasisAssumedCurrentStateGroupItem.HOUSING);
            });
        }
    }

    @Test
    void candidateBasesKeepEveryOpenRouteWithItsOwnEvidence() {
        var analysis = NoticeAnalysis.of(notice(1).supplies("GENERAL", "NEWLYWED", "NEWBORN").build(),
                List.of(met(1, 0), review(1, 1, USER_INPUT_MISSING), notMet(1, 2)));

        assertThat(analysis.candidateBases()).containsExactly(
                new CandidateBasis(CandidateBasisApplicantRole.SELF, "10", "10", CandidateBasisBasisStatus.ELIGIBLE,
                        null, null, List.of(CandidateBasisAssumedCurrentStateGroupItem.HOUSING), List.of()),
                new CandidateBasis(CandidateBasisApplicantRole.SELF, "11", "11", CandidateBasisBasisStatus.NEEDS_REVIEW,
                        null, null, List.of(CandidateBasisAssumedCurrentStateGroupItem.HOUSING), List.of()));
    }

    @Test
    void confirmationItemsSeparateUserAnswersFromOfficialNotice() {
        // Given: 답변 누락, 공고 근거 누락, 신청 자격과 무관한 순위 조건이 섞여 있고 두 명의에서 같은 조건이 반복된다.
        var checks = List.of(check("MINIMUM_ADULT_AGE", "APPLICATION", "MET", null),
                check("HOUSEHOLD_HOMELESS", "APPLICATION", "NOT_ANSWERED", null),
                check("APPLICATION_RESIDENCE", "APPLICATION", "UNKNOWN", "SOURCE_MISSING"),
                check("REWINNING_RESTRICTION", "APPLICATION", "UNKNOWN", "USER_UNSURE"),
                check("HOUSEHOLDER", "RANK", "NOT_ANSWERED", null));
        var results = Stream.of(Applicant.SELF, Applicant.SPOUSE).map(role -> result(1, 0, role,
                "NEEDS_REVIEW", EvaluationBasis.CONFIRMED, List.of(USER_INPUT_MISSING), checks)).toList();

        var analysis = NoticeAnalysis.of(notice(1).build(), results);

        assertThat(analysis.confirmationItems()).containsExactly(
                new ConfirmationItem("10", "HOUSEHOLD_HOMELESS", ConfirmationItemAction.USER_INPUT, "안내"),
                new ConfirmationItem("10", "APPLICATION_RESIDENCE", ConfirmationItemAction.OFFICIAL_NOTICE, "안내"),
                new ConfirmationItem("10", "REWINNING_RESTRICTION", ConfirmationItemAction.USER_INPUT, "안내"));
    }

    @Test
    void unconfirmedQuantityIsDeferredWithItsOwnGuidance() {
        // Given: 한 공급은 확정 미충족, 다른 공급은 수량을 확인하지 못해 조건을 판정하지 않았다.
        var analysis = NoticeAnalysis.of(notice(1).supplies("GENERAL", "NEWLYWED").build(),
                List.of(notMet(1, 0), quantityUnconfirmed(1, 1, EvaluationBasis.CONFIRMED)));

        // Then: 제외하지 않고, 조건 목록이 비어 있어도 보류 이유를 안내한다.
        assertThat(analysis.state()).isEqualTo(MatchItemAnalysisState.NOTICE_RULE_CHECK_NEEDED);
        assertThat(analysis.deferralCauses()).containsExactly(MatchItemDeferralCauseItem.NOTICE_DATA_MISSING);
        assertThat(analysis.candidateBases()).singleElement().satisfies(basis ->
                assertThat(basis.basisStatus()).isEqualTo(CandidateBasisBasisStatus.NEEDS_REVIEW));
        assertThat(analysis.confirmationItems()).containsExactly(new ConfirmationItem("11",
                "SUPPLY_QUANTITY_UNCONFIRMED", ConfirmationItemAction.OFFICIAL_NOTICE,
                "공급 수량을 확인할 수 없어 판정을 보류했습니다."));
    }

    @Test
    void unconfirmedQuantityOfFutureNoticeKeepsBothCauses() {
        var analysis = NoticeAnalysis.of(notice(1).build(),
                List.of(quantityUnconfirmed(1, 0, EvaluationBasis.PROJECTED_FUTURE)));

        assertThat(analysis.evaluationBasis()).isEqualTo(MatchItemEvaluationBasis.PROJECTED_FUTURE);
        assertThat(analysis.deferralCauses()).containsExactlyInAnyOrder(
                MatchItemDeferralCauseItem.NOTICE_DATA_MISSING, MatchItemDeferralCauseItem.FUTURE_REFERENCE_DATE);
    }

    private static Check check(String code, String scope, String status, String cause) {
        return new Check(code, code, scope, status, "안내", cause, null);
    }
}
