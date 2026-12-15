package kr.co.mycheongyak.common.validation;

import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 승인 OpenAPI 구조 제약이 바인딩 전 JSON에서 시그널을 잃지 않는지 확인합니다. */
class RequestSchemaValidatorTest {
    private final RequestSchemaValidator validator = new RequestSchemaValidator();
    private final JsonMapper json = new JsonMapper();

    RequestSchemaValidatorTest() throws IOException {
    }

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
