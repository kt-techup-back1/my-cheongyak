package kr.co.mycheongyak.member.notification.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfirmedCorrectionIncidentTest {
    /** 같은 정정 근거는 같은 키가 되고, 기관과 번호의 경계가 다르면 다른 키인지 확인합니다. 알림 중복·누락을 막습니다. */
    @Test
    void stableEvidenceUsesAuthorityAndReferenceAsDistinctFields() {
        var key = new ConfirmedCorrectionIncident("공고기관", "정정-1").storageKey();
        assertThat(key).matches("[0-9a-f]{64}")
                .isEqualTo(new ConfirmedCorrectionIncident("공고기관", "정정-1").storageKey())
                .isNotEqualTo(new ConfirmedCorrectionIncident("공고기관정", "정-1").storageKey())
                .isNotEqualTo(new ConfirmedCorrectionIncident("공고기관", "정정-2").storageKey());
    }

    /** 빈 값, 앞뒤 공백, 깨진 문자가 있는 근거는 거절하는지 확인합니다. */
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
