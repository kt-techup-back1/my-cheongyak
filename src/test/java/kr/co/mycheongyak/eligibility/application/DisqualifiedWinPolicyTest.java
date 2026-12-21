package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.DisqualifiedWinPolicy.History;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class DisqualifiedWinPolicyTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 11, 13);
    private final DisqualifiedWinPolicy policy = new DisqualifiedWinPolicy(NOTICE, "notice");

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
