package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisGroupType;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.application.EligibilitySummary.Outcome;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ApplyingWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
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
        assertThat(previous.include(confirmed(status))).isEqualTo(expected);
    }

    @Test
    void neverCountsProjectedSuccessAsConfirmed() {
        var result = mock(EligibilityResult.class);
        when(result.evaluationBasis()).thenReturn(EvaluationBasis.PROJECTED_FUTURE);
        when(result.status()).thenReturn("MET");

        assertThat(Outcome.NOT_MET.include(result)).isEqualTo(Outcome.NEEDS_REVIEW);
    }

    @ParameterizedTest(name = "{0} 기혼 회원의 본인 미충족과 배우자 검토 필요 집계")
    @CsvSource({"ALONE, 0, 1", "SPOUSE, 1, 0"})
    void includesSpouseCandidateOnlyWhenRequested(ApplyingWith applyingWith, int needsReview, int notMet) {
        // Given: 배우자 정보는 보존하되 본인은 미충족, 배우자 명의는 추가 입력이 필요한 공고 한 건이다.
        var date = LocalDate.of(2026, 11, 13);
        var clock = Clock.fixed(date.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC);
        var profile = mock(ProfileAnswersSnapshot.class);
        when(profile.maritalStatus()).thenReturn(MaritalStatus.MARRIED);
        when(profile.applyingWith()).thenReturn(applyingWith);
        when(profile.spouse()).thenReturn(mock(Spouse.class));
        var profiles = mock(ProfileAnswerReader.class);
        when(profiles.findMemberAnswers(42)).thenReturn(Optional.of(profile));
        var source = mock(EligibilitySource.class);
        when(source.model()).thenReturn(new EligibilitySource.Model(3101, null, 1, "CONFIRMED"));
        var candidate = spy(notice(1024, HousingType.PRIVATE_APT, RecruitmentType.MAIN));
        doReturn(List.of(source)).when(candidate).eligibilitySources();
        var announcements = mock(AnnouncementQueryService.class);
        when(announcements.findActiveCandidates(0, 100)).thenReturn(List.of(candidate));
        var rules = new RuleSetCatalog();
        var service = spy(new MemberEligibilityService(announcements, profiles, rules, new EligibilityEvaluator(rules), clock));
        var unanswered = new DisqualifiedWinPolicy.History(null, null);
        var answers = new DisqualifiedWinPolicy.Answers(unanswered, unanswered);
        doReturn(confirmed("NOT_MET")).when(service).evaluate(source, profile, ApplicantRole.SELF, date, answers);
        doReturn(confirmed("NEEDS_REVIEW")).when(service)
                .evaluate(source, profile, ApplicantRole.SPOUSE, date, answers);

        // When
        var counts = service.summarize(new AnalysisIdentity.Member(42));

        // Then: 단독 신청이면 배우자 명의 판정을 수행하지 않고 본인의 미충족을 유지한다.
        assertThat(counts.groups()).contains(new AnalysisGroup(AnalysisGroupType.MAIN, 1, 0, needsReview, notMet));
        verify(service).evaluate(source, profile, ApplicantRole.SELF, date, answers);
        verify(service, times(applyingWith == ApplyingWith.ALONE ? 0 : 1))
                .evaluate(source, profile, ApplicantRole.SPOUSE, date, answers);
    }

    private static EligibilityResult confirmed(String status) {
        var result = mock(EligibilityResult.class);
        when(result.evaluationBasis()).thenReturn(EvaluationBasis.CONFIRMED);
        when(result.status()).thenReturn(status);
        return result;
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
                housing, type, List.of(), List.of(), List.of(), List.of(), null);
    }
}
