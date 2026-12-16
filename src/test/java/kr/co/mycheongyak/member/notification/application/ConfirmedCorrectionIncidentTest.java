package kr.co.mycheongyak.member.notification.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfirmedCorrectionIncidentTest {
    @Test
    void stableEvidenceUsesAuthorityAndReferenceAsDistinctFields() {
        var key = new ConfirmedCorrectionIncident("공고기관", "정정-1").storageKey();
        assertThat(key).matches("[0-9a-f]{64}")
                .isEqualTo(new ConfirmedCorrectionIncident("공고기관", "정정-1").storageKey())
                .isNotEqualTo(new ConfirmedCorrectionIncident("공고기관정", "정-1").storageKey())
                .isNotEqualTo(new ConfirmedCorrectionIncident("공고기관", "정정-2").storageKey());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " source", "source ", "\ud800"})
    void rejectsNoncanonicalEvidence(String value) {
        assertThatThrownBy(() -> new ConfirmedCorrectionIncident(value, "incident"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ConfirmedCorrectionIncident("authority", value))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
