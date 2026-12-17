package kr.co.mycheongyak.eligibility.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class RuleSetCatalogTest {
    private static final LocalDate START = LocalDate.of(2026, 6, 15);
    private static final LocalDate END = LocalDate.of(2026, 11, 23);
    private static final RuleSetCatalog.LawRules FIRST = new RuleSetCatalog.LawRules("first", START, END, 19);

    @Test
    void rejectsReversedPeriod() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RuleSetCatalog.LawRules("first", END, START, 19));
    }

    @Test
    void rejectsDuplicateKeysEvenForDisjointPeriods() {
        var duplicate = new RuleSetCatalog.LawRules("first", END.plusDays(1), LocalDate.MAX, 19);
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.validatedLaws(FIRST, duplicate));
    }

    @Test
    void rejectsSharedBoundaryRegardlessOfRegistrationOrder() {
        var overlapping = new RuleSetCatalog.LawRules("second", END, LocalDate.MAX, 19);
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.validatedLaws(overlapping, FIRST));
    }

    @Test
    void permitsGapsWithoutExtendingVerifiedPeriods() {
        var later = new RuleSetCatalog.LawRules("second", END.plusDays(2), LocalDate.MAX, 19);
        var laws = RuleSetCatalog.validatedLaws(later, FIRST);
        assertThat(laws).containsExactly(FIRST, later);
        assertThat(laws).noneMatch(law -> law.matches(END.plusDays(1)));
    }
}
