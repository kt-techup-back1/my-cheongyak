package kr.co.mycheongyak.member.guest.web;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GuestAnswersValidationParityTest {
    private static final Instant MIDNIGHT = Instant.parse("2026-12-14T15:00:00Z");
    private static final String ACCOUNT = "{\"subscriptionAccount\":{%s}}";
    private static final String YEARS = "{\"firstTimeBuyer\":{\"qualifyingIncomeTaxPaymentYears\":%s}}";
    private static final String RESIDENCE = """
            {"residence":{"current":{"sidoCode":"41","sigunguCode":"41111"},"continuousSince":%s}}
            """;
    private static final String PROVINCE = """
            {"level":"SIDO","regionCode":"41","since":"2020-01-01"}
            """;
    private static final String CITY = """
            {"level":"HOUSING_AREA","regionCode":"41110","since":"%s"}
            """;
    private final JsonMapper json = new JsonMapper();
    private final RequestSchemaValidator schemas;

    GuestAnswersValidationParityTest() throws IOException {
        schemas = new RequestSchemaValidator();
    }

    @ParameterizedTest
    @MethodSource("sharedInputs")
    void appliesSameRulesToSharedFields(String body, Instant instant, boolean accepted) {
        compare(body, instant, accepted, accepted, accepted);
    }

    static Stream<Arguments> sharedInputs() {
        return Stream.of(
                allowed("{}"),
                allowed("{\"birthDate\":null,\"residence\":null,\"subscriptionAccount\":null,\"firstTimeBuyer\":null}"),
                allowed(ACCOUNT.formatted("\"type\":null,\"qualifyingJoinedOn\":null,\"recognizedAmountWon\":null")),
                allowed("{\"birthDate\":\"0001-01-01\"}"),
                allowed(ACCOUNT.formatted("\"qualifyingJoinedOn\":\"0001-01-01\"")),
                allowed(ACCOUNT.formatted("\"qualifyingJoinedOn\":\"9999-12-31\"")),
                allowed("{\"birthDate\":\"2024-02-29\"}"),
                denied("{\"birthDate\":\"2025-02-29\"}"),
                denied("{\"birthDate\":\"2026-1-01\"}"),
                arguments("{\"birthDate\":\"2026-12-15\"}", MIDNIGHT.minusNanos(1), false),
                allowed("{\"birthDate\":\"2026-12-15\"}"),
                denied("{\"birthDate\":\"2026-12-16\"}"),
                allowed(ACCOUNT.formatted("\"qualifyingJoinedOn\":\"2026-12-16\"")),
                denied(ACCOUNT.formatted("\"qualifyingJoinedOn\":\"2026-02-30\"")),
                allowed(ACCOUNT.formatted("\"recognizedAmountWon\":0")),
                allowed(ACCOUNT.formatted("\"recognizedAmountWon\":9223372036854775807")),
                denied(ACCOUNT.formatted("\"recognizedAmountWon\":9223372036854775808")),
                denied(ACCOUNT.formatted("\"recognizedAmountWon\":-1")),
                denied(ACCOUNT.formatted("\"recognizedAmountWon\":0.5")),
                denied(ACCOUNT.formatted("\"recognizedAmountWon\":\"0\"")),
                allowed(ACCOUNT.formatted("\"type\":\"HOUSING_SUBSCRIPTION_SAVINGS\"")),
                allowed(ACCOUNT.formatted("\"type\":\"SUBSCRIPTION_DEPOSIT\"")),
                allowed(ACCOUNT.formatted("\"type\":\"SUBSCRIPTION_INSTALLMENT\"")),
                allowed(ACCOUNT.formatted("\"type\":\"NONE\"")),
                denied(ACCOUNT.formatted("\"type\":\"UNKNOWN\"")),
                allowed(YEARS.formatted("null")),
                allowed(YEARS.formatted("2147483647")),
                denied(YEARS.formatted("-1")),
                allowed("{\"residence\":{}}"),
                denied("{\"residence\":{\"current\":{\"sidoCode\":\"41\",\"sigunguCode\":\"11560\"}}}"),
                denied(RESIDENCE.formatted("null")),
                allowed(RESIDENCE.formatted("[]")),
                allowed(history(PROVINCE, CITY.formatted("2020-01-01"))),
                denied(history(PROVINCE, CITY.formatted("2019-12-31"))),
                denied(history(PROVINCE, PROVINCE)),
                denied(history(PROVINCE, CITY.formatted("2020-02-30"))));
    }

    private static String history(String first, String second) {
        return RESIDENCE.formatted("[" + first + "," + second + "]");
    }

    private static Arguments allowed(String body) {
        return arguments(body, MIDNIGHT, true);
    }

    private static Arguments denied(String body) {
        return arguments(body, MIDNIGHT, false);
    }

    @ParameterizedTest
    @MethodSource("extendedInputs")
    void routesExtendedFieldsToProfileValidation(String body, boolean accepted) {
        compare(body, MIDNIGHT, false, accepted, accepted);
    }

    static Stream<Arguments> extendedInputs() {
        return Stream.of(
                arguments("{\"ownsHome\":false}", true),
                arguments("{\"birthDate\":\"2026-12-15\",\"ownsHome\":false}", true),
                arguments("{\"birthDate\":\"2026-12-16\",\"ownsHome\":false}", false),
                arguments(ACCOUNT.formatted("\"type\":\"NONE\",\"openedOn\":null"), true),
                arguments(ACCOUNT.formatted("\"recognizedAmountWon\":-1,\"openedOn\":null"), false));
    }

    @ParameterizedTest
    @MethodSource("outOfRangeInputs")
    void rejectsOutOfRangeValuesEvenWithExtendedFields(String body) {
        compare(body, MIDNIGHT, false, false, false);
        String mixed = "{\"ownsHome\":false," + body.substring(1);
        compare(mixed, MIDNIGHT, false, false, false);
    }

    static Stream<String> outOfRangeInputs() {
        return Stream.of(
                "{\"birthDate\":\"0000-01-01\"}",
                "{\"birthDate\":\"-0001-01-01\"}",
                ACCOUNT.formatted("\"qualifyingJoinedOn\":\"0000-01-01\""),
                ACCOUNT.formatted("\"qualifyingJoinedOn\":\"+10000-01-01\""),
                YEARS.formatted("2147483648"));
    }

    private void compare(String body, Instant instant, boolean initialOk, boolean extendedOk, boolean requestOk) {
        var clock = Clock.fixed(instant, ZoneOffset.UTC);
        var initial = new GuestAnswersValidator(clock);
        var extended = new ProfileAnswerValidator(schemas, new ProfileCollectionPolicy(false, false), clock);
        var reader = new GuestAnswersRequest(initial, new StrictJsonRequest(json, 1024), extended);
        var input = json.readTree(body);
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));

        check("initial", initialOk, () -> assertThat(initial.validate(input).json()).isEqualTo(input));
        check("extended", extendedOk, () -> extended.validateGuest(input));
        check("request", requestOk, () -> assertThat(reader.read(request).json()).isEqualTo(input));
    }

    private static void check(String path, boolean accepted, Runnable validation) {
        try {
            validation.run();
            assertThat(accepted).as(path + " accepted").isTrue();
        } catch (ApiException error) {
            assertThat(accepted).as(path + " rejected").isFalse();
            assertThat(error.status()).isEqualTo(400);
            assertThat(error.error().code()).isEqualTo("INVALID_REQUEST");
        }
    }
}
