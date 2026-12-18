package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class FirstPurchasePolicyTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void taxRequiresItsOwnConfirmationWhenGroupDataExists(boolean declared) {
        for (var dates : java.util.List.of(
                new ConfirmationDates(DATE, DATE, null, null, null, null, null),
                new ConfirmationDates(DATE, null, DATE, null, null, null, null),
                new ConfirmationDates(DATE, null, null, null, DATE, null, null),
                new ConfirmationDates(DATE, null, null, null, null, (short) 2025, null),
                new ConfirmationDates(DATE, null, null, null, null, null, (short) 2026))) {
            var check = new FirstPurchasePolicy(new ReferenceDatePolicy(DATE, dates)).tax(declared, "notice");
            assertThat(check.status()).isEqualTo("NOT_ANSWERED");
            assertThat(check.unknownCause()).isNull();
            assertThat(check.reason()).contains("다시 확인");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "true,  2026-11-13,           , MET, 모두 충족",
            "false, 2026-11-13,           , NOT_MET, 하나 이상",
            "     , 2026-11-13,           , NOT_ANSWERED, 최근 1년",
            "true,  2026-11-14, 2026-11-13, NOT_ANSWERED, 다시 확인",
            "false, 2026-11-12, 2026-11-13, NOT_ANSWERED, 다시 확인",
            "true,            ,           , NOT_ANSWERED, 다시 확인",
            "true,            , 2026-11-13, MET, 모두 충족"
    })
    void taxDeclarationRequiresNoticeDate(Boolean declared, LocalDate incomeDate, LocalDate fallback,
                                          String status, String guidance) {
        var dates = new ConfirmationDates(fallback, null, null, incomeDate, null, null, null);
        var check = new FirstPurchasePolicy(new ReferenceDatePolicy(DATE, dates)).tax(declared, "notice");
        assertThat(check.status()).isEqualTo(status);
        assertThat(check.reason()).contains(guidance);
        assertThat(check.unknownCause()).isNull();
    }
}
