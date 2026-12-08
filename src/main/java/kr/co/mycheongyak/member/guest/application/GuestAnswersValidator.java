package kr.co.mycheongyak.member.guest.application;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Set;

@Component
public class GuestAnswersValidator {
    private static final Set<String> ACCOUNT_TYPES = Set.of("HOUSING_SUBSCRIPTION_SAVINGS",
            "SUBSCRIPTION_DEPOSIT", "SUBSCRIPTION_INSTALLMENT", "NONE");
    private final JsonMapper json;
    private final int limit;

    public GuestAnswersValidator(JsonMapper json, @Value("${my-cheongyak.max-json-bytes}") int limit) {
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        this.limit = limit;
    }

    public GuestAnswers read(HttpServletRequest request) {
        try {
            String type = request.getContentType();
            if (type == null || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(type))
                    || request.getContentLengthLong() > limit) {
                throw ApiException.invalidRequest();
            }
            byte[] body = request.getInputStream().readNBytes(limit + 1);
            if (body.length == 0 || body.length > limit) {
                throw ApiException.invalidRequest();
            }
            return validate(json.readTree(body));
        } catch (IOException | IllegalArgumentException | tools.jackson.core.JacksonException ex) {
            throw ApiException.invalidRequest();
        }
    }

    public GuestAnswers validate(JsonNode root) {
        if (!root.isObject()) {
            throw ApiException.invalidRequest();
        }
        keys(root, "birthDate", "residence", "subscriptionAccount", "firstTimeBuyer");
        date(root.path("birthDate"));
        var account = root.path("subscriptionAccount");
        keys(account, "type", "qualifyingJoinedOn", "recognizedAmountWon");
        oneOf(account.path("type"), ACCOUNT_TYPES);
        date(account.path("qualifyingJoinedOn"));
        amount(account.path("recognizedAmountWon"), Long.MAX_VALUE);
        var firstTime = root.path("firstTimeBuyer");
        keys(firstTime, "qualifyingIncomeTaxPaymentYears");
        amount(firstTime.path("qualifyingIncomeTaxPaymentYears"), Integer.MAX_VALUE);
        residence(root.path("residence"));
        return new GuestAnswers(root);
    }

    private static void residence(JsonNode residence) {
        keys(residence, "current", "continuousSince", "overseasStayExceeded");
        oneOf(residence.path("overseasStayExceeded"), Set.of("YES", "NO"));
        var current = residence.path("current");
        keys(current, "sidoCode", "sigunguCode");
        var province = optionalText(current.path("sidoCode"), "[0-9]{2}");
        var city = optionalText(current.path("sigunguCode"), "[0-9]{5}");
        if (province != null && !ResidenceCodes.contains(province)) {
            throw ApiException.invalidRequest();
        }
        if (city != null && (!ResidenceCodes.contains(city)
                || (province != null && !city.startsWith(province)))) {
            throw ApiException.invalidRequest();
        }

        var entries = residence.path("continuousSince");
        if (entries.isMissingNode()) {
            return;
        }
        if (!entries.isArray() || entries.size() > 2) {
            throw ApiException.invalidRequest();
        }
        var dates = new HashMap<String, LocalDate>();
        for (JsonNode entry : entries) {
            keys(entry, "level", "regionCode", "since");
            var level = entry.path("level");
            var code = entry.path("regionCode");
            if (!level.isString() || !code.isString() || dates.containsKey(level.asString())) {
                throw ApiException.invalidRequest();
            }
            String regionCode = code.asString();
            boolean matches = switch (level.asString()) {
                case "SIDO" -> ("11".equals(province) || "41".equals(province)) && province.equals(regionCode);
                case "HOUSING_AREA" -> "41".equals(province) && city != null
                        && ResidenceCodes.housingArea(city).equals(regionCode);
                default -> false;
            };
            if (!matches) {
                throw ApiException.invalidRequest();
            }
            dates.put(level.asString(), date(entry.path("since")));
        }
        LocalDate citySince = dates.get("HOUSING_AREA");
        LocalDate provinceSince = dates.get("SIDO");
        if (citySince != null && provinceSince != null && citySince.isBefore(provinceSince)) {
            throw ApiException.invalidRequest();
        }
    }

    private static void keys(JsonNode value, String... allowed) {
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        if (!value.isObject() || !Set.of(allowed).containsAll(value.propertyNames())) {
            throw ApiException.invalidRequest();
        }
    }

    private static void oneOf(JsonNode value, Set<String> options) {
        if (!value.isMissingNode() && !value.isNull() && (!value.isString() || !options.contains(value.asString()))) {
            throw ApiException.invalidRequest();
        }
    }

    private static String optionalText(JsonNode value, String pattern) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isString() || !value.asString().matches(pattern)) {
            throw ApiException.invalidRequest();
        }
        return value.asString();
    }

    private static LocalDate date(JsonNode value) {
        String text = optionalText(value, "[0-9]{4}-[0-9]{2}-[0-9]{2}");
        if (text == null) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(text);
            if (date.getYear() == 0) {
                throw ApiException.invalidRequest();
            }
            return date;
        } catch (DateTimeParseException ex) {
            throw ApiException.invalidRequest();
        }
    }

    private static void amount(JsonNode value, long max) {
        if (!value.isMissingNode() && !value.isNull()
                && (!value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 0 || value.longValue() > max)) {
            throw ApiException.invalidRequest();
        }
    }
}
