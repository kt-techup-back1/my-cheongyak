package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.DisqualifiedWinPolicy.History;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Spouse;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DisqualifiedWinPolicyTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 11, 13);
    private final DisqualifiedWinPolicy policy = new DisqualifiedWinPolicy(NOTICE, "notice");

    @Test
    void mapsUnansweredCancellationFieldsForBothRoles() {
        var self = mock(Applicant.class);
        when(self.hasDisqualifiedWinCancellation()).thenReturn(null);
        var spouse = new SpouseFacts(NOTICE.minusYears(3), true, false, false, null, false,
                null, NOTICE.minusYears(35), false, true, null, null);

        var answers = answersFrom(self, new Spouse(spouse, null, null));

        assertThat(answers.self()).isEqualTo(new History(null, null));
        assertThat(answers.spouse()).isEqualTo(new History(null, null));
    }

    @Test
    void mapsMissingApplicantToUnansweredHistory() {
        assertThat(answersFrom(null, null).self()).isEqualTo(new History(null, null));
    }

    @Test
    void mapsMissingSpouseToUnansweredHistory() {
        assertThat(answersFrom(null, null).spouse()).isEqualTo(new History(null, null));
    }

    @Test
    void mapsMissingSpouseFactsToUnansweredHistory() {
        var answers = answersFrom(null, new Spouse(null, null, null));
        assertThat(answers.spouse()).isEqualTo(new History(null, null));
    }

    private static DisqualifiedWinPolicy.Answers answersFrom(Applicant self, Spouse spouse) {
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, self, null, null, null, spouse,
                List.of(), List.of(), List.of());
        return DisqualifiedWinPolicy.Answers.from(profile);
    }

    @ParameterizedTest
    @CsvSource({
            "false,           , 2026-11-13, MET,",
            "true,  2025-11-14, 2026-11-13, NOT_MET,",
            "true,  2025-11-12, 2026-11-13, MET,",
            "true,  2025-11-13, 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "true,            , 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "false, 2026-03-10, 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "true,  2026-11-14, 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "true,  2026-03-10, 2026-11-14, UNKNOWN, RULE_NOT_VERIFIED",
            "false,           , 2026-11-12, MET,",
            "false,           , 2026-11-14, MET,",
            "false,           ,           , MET,",
            "false, 2026-03-10,           , UNKNOWN, RULE_NOT_VERIFIED",
            "true,  2026-03-10,           , UNKNOWN, RULE_NOT_VERIFIED",
            "     , 2026-03-10, 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "     ,           , 2026-11-13, NOT_ANSWERED,"
    })
    void historicalAnswersRespectNoticeDate(Boolean canceled, LocalDate won, LocalDate confirmed,
                                           String status, String cause) {
        var result = policy.evaluate(ApplicantRole.SELF, new History(canceled, won), null, confirmed);
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.unknownCause()).isEqualTo(cause);
        assertThat(result.conditionCode()).isEqualTo("DISQUALIFIED_WIN");
        assertThat(result.scope()).isEqualTo("APPLICATION");
        if (Boolean.FALSE.equals(canceled) && won == null) {
            assertThat(result.assumedCurrentState()).isEqualTo(!NOTICE.equals(confirmed));
        } else {
            assertThat(result.assumedCurrentState()).isNotEqualTo(true);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "2026-11-12,           , 2026-11-12, true",
            "2026-11-13,           , 2026-11-13, false",
            "2026-11-14,           , 2026-11-14, true",
            "          ,           ,           , true",
            "2026-11-13, 2026-11-14, 2026-11-14, true",
            "2026-11-12, 2026-11-13, 2026-11-13, false"
    })
    void noCancellationUsesHousingDateBeforeLegacyDate(LocalDate legacy, LocalDate housing,
                                                       LocalDate expected, boolean assumed) {
        var dates = new ConfirmationDates(legacy, null, housing, null, null, null, null);
        var effective = new ReferenceDatePolicy(NOTICE, dates).effectiveConfirmationDate(dates.housingConfirmedOn());

        assertThat(effective).isEqualTo(expected);
        var result = policy.evaluate(ApplicantRole.SELF, new History(false, null), null, effective);
        assertThat(result.status()).isEqualTo("MET");
        assertThat(result.unknownCause()).isNull();
        assertThat(result.assumedCurrentState()).isEqualTo(assumed);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-11-13,           ,           ,     ,",
            "          , 2026-11-13,           ,     ,",
            "          ,           , 2026-11-13,     ,",
            "          ,           ,           , 2025,",
            "          ,           ,           ,     , 2026"
    })
    void partialGroupDataBlocksLegacyHousingDate(LocalDate household, LocalDate incomeAsset,
                                                 LocalDate subscription, Short incomeYear, Short assetYear) {
        var dates = new ConfirmationDates(NOTICE, household, null, incomeAsset, subscription, incomeYear, assetYear);
        var effective = new ReferenceDatePolicy(NOTICE, dates).effectiveConfirmationDate(dates.housingConfirmedOn());

        assertThat(effective).isNull();
        var result = policy.evaluate(ApplicantRole.SELF, new History(true, NOTICE.minusMonths(1)), null, effective);
        assertThat(result.status()).isEqualTo("UNKNOWN");
        assertThat(result.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.assumedCurrentState()).isNotEqualTo(true);
    }

    @ParameterizedTest
    @CsvSource({"SELF, MET, NOT_MET", "SPOUSE, NOT_MET, NOT_ANSWERED"})
    void onlyApplicantIsRestricted(ApplicantRole role, String first, String second) {
        var active = new History(true, LocalDate.of(2026, 3, 10));
        assertThat(policy.evaluate(role, new History(false, null), active, NOTICE).status()).isEqualTo(first);
        assertThat(policy.evaluate(role, active, null, NOTICE).status()).isEqualTo(second);
    }
}
