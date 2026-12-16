package kr.co.mycheongyak.common;

import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 경로 변수·쿼리 파라미터를 API 계약대로 검사하는 공용 도우미입니다(Controller에서만 호출).
 *
 * <h2>왜 Spring의 자동 변환({@code @PathVariable long id}) 대신 직접 검사하나요?</h2>
 * 자동 변환은 {@code "092"}, {@code "+1"}처럼 계약에서 금지한 표기도 숫자로 받아들이고,
 * 실패하면 Spring 기본 오류 형식으로 응답합니다. 이 프로젝트는 "공개 ID는 1 이상의 정수를
 * 0으로 시작하지 않는 문자열로 표기한다"는 OpenAPI 규칙({@code ^[1-9][0-9]{0,18}$})을 지키고,
 * 실패하면 항상 {@code 400 INVALID_REQUEST}로 응답해야 합니다. 그래서 문자열로 받아 직접 검사합니다.
 *
 * <h2>입력과 출력 예시</h2>
 * <pre>
 *   id("1024")                  → 1024
 *   id("0"), id("092"), id("abc"), id("9223372036854775808")  → 400 INVALID_REQUEST
 * </pre>
 *
 * <p>{@code final} 클래스 + {@code private} 생성자는 "객체를 만들지 않고 정적 메서드만 쓰는 유틸리티"라는 뜻입니다.
 */
public final class ApiInput {
    /** 1~19자리, 0으로 시작하지 않는 양의 정수. PostgreSQL bigint(=Java long) 범위를 넘지 않도록 자릿수를 제한합니다. */
    private static final Pattern RESOURCE_ID = Pattern.compile("[1-9][0-9]{0,18}");
    /** 부호·소수점 없는 1~10자리 숫자. int 범위를 넘을 수 있으므로 아래에서 long으로 먼저 읽고 범위를 확인합니다. */
    private static final Pattern INTEGER = Pattern.compile("0|[1-9][0-9]{0,9}");

    private ApiInput() { }

    /**
     * 공개 ID 문자열을 검증해 {@code long}으로 바꿉니다.
     *
     * @param value 경로나 쿼리에서 받은 ID 문자열(예: {@code "1024"})
     * @return 검증된 ID
     * @throws ApiException 형식이 틀리거나 long 범위를 넘으면 400
     */
    public static long id(String value) {
        if (!RESOURCE_ID.matcher(value).matches()) {
            throw ApiException.invalidRequest();
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            // 19자리 숫자 중 9223372036854775807(Long 최댓값)보다 큰 값은 정규식은 통과하지만 변환에 실패합니다.
            throw ApiException.invalidRequest();
        }
    }

    /**
     * 페이지 번호·크기 같은 선택 정수 파라미터를 검사합니다.
     *
     * @param value 쿼리 문자열 값. 파라미터가 없으면 {@code null}
     * @param defaultValue 파라미터가 없을 때 쓸 기본값(예: page=0, size=20)
     * @param min 허용 최솟값(포함)
     * @param max 허용 최댓값(포함, 예: size 상한 50)
     * @return 검증된 값
     * @throws ApiException 숫자가 아니거나 범위를 벗어나면 400
     */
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

    /**
     * 허용하지 않은 쿼리 키, 같은 키의 반복({@code size=1&size=2}), 빈 값({@code size=})을 거절합니다.
     *
     * <p>왜 엄격하게 막나요? 예를 들어 사용자가 {@code ?sort=title}을 보냈는데 서버가 조용히 무시하면,
     * 사용자는 정렬이 적용됐다고 착각합니다. 모르는 조건은 무시하지 않고 400으로 알려 주는 것이 계약입니다.
     *
     * @param request 현재 HTTP 요청
     * @param allowed 이 API가 허용하는 쿼리 키 목록
     * @throws ApiException 위 조건을 하나라도 어기면 400
     */
    public static void queryKeys(HttpServletRequest request, Set<String> allowed) {
        queryKeys(request, allowed, Set.of());
    }

    /** OpenAPI 배열 쿼리만 같은 키를 여러 번 받을 수 있습니다. */
    public static void queryKeys(HttpServletRequest request, Set<String> allowed, Set<String> arrayKeys) {
        queryKeys(request, allowed, arrayKeys, Set.of());
    }

    /** 공급자 명세가 빈 문자열을 허용하는 특정 키만 예외로 지정합니다. */
    public static void queryKeys(HttpServletRequest request, Set<String> allowed, Set<String> arrayKeys, Set<String> emptyKeys) {
        request.getParameterMap().forEach((key, values) -> {
            if (!allowed.contains(key) || (!arrayKeys.contains(key) && values.length != 1)
                    || java.util.Arrays.stream(values).anyMatch(value -> value.isBlank()
                            && !(value.isEmpty() && emptyKeys.contains(key)))) {
                throw ApiException.invalidRequest();
            }
        });
    }
    public static String queryValue(HttpServletRequest request, String key) {
        return request.getParameter(key);
    }

    public static String[] queryValues(HttpServletRequest request, String key) {
        return request.getParameterValues(key);
    }

    public static void page(int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw ApiException.invalidRequest();
        }
    }

    public static void allowedKeys(JsonNode input, String... keys) {
        if (!input.isObject() || !Set.of(keys).containsAll(input.propertyNames())) {
            throw ApiException.invalidRequest();
        }
    }

    public static <E extends Enum<E>> E requiredEnum(JsonNode value, Class<E> type) {
        if (!value.isString()) {
            throw ApiException.invalidRequest();
        }
        try {
            return Enum.valueOf(type, value.asString());
        } catch (IllegalArgumentException ex) {
            throw ApiException.invalidRequest();
        }
    }

    public static boolean queryBoolean(String value) {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw ApiException.invalidRequest();
        };
    }

    public static void bounds(BigDecimal west, BigDecimal south, BigDecimal east, BigDecimal north) {
        if (west == null || south == null || east == null || north == null
                || west.compareTo(BigDecimal.valueOf(-180)) < 0 || east.compareTo(BigDecimal.valueOf(180)) > 0
                || south.compareTo(BigDecimal.valueOf(-90)) < 0 || north.compareTo(BigDecimal.valueOf(90)) > 0
                || west.compareTo(east) >= 0 || south.compareTo(north) >= 0) {
            throw ApiException.invalidRequest();
        }
    }
}
