package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.application.EligibilitySummary.Outcome;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EligibilitySummaryTest {
    @ParameterizedTest
    @CsvSource({
            "NOT_MET, NOT_MET, NOT_MET",
            "NOT_MET, NEEDS_REVIEW, NEEDS_REVIEW",
            "NEEDS_REVIEW, NOT_MET, NEEDS_REVIEW",
            "NEEDS_REVIEW, MET, MET",
            "MET, NEEDS_REVIEW, MET",
            "NOT_MET, MET, MET"
    })
    void combinesResultsWithinOneNotice(Outcome previous, String status, Outcome expected) {
        var result = mock(EligibilityResult.class);
        when(result.evaluationBasis()).thenReturn(EvaluationBasis.CONFIRMED);
        when(result.status()).thenReturn(status);

        assertThat(previous.include(result)).isEqualTo(expected);
    }

    @Test
    void neverCountsProjectedSuccessAsConfirmed() {
        var result = mock(EligibilityResult.class);
        when(result.evaluationBasis()).thenReturn(EvaluationBasis.PROJECTED_FUTURE);
        when(result.status()).thenReturn("MET");

        assertThat(Outcome.NOT_MET.include(result)).isEqualTo(Outcome.NEEDS_REVIEW);
    }

    @Test
    void countsAllBatchesAndKeepsMissingSuppliesUnderReview() {
        var announcements = mock(AnnouncementQueryService.class);
        var profiles = mock(ProfileAnswerReader.class);
        var rules = new RuleSetCatalog();
        var service = new MemberEligibilityService(announcements, profiles, rules,
                new EligibilityEvaluator(rules), Clock.systemUTC());
        var first = LongStream.rangeClosed(1, 100)
                .mapToObj(id -> notice(id, HousingType.PRIVATE_APT, RecruitmentType.MAIN)).toList();
        when(announcements.findActiveCandidates(0, 100)).thenReturn(first);
        when(announcements.findActiveCandidates(100, 100)).thenReturn(List.of(
                notice(101, HousingType.PRIVATE_APT, RecruitmentType.REMAINING),
                notice(102, HousingType.HAPPY_RENTAL, RecruitmentType.MAIN)));

        var counts = service.summarize(new AnalysisIdentity.Member(42));

        verify(profiles).findMemberAnswers(42);
        assertThat(counts.groups()).containsExactlyInAnyOrder(
                new AnalysisGroup(AnalysisGroupType.MAIN, 100, 0, 100, 0),
                new AnalysisGroup(AnalysisGroupType.REMAINING, 1, 0, 1, 0),
                new AnalysisGroup(AnalysisGroupType.RENTAL, 1, 0, 1, 0));
    }

    private static CandidateNotice notice(long id, HousingType housing, RecruitmentType type) {
        return new CandidateNotice(id, 1, null, "SEOUL", LocalDate.of(2026, 11, 13), "test", null,
                "ACTIVE", "PRIVATE", List.of("11"), type == RecruitmentType.REMAINING ? "UNKNOWN" : null,
                housing, type, List.of(), List.of(), List.of(), List.of());
    }
}
