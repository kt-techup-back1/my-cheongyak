package kr.co.mycheongyak.eligibility.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class RuleSetCatalogTest {
    private static final LocalDate START = LocalDate.of(2026, 6, 15);
    private static final LocalDate END = LocalDate.of(2026, 11, 23);
    private static final RuleSetCatalog.DependentRules DEPENDENTS = new RuleSetCatalog.DependentRules(1, false);
    private static final RuleSetCatalog.LawRules FIRST =
            new RuleSetCatalog.LawRules("first", START, END, 19, DEPENDENTS);

    @Test
    void rejectsMissingDependentRules() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RuleSetCatalog.LawRules("first", START, END, 19, null));
    }

    @Test
    void rejectsZeroRegistrationYears() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RuleSetCatalog.DependentRules(0, false));
    }

    @Test
    void rejectsReversedPeriod() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RuleSetCatalog.LawRules("first", END, START, 19, DEPENDENTS));
    }

    @Test
    void rejectsDuplicateKeysEvenForDisjointPeriods() {
        var duplicate = new RuleSetCatalog.LawRules("first", END.plusDays(1), LocalDate.MAX, 19, DEPENDENTS);
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.validatedLaws(FIRST, duplicate));
    }

    @Test
    void rejectsSharedBoundaryRegardlessOfRegistrationOrder() {
        var overlapping = new RuleSetCatalog.LawRules("second", END, LocalDate.MAX, 19, DEPENDENTS);
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.validatedLaws(overlapping, FIRST));
    }

    @Test
    void permitsGapsWithoutExtendingVerifiedPeriods() {
        var later = new RuleSetCatalog.LawRules("second", END.plusDays(2), LocalDate.MAX, 19, DEPENDENTS);
        var laws = RuleSetCatalog.validatedLaws(later, FIRST);
        assertThat(laws).containsExactly(FIRST, later);
        assertThat(laws).noneMatch(law -> law.matches(END.plusDays(1)));
    }

    @Test
    void loadsMultipleVerifiedFingerprintsAndRejectsBlankOrMissingValues() {
        var fields = new Properties();
        fields.setProperty("fingerprint.fixture", "fixture:2026000560");
        fields.setProperty("fingerprint.official", "sha256-official");
        fields.setProperty("region", "SEOUL");
        assertThat(RuleSetCatalog.loadFingerprints(fields))
                .containsExactlyInAnyOrder("fixture:2026000560", "sha256-official");

        var empty = new Properties();
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.loadFingerprints(empty));

        var blank = new Properties();
        blank.setProperty("fingerprint.official", "   ");
        assertThatIllegalArgumentException().isThrownBy(() -> RuleSetCatalog.loadFingerprints(blank));
    }
}
