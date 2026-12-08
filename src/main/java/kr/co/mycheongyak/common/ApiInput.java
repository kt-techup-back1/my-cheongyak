package kr.co.mycheongyak.common;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Set;
import java.util.regex.Pattern;

public final class ApiInput {
    private static final Pattern RESOURCE_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern INTEGER = Pattern.compile("[0-9]{1,10}");

    private ApiInput() { }

    public static long id(String value) {
        if (!RESOURCE_ID.matcher(value).matches()) {
            throw ApiException.invalidRequest();
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw ApiException.invalidRequest();
        }
    }

    public static int intParameter(String value, int defaultValue, int min, int max) {
        if (value == null) {
            return defaultValue;
        }
        if (!INTEGER.matcher(value).matches()) {
            throw ApiException.invalidRequest();
        }
        long number = Long.parseLong(value);
        if (number < min || number > max) {
            throw ApiException.invalidRequest();
        }
        return (int) number;
    }

    public static void queryKeys(HttpServletRequest request, Set<String> allowed) {
        request.getParameterMap().forEach((key, values) -> {
            if (!allowed.contains(key) || values.length != 1 || values[0].isBlank()) {
                throw ApiException.invalidRequest();
            }
        });
    }
}
