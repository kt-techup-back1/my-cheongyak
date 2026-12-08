package kr.co.mycheongyak.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiInputTest {
    @ParameterizedTest
    @ValueSource(strings = {"", "0", "01", "-1", "+1", "1.0", "abc", "9223372036854775808", "99999999999999999999"})
    void rejectsInvalidPublicIds(String input) {
        assertThatThrownBy(() -> ApiInput.id(input)).isInstanceOf(ApiException.class);
    }

    @Test
    void acceptsSignedBigintBoundaries() {
        assertThat(ApiInput.id("1")).isEqualTo(1);
        assertThat(ApiInput.id("9223372036854775807")).isEqualTo(Long.MAX_VALUE);
    }
}
