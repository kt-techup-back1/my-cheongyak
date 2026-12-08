package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
