package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Set;

/**
 * 비회원 임시 답변 JSON이 계약(OpenAPI의 답변 스키마)에 맞는지 검사합니다. 맞으면 {@link GuestAnswers}, 아니면 400입니다.
 *
 * <h2>왜 직접 검사하나요?</h2>
 * 이 답변은 자격 판정의 입력입니다. 잘못된 지역 코드나 불가능한 날짜가 저장되면 이후 판정이 틀어지므로
 * 저장 전에 한 곳에서 거절합니다. 또 "생략"과 "null"을 살려야 해서 일반 객체 변환({@code @RequestBody} DTO) 대신
 * JSON 트리를 직접 살펴봅니다({@link GuestAnswers} 설명 참고).
 *
 * <h2>공통 규칙</h2>
 * <ul>
 *   <li>모든 항목은 선택입니다. 키가 없거나 값이 null이면 통과하고, 판정 단계에서 NOT_ANSWERED·UNKNOWN이 됩니다.
 *       예외: {@code residence.continuousSince}는 생략만 허용하고 null은 400입니다(배열이어야 함, 테스트로 고정된 현재 동작).</li>
 *   <li>정해진 키 외의 키(오타 포함)는 400입니다. 예: {@code "birthdate"}(소문자 d).</li>
 *   <li>날짜는 {@code YYYY-MM-DD} 형식의 실제 날짜만 허용합니다. 2026-02-30, 0000년은 400입니다.</li>
 *   <li>금액·햇수는 0 이상의 정수만 허용합니다. 소수·음수·문자열은 400입니다.</li>
 * </ul>
 *
 * <h2>거주 입력 규칙(1차 통합: 서울·경기)</h2>
 * <ul>
 *   <li>현재 주소 코드는 행정안전부 코드표({@code reference/residence-codes.properties})에 있어야 하며, 시군구 코드는 시도 코드로 시작해야 합니다.
 *       예: 시도 11 + 시군구 41111 → 400(서로 다른 지역).</li>
 *   <li>연속 거주 시작일은 최대 2개: 시도 단위(SIDO)는 현재 서울(11)·경기(41)일 때만, 주택건설지역(HOUSING_AREA)은 경기일 때만 허용합니다.</li>
 *   <li>HOUSING_AREA의 지역 코드는 구가 아니라 상위 시 코드여야 합니다. 예: 수원시 장안구 41111 → 수원시 41110.</li>
 *   <li>같은 단위를 두 번 보내거나, 시 거주 시작일이 도 거주 시작일보다 빠르면 400입니다(시에 먼저 살았는데 도에는 나중에 살 수는 없음).</li>
 * </ul>
 *
 * <p>테스트: {@code GuestAnswersValidatorTest}가 위 규칙의 정상·경계·거절 사례를 검사합니다. 규칙을 바꾸려면 06 청약 규칙과 OpenAPI를 먼저 고칩니다.
 */
@Component
public class GuestAnswersValidator {
    /** 청약통장 종류. NONE은 "통장 없음"이라는 답이며, 키 생략(미답변)과 다릅니다. */
    private static final Set<String> ACCOUNT_TYPES = Set.of("HOUSING_SUBSCRIPTION_SAVINGS",
            "SUBSCRIPTION_DEPOSIT", "SUBSCRIPTION_INSTALLMENT", "NONE");

    /**
     * 답변 JSON 전체를 검사합니다.
     *
     * @param root 요청 본문을 읽은 JSON 트리
     * @return 검증된 답변(방어 복사본)
     * @throws kr.co.mycheongyak.common.ApiException 규칙 위반 시 400 INVALID_REQUEST
     */
    public GuestAnswers validate(JsonNode root) {
        if (root == null || !root.isObject()) {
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

    // 아래 도우미들은 공통으로 "없음(missing)·null이면 통과, 값이 있으면 형식 검사" 규칙을 따릅니다.
    // path()는 키가 없을 때 null 대신 MissingNode를 돌려주므로 NullPointerException 없이 연달아 읽을 수 있습니다.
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
