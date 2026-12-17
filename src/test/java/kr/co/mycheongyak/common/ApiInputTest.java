package kr.co.mycheongyak.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** URL·쿼리로 들어오는 공고 ID 문자열 검사({@link ApiInput#id})의 경계값 테스트입니다. 실패하면 ApiInput의 형식·범위 검사를 봅니다. */
class ApiInputTest {
    /** 0, 음수, "01", "+1", 문자, 너무 큰 수는 ID로 받지 않는지 확인합니다. 큰 수가 음수로 뒤집혀 통과하는 오류를 예방합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "0", "01", "-1", "+1", "1.0", "abc", "9223372036854775808", "99999999999999999999"})
    void rejectsInvalidPublicIds(String input) {
        assertThatThrownBy(() -> ApiInput.id(input)).isInstanceOf(ApiException.class);
    }

    /** 가장 작은 ID(1)와 가장 큰 ID(Long 최댓값)는 통과하는지 확인합니다. */
    @Test
    void acceptsSignedBigintBoundaries() {
        assertThat(ApiInput.id("1")).isEqualTo(1);
        assertThat(ApiInput.id("9223372036854775807")).isEqualTo(Long.MAX_VALUE);
    }
}
