package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ImprovementHint;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RecruitmentType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ApplyingWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.dependentRulesOn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnnouncementScoreMissingInputsTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 19);

    private enum Evidence { NOTICE_DATE, HOUSING_CLASSIFICATION, RECRUITMENT_TYPE }

    private enum Missing {
        NONE(),
        MARITAL_STATUS("POINT-HOME", "POINT-DEP", "POINT-ACCOUNT"),
        MARRIED_ON("POINT-HOME", "POINT-DEP", "POINT-ACCOUNT"),
        SPOUSE_OWNS_HOME("POINT-HOME"),
        SPOUSE_ACCOUNT("POINT-ACCOUNT"),
        HOUSEHOLD_HOME_COUNT("POINT-HOME"),
        CHILD_OWNS_HOME("POINT-HOME", "POINT-DEP"),
        CHILD_JOINED_ON("POINT-DEP"),
        CHILD_RESIDING_TOGETHER("POINT-DEP"),
        ACCOUNT_TYPE("POINT-ACCOUNT"),
        ACCOUNT_USED_FOR_WINNING("POINT-ACCOUNT");

        private final List<String> codes;

        Missing(String... codes) {
            this.codes = List.of(codes);
        }
    }

    private static Stream<Arguments> cases() {
        return Arrays.stream(Evidence.values()).flatMap(evidence ->
                Arrays.stream(Missing.values()).map(input -> Arguments.of(evidence, input)));
    }

    @ParameterizedTest(name = "공고 근거 미확인 {0}, 사용자 입력 누락 {1}")
    @MethodSource("cases")
    void reportsOnlyMissingInputsAlongsideNoticeEvidence(Evidence evidence, Missing input) {
        // Given: 기준일이 확정된 경우의 가점 항목별 누락 사유를 먼저 확인한다.
        var profile = profile(input);
        var source = notice(evidence);
        assertThat(ProfileScoreCalculator.calculate(profile, DATE, false, dependentRulesOn(DATE)).missingItemCodes())
                .containsExactlyInAnyOrderElementsOf(input.codes);

        // When
        var result = AnnouncementScore.calculate(source, profile, mock(EligibilityResult.class), "FIRST",
                new AnnouncementScore.Requirements(null, null, null, false, dependentRulesOn(source.noticeDate())));

        // Then: 점수는 추정하지 않고 공고 확인 안내와 필요한 사용자 입력만 함께 제공한다.
        assertThat(result.status()).isEqualTo(ScoreResultStatus.NEEDS_REVIEW);
        assertThat(result.scoreCompleteness()).isEqualTo(ScoreResultScoreCompleteness.UNKNOWN);
        assertThat(result.totalPoints()).isNull();
        assertThat(result.partialConfirmedPoints()).isNull();
        var hints = new ArrayList<>(input.codes);
        hints.add("MISSING_NOTICE_EVIDENCE");
        assertThat(result.improvementHints()).extracting(ImprovementHint::conditionCode)
                .containsExactlyInAnyOrderElementsOf(hints);
        assertThat(result.missingItemCodes()).containsExactlyInAnyOrderElementsOf(input.codes);
    }

    private static EligibilitySource notice(Evidence evidence) {
        var source = mock(EligibilitySource.class);
        when(source.sourceStatus()).thenReturn("ACTIVE");
        when(source.housingType()).thenReturn(HousingType.PRIVATE_APT);
        when(source.supplyType()).thenReturn("GENERAL");
        when(source.noticeDate()).thenReturn(evidence == Evidence.NOTICE_DATE ? null : DATE);
        when(source.housingClassification()).thenReturn(evidence == Evidence.HOUSING_CLASSIFICATION ? "UNKNOWN" : "PRIVATE");
        var type = evidence == Evidence.RECRUITMENT_TYPE ? RecruitmentType.UNKNOWN : RecruitmentType.MAIN;
        when(source.recruitment()).thenReturn(new EligibilitySource.Recruitment(type, null));
        return source;
    }

    private static ProfileAnswersSnapshot profile(Missing input) {
        var applicant = new Applicant(DATE.minusYears(45), true, false, false, null, false,
                3, 1, true, input == Missing.HOUSEHOLD_HOME_COUNT ? null : (short) 0, true, null,
                (short) 0, false, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null);
        var spouseFacts = new SpouseFacts(input == Missing.MARRIED_ON ? null : DATE.minusYears(13),
                true, input == Missing.SPOUSE_OWNS_HOME ? null : false, false, null,
                false, null, DATE.minusYears(43), false, null, null, null);
        var spouse = new Spouse(spouseFacts, null, input == Missing.SPOUSE_ACCOUNT ? null : account(Missing.NONE));
        var child = new HouseholdMember("child", new HouseholdFacts(Relationship.LINEAL_DESCENDANT,
                DATE.minusYears(11), input == Missing.CHILD_OWNS_HOME ? null : false,
                input == Missing.CHILD_JOINED_ON ? null : DATE.minusYears(11), false, null,
                true, RegisteredWith.BOTH, input == Missing.CHILD_RESIDING_TOGETHER ? null : true,
                true, OverseasStay.NO, null, false, null));
        var dates = new ConfirmationDates(DATE, DATE, DATE, null, DATE, null, null);
        return new ProfileAnswersSnapshot(ApplyingWith.ALONE, input == Missing.MARITAL_STATUS ? null : MaritalStatus.MARRIED,
                applicant, dates, null, account(input), spouse, List.of(child), List.of(), List.of());
    }

    private static Subscription account(Missing input) {
        var type = input == Missing.ACCOUNT_TYPE ? null : AccountType.HOUSING_SUBSCRIPTION_SAVINGS;
        return new Subscription(true, type, DATE.minusYears(5), null, DATE.minusYears(5),
                null, null, null, input == Missing.ACCOUNT_USED_FOR_WINNING ? null : false);
    }
}
