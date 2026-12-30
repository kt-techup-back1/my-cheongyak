package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 비회원 답변 검사 규칙(거절할 입력, "모름"과 "생략"의 구분, 거주 지역 코드)을 Spring·DB 없이 확인합니다. */
class GuestAnswersValidatorTest {
    private final JsonMapper json = new JsonMapper();
    private final GuestAnswersValidator validator = new GuestAnswersValidator(
            Clock.fixed(Instant.parse("2026-12-14T15:00:00Z"), ZoneOffset.UTC));

    /** 없는 날짜, 모르는 항목, 음수·소수, 시도와 안 맞는 시군구 같은 입력을 거절하는지 확인합니다. */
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

    /** UTC로는 12월 14일이지만 한국은 12월 15일인 시각에, 생년월일을 한국 날짜로 오늘까지만 받는지 확인합니다. */
    @Test
    void rejectsBirthDateAfterTodayInSeoul() {
        assertThat(validator.validate(json.readTree("{\"birthDate\":\"2026-12-15\"}")).json().path("birthDate").asString())
                .isEqualTo("2026-12-15");
        assertThatThrownBy(() -> validator.validate(json.readTree("{\"birthDate\":\"2026-12-16\"}")))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(400));
    }

    /** "모름(null)"과 "안 보냄"이 구분돼 남고, 꺼낸 값을 고쳐도 원본이 바뀌지 않는지 확인합니다. */
    @Test
    void keepsOmittedKeysAndExplicitNullWithoutExposingMutableState() {
        var answers = validator.validate(json.readTree("{\"birthDate\":null}"));
        ((ObjectNode) answers.json()).put("birthDate", "2000-01-01");
        assertThat(answers.json().path("birthDate").isNull()).isTrue();
        assertThat(answers.json().path("residence").isMissingNode()).isTrue();
    }

    /** 수원시 장안구 거주는 수원시로 인정하고, 시 거주 시작일이 도 거주 시작일보다 앞서면 거절하는지 확인합니다. */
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
