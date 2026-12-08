package kr.co.mycheongyak.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 공개 ID 문자열 검증({@link ApiInput#id})의 경계값 단위 테스트입니다.
 *
 * <p>Given 다양한 문자열 → When id() 호출 → Then 잘못된 값은 ApiException(400), 경계값 1과 Long 최댓값은 통과.
 * <ul>
 *   <li>"0", "-1": 공개 ID는 양수만. "01", "+1", "1.0": 같은 숫자를 여러 표기로 받지 않음(캐시·로그가 갈라지는 것 방지).</li>
 *   <li>"9223372036854775808"(Long 최댓값 + 1): 넘침(overflow)이 음수로 바뀌어 통과하는 결함을 잡습니다.</li>
 * </ul>
 * 실패했다면 {@code ApiInput}의 정규식과 범위 검사를 확인하세요.
 */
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
