package kr.co.mycheongyak.member.answer.application;

import kr.co.mycheongyak.common.ApiException;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Set;

/** 본인·배우자의 주소 코드, 거주 단계와 시작일의 일관성을 검사합니다. */
public final class ResidenceValidator {
    private ResidenceValidator() {
    }

    public static void validate(JsonNode residence, boolean legacy) {
        if (legacy) {
            keys(residence, "current", "continuousSince", "overseasStayExceeded");
        }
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

}
