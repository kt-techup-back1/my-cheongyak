package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 비회원 답변 검증기의 계약 위반 거절·생략/null 보존·거주 코드 규칙을 검사합니다.
 *
 * <ul>
 *   <li>rejectsInputsThatViolateTheContract: 허용되지 않은 키(privateId), 없는 날짜(2025-02-29, 평년), 0000년,
 *       continuousSince null, Long 넘침·음수·소수, 잘못된 통장 종류, 시도와 맞지 않는 시군구(41 + 11560),
 *       서울·경기가 아닌 시도의 SIDO 거주 입력(28 인천), 같은 단위 중복 → 모두 400.</li>
 *   <li>keepsOmittedKeysAndExplicitNullWithoutExposingMutableState: null은 null로, 생략은 생략(MissingNode)으로 남는지,
 *       꺼낸 JSON을 고쳐도 원본이 바뀌지 않는지(방어 복사) 확인. 이 구분이 깨지면 NOT_ANSWERED와 UNKNOWN이 섞입니다.</li>
 *   <li>acceptsGyeonggiCityMappedFromDistrictAndRejectsReversedDates: 수원시 장안구(41111)의 주택건설지역은 수원시(41110)로 통과,
 *       시 거주 시작일을 도보다 앞당기면(2019 &lt; 2020) 400.</li>
 * </ul>
 * 순수 Java 객체만 쓰는 단위 테스트라 Spring·DB가 필요 없습니다.
 */
class GuestAnswersValidatorTest {
    private final JsonMapper json = new JsonMapper();
    private final GuestAnswersValidator validator = new GuestAnswersValidator();

    @ParameterizedTest
    @ValueSource(strings = {
            "null", "[]", "{\"privateId\":1}", "{\"birthDate\":\"2025-02-29\"}",
            "{\"birthDate\":\"0000-01-01\"}", "{\"residence\":{\"continuousSince\":null}}",
            "{\"subscriptionAccount\":{\"recognizedAmountWon\":9223372036854775808}}",
            "{\"subscriptionAccount\":{\"recognizedAmountWon\":-1}}",
            "{\"firstTimeBuyer\":{\"qualifyingIncomeTaxPaymentYears\":1.5}}",
            "{\"subscriptionAccount\":{\"type\":\"WRONG\"}}",
            "{\"residence\":{\"current\":{\"sidoCode\":\"41\",\"sigunguCode\":\"11560\"}}}",
            "{\"residence\":{\"current\":{\"sidoCode\":\"28\"},\"continuousSince\":[{\"level\":\"SIDO\",\"regionCode\":\"28\"}]}}",
            "{\"residence\":{\"current\":{\"sidoCode\":\"11\"},\"continuousSince\":[{\"level\":\"SIDO\",\"regionCode\":\"11\"},{\"level\":\"SIDO\",\"regionCode\":\"11\"}]}}"
    })
    void rejectsInputsThatViolateTheContract(String body) {
        assertThatThrownBy(() -> validator.validate(json.readTree(body))).isInstanceOf(ApiException.class);
    }

    @Test
    void keepsOmittedKeysAndExplicitNullWithoutExposingMutableState() {
        var answers = validator.validate(json.readTree("{\"birthDate\":null}"));
        ((ObjectNode) answers.json()).put("birthDate", "2000-01-01");
        assertThat(answers.json().path("birthDate").isNull()).isTrue();
        assertThat(answers.json().path("residence").isMissingNode()).isTrue();
    }

    @Test
    void acceptsGyeonggiCityMappedFromDistrictAndRejectsReversedDates() {
        var input = """
                {"residence":{"current":{"sidoCode":"41","sigunguCode":"41111"},"continuousSince":[
                {"level":"SIDO","regionCode":"41","since":"2020-01-01"},
                {"level":"HOUSING_AREA","regionCode":"41110","since":"2021-01-01"}]}}
                """;
        assertThat(validator.validate(json.readTree(input)).json().path("residence").isObject()).isTrue();
        assertThatThrownBy(() -> validator.validate(json.readTree(input.replace("2021-01-01", "2019-01-01"))))
                .isInstanceOf(ApiException.class);
    }

}
