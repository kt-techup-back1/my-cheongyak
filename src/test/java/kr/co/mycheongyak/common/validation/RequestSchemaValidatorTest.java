package kr.co.mycheongyak.common.validation;

import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** API 명세의 요청 형식 제약이 Java 객체로 바꾸기 전 JSON 단계에서 빠짐없이 검사되는지 확인합니다. */
class RequestSchemaValidatorTest {
    private final RequestSchemaValidator validator = new RequestSchemaValidator();
    private final JsonMapper json = new JsonMapper();

    RequestSchemaValidatorTest() throws IOException {
    }

    /** 값이 null인 항목과 읽기 전용 표시가 있는 프로필 응답을 정상으로 받는지 확인합니다. */
    @Test
    void acceptsDynamicProfileResponsesWithNullableFactsAndReadOnlyFlags() {
        var profile = json.readTree("""
                {"revision":1,"factAsOfDate":null,"ownedHomes":[{"ownerRole":"APPLICANT","ownershipNeedsReconfirmation":true}]}
                """);
        assertThat(validator.validateResponse("Profile", profile)).isSameAs(profile);
        assertThat(validator.validateResponse("Profile", json.createObjectNode()).isEmpty()).isTrue();
    }

    /** 프로필 응답에 회원 ID나 요청 전용 항목이 섞여 나가면 실패하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {
        "{\"memberId\":42}",
        "{\"spouseResetConfirmed\":false}",
        "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"reconfirmationResolution\":\"KEEP_AS_JOINT\"}]}",
        "{\"ownedHomes\":[{\"ownerRole\":\"UNKNOWN\"}]}"
    })
    void rejectsDynamicProfileResponsesWithUnknownOrRequestOnlyValues(String body) {
        assertThatThrownBy(() -> validator.validateResponse("Profile", json.readTree(body)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Profile");
    }

    /** 초안 이관 시나리오(S07)의 요청 본문이 API 명세 검사를 통과하는지 확인합니다. */
    @Test
    void validatesOriginalS07DraftImportPayloads() throws IOException {
        try (var input = getClass().getResourceAsStream("/fixtures/s07-profile-import.json")) {
            var scenarios = json.readTree(input).path("scenarios");
            assertThat(scenarios).isNotEmpty();
            for (var scenario : scenarios) {
                assertThatCode(() -> validator.validate("DraftImport", scenario.path("body")))
                        .as(scenario.path("id").asString()).doesNotThrowAnyException();
                if (scenario.has("completedBodyForSameKey")) {
                    assertThatCode(() -> validator.validate("DraftImport", scenario.path("completedBodyForSameKey")))
                            .as(scenario.path("id").asString()).doesNotThrowAnyException();
                }
            }
        }
    }

    /** 타입이나 범위가 틀린 요청을 400 INVALID_REQUEST로 거절하는지 확인합니다. */
    @ParameterizedTest
    @MethodSource("invalidRequests")
    void rejectsMalformedTypesAndBoundaryValues(String schema, String body) {
        assertThatThrownBy(() -> validator.validate(schema, json.readTree(body)))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(400);
                    assertThat(error.error().code()).isEqualTo("INVALID_REQUEST");
                });
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("Credentials", "{\"email\":\"fixture\",\"password\":\"valid\"}"),
                Arguments.of("Credentials", "{\"email\":\"@example.test\",\"password\":\"valid\"}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@@example.test\",\"password\":\"valid\"}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@.test\",\"password\":\"valid\"}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@example.\",\"password\":\"valid\"}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@exam ple.test\",\"password\":\"valid\"}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@example.test\",\"password\":42}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@example.test\",\"password\":\"\"}"),
                Arguments.of("Credentials", "{\"email\":\"fixture@example.test\",\"password\":\"p\",\"memberId\":1}"),
                Arguments.of("DraftImport", "{\"consent\":false,\"overwriteExisting\":true}"),
                Arguments.of("DraftImport", "{\"consent\":true,\"overwriteExisting\":\"false\"}"),
                Arguments.of("DraftImport", "{\"consent\":true,\"overwriteExisting\":false,\"revision\":9223372036854775808}"),
                Arguments.of("Preferences", "{\"preferredRegions\":[\"SEOUL\",\"SEOUL\"],\"facilityCategories\":[]}"),
                Arguments.of("Preferences", "{\"preferredRegions\":null,\"facilityCategories\":[]}"),
                Arguments.of("Preferences", "{\"preferredRegions\":[],\"facilityCategories\":[\"UNKNOWN\"]}"),
                Arguments.of("DiscoveryQuery", "{\"scope\":\"ALL\",\"districtCode\":\"110\"}"),
                Arguments.of("DiscoveryQuery", "{\"scope\":\"ALL\",\"size\":51}"),
                Arguments.of("FinanceAssumptions", "{\"assumedLoanWon\":-1}"),
                Arguments.of("FinanceAssumptions", "{\"assumedLoanWon\":1.25}"),
                Arguments.of("FinanceAssumptions", "{\"loanRatioPercent\":100.01}"),
                Arguments.of("Profile", "{\"factAsOfDate\":\"2026-02-30\"}"),
                Arguments.of("Profile", "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"exclusiveAreaM2\":0}]}"),
                Arguments.of("Profile", "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"assetKind\":\"HOME\"}]}"),
                Arguments.of("Profile", "{\"revision\":{},\"applyingWith\":\"ALONE\"}"),
                Arguments.of("Profile", "[]")
        );
    }

    /** 명세대로 만든 정상 요청을 거절하지 않는지 확인합니다. */
    @ParameterizedTest
    @MethodSource("validRequests")
    void acceptsCanonicalPayloads(String schema, String body) {
        assertThatCode(() -> validator.validate(schema, json.readTree(body))).doesNotThrowAnyException();
    }

    static Stream<Arguments> validRequests() {
        return Stream.of(
                Arguments.of("Profile", "{\"revision\":0,\"clientSchemaVersion\":2,\"factAsOfDate\":null}"),
                Arguments.of("Profile", "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"assetKind\":\"HOUSE\","
                        + "\"housingKind\":\"MULTI_USER\",\"exclusiveAreaM2\":99.99}]}"),
                Arguments.of("FinanceAssumptions", "{\"loanRatioPercent\":0,\"annualInterestPercent\":6}"),
                Arguments.of("Credentials", "{\"email\":\" fixture@example.test \",\"password\":\" p \"}"),
                Arguments.of("DraftImport", "{\"consent\":true,\"overwriteExisting\":false,\"revision\":null}")
        );
    }
}
