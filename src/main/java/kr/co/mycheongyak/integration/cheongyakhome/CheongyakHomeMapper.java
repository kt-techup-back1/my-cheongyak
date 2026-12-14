package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 청약홈 원천 행을 공고 도메인의 입력 record로 바꿉니다. 담당: 강영훈(공고 수집).
 *
 * <p>DB와 HTTP를 모르는 순수 변환이므로 저장한 원천 표본만으로 단위 테스트할 수 있습니다.
 * 확인하지 못한 값은 추정해서 채우지 않고 null과 누락 사유로 남깁니다.
 */
@Component
public class CheongyakHomeMapper {
    private static final Pattern HOUSE_TYPE_AREA_PATTERN = Pattern.compile("^(\\d+(?:\\.\\d+)?)[A-Za-z]?$");
    /** 천 단위 구분 쉼표만 허용(예: 1,200). {@code 1,2}처럼 잘못된 표기는 거부함. */
    private static final Pattern THOUSANDS_GROUPED_INT = Pattern.compile("^[+-]?\\d{1,3}(,\\d{3})*$");
    private static final Pattern PLAIN_INT = Pattern.compile("^[+-]?\\d+$");
    private static final long MAN_WON = 10_000L;
    private static final List<String> SUPPLY_COUNT_FIELDS = List.of(
        "SUPLY_HSHLDCO",
        "LFE_FRST_HSHLDCO",
        "NWWDS_HSHLDCO",
        "MNYCH_HSHLDCO",
        "OLD_PARNTS_SUPORT_HSHLDCO",
        "INSTT_RECOMEND_HSHLDCO",
        "TRANSR_INSTT_ENFSN_HSHLDCO",
        "NWBB_HSHLDCO",
        "YGMN_HSHLDCO",
        "ETC_HSHLDCO"
    );

    /**
     * @param announcement 공고 API의 행 1건
     * @param models       같은 원천 키의 주택형 행
     * @return 정규화된 공고
     */
    public Notice toNotice(JsonNode announcement, List<JsonNode> models) {
        List<MissingField> missingFields = new ArrayList<>();

        SourceKey key = new SourceKey(
            textOrNull(announcement, "HOUSE_MANAGE_NO"),
            textOrNull(announcement, "PBLANC_NO")
        );
        String title = textOrNull(announcement, "HOUSE_NM");
        // DB CHECK(region IN SEOUL|GYEONGGI). 원천 한글명·이미 정규화된 코드를 저장 코드로 맞춤. event_key는 그대로 둠.
        String region = toStoredRegion(textOrNull(announcement, "SUBSCRPT_AREA_CODE_NM"));
        LocalDate noticeDate = parseDate(announcement, "RCRIT_PBLANC_DE", missingFields);
        String officialUrl = textOrNull(announcement, "PBLANC_URL");
        String sourceAddress = textOrNull(announcement, "HSSPLY_ADRES");
        String housingClassification = mapHousingClassification(textOrNull(announcement, "HOUSE_DTL_SECD"));
        // housingAreaCodes: 청약홈 APT 목록·상세 응답에 검증된 주택건설지역 코드 필드가 없어 null 유지(#63).
        // SUBSCRPT_AREA_CODE_NM은 광역 지역명일 뿐 시·군 코드가 아니며, 지역명만으로 코드를 추론하지 않음.

        List<Model> mappedModels = new ArrayList<>();
        if (models != null) {
            int index = 0;
            for (JsonNode modelNode : models) {
                mappedModels.add(toModel(modelNode, index++, missingFields));
            }
        }

        List<ScheduleSlot> schedules = new ArrayList<>();
        addRangeSchedule(announcement, "RECEIPT", null, "RECEIPT", null,
            "RCEPT_BGNDE", "RCEPT_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "SPECIAL_RECEIPT", null, "SPECIAL_RECEIPT", null,
            "SPSPLY_RCEPT_BGNDE", "SPSPLY_RCEPT_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
            "GNRL_RNK1_CRSPAREA_RCPTDE", "GNRL_RNK1_CRSPAREA_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "GENERAL_RANK1_PROVINCE", "GENERAL", "PRIORITY_1_RECEIPT", "PROVINCE",
            "GNRL_RNK1_ETC_GG_RCPTDE", "GNRL_RNK1_ETC_GG_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "GENERAL_RANK1_OTHER_AREA", "GENERAL", "PRIORITY_1_RECEIPT", "OTHER_AREA",
            "GNRL_RNK1_ETC_AREA_RCPTDE", "GNRL_RNK1_ETC_AREA_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "GENERAL_RANK2_LOCAL", "GENERAL", "PRIORITY_2_RECEIPT", "LOCAL",
            "GNRL_RNK2_CRSPAREA_RCPTDE", "GNRL_RNK2_CRSPAREA_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "GENERAL_RANK2_PROVINCE", "GENERAL", "PRIORITY_2_RECEIPT", "PROVINCE",
            "GNRL_RNK2_ETC_GG_RCPTDE", "GNRL_RNK2_ETC_GG_ENDDE", schedules, missingFields);
        addRangeSchedule(announcement, "GENERAL_RANK2_OTHER_AREA", "GENERAL", "PRIORITY_2_RECEIPT", "OTHER_AREA",
            "GNRL_RNK2_ETC_AREA_RCPTDE", "GNRL_RNK2_ETC_AREA_ENDDE", schedules, missingFields);
        addSingleDateSchedule(announcement, "WINNER", null, "WINNER", null,
            "PRZWNER_PRESNATN_DE", schedules, missingFields);
        addRangeSchedule(announcement, "CONTRACT", null, "CONTRACT", null,
            "CNTRCT_CNCLS_BGNDE", "CNTRCT_CNCLS_ENDDE", schedules, missingFields);

        return new Notice(
            key,
            title,
            region,
            noticeDate,
            officialUrl,
            sourceAddress,
            housingClassification,
            null,
            mappedModels,
            schedules,
            missingFields
        );
    }

    /**
     * 원천 지역명·코드를 DB·API가 요구하는 SEOUL|GYEONGGI로 맞춤. 모르는 값은 그대로 둠.
     */
    static String toStoredRegion(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw) {
            case "서울", "SEOUL" -> "SEOUL";
            case "경기", "GYEONGGI" -> "GYEONGGI";
            default -> raw;
        };
    }

    /**
     * 주택형 JSON 1건을 Model record로 변환함(0·명시적 null·키 누락·잘못된 값 구분).
     * 누락 사유 경로는 배열 인덱스가 아니라 모델 번호({@code models[01].필드})를 씀.
     */
    private Model toModel(JsonNode node, int index, List<MissingField> missingFields) {
        String modelNo = textOrNull(node, "MODEL_NO");
        String path = modelFieldPath(modelNo, index);
        if (modelNo == null) {
            missingFields.add(new MissingField(path + ".MODEL_NO", "주택형 번호를 해석할 수 없음"));
        }
        String name = textOrNull(node, "HOUSE_TY");
        if (name == null) {
            missingFields.add(new MissingField(path + ".HOUSE_TY", "주택형 이름을 확인할 수 없음"));
        }

        BigDecimal exclusiveAreaM2 = parseExclusiveArea(name);
        if (exclusiveAreaM2 == null) {
            if (name != null) {
                missingFields.add(new MissingField(path + ".HOUSE_TY",
                    "주택형 이름은 확인되었으나, 전용면적 형식을 해석할 수 없음: " + name));
            } else {
                missingFields.add(new MissingField(path + ".HOUSE_TY",
                    "전용면적 형식을 해석할 수 없음: " + name));
            }
        }

        String rawTopPrice = textOrNull(node, "LTTOT_TOP_AMOUNT");
        if (rawTopPrice == null) {
            missingFields.add(new MissingField(path + ".LTTOT_TOP_AMOUNT", "분양 최고가 raw를 문자열로 해석할 수 없음"));
        }

        Long topPriceWon = parsePriceWon(rawTopPrice);
        if (rawTopPrice != null && topPriceWon == null) {
            missingFields.add(new MissingField(path + ".LTTOT_TOP_AMOUNT",
                "분양 최고가를 숫자로 해석할 수 없음: " + rawTopPrice));
        }
        Integer specialHouseholdTotal = readOptionalInteger(node, "SPSPLY_HSHLDCO", path + ".SPSPLY_HSHLDCO",
            missingFields, true);

        Map<String, Integer> supplyCounts = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            for (String field : SUPPLY_COUNT_FIELDS) {
                if (!node.has(field)) {
                    continue;
                }
                IntegerParse parsed = parseIntegerNode(node.get(field));
                if (parsed.kind() == IntegerParseKind.INVALID) {
                    missingFields.add(new MissingField(path + "." + field, parsed.error()));
                    continue;
                }
                if (parsed.kind() == IntegerParseKind.NULL_VALUE) {
                    supplyCounts.put(field, null);
                    continue;
                }
                supplyCounts.put(field, parsed.value());
            }
        }
        return new Model(modelNo, name, exclusiveAreaM2, topPriceWon, specialHouseholdTotal, supplyCounts);
    }

    /**
     * 누락 필드 경로의 주택형 한정자. 모델 번호가 있으면 번호를, 없으면 {@code #인덱스}를 씀.
     */
    static String modelFieldPath(String modelNo, int index) {
        String qualifier = modelNo != null && !modelNo.isBlank() ? modelNo : "#" + index;
        return "models[" + qualifier + "]";
    }

    /**
     * HOUSE_DTL_SECD 코드를 주택 분류(PRIVATE·NATIONAL·UNKNOWN)로 매핑.
     */
    private String mapHousingClassification(String code) {
        if ("01".equals(code)) {
            return "PRIVATE";
        }
        if ("03".equals(code)) {
            return "NATIONAL";
        }
        return "UNKNOWN";
    }

    /**
     * HOUSE_TY(예: 084.9900A)에서 전용면적 숫자 부분만 추출. 미검증 형식은 null.
     */
    private BigDecimal parseExclusiveArea(String houseType) {
        if (houseType == null || houseType.isBlank()) {
            return null;
        }
        Matcher matcher = HOUSE_TYPE_AREA_PATTERN.matcher(houseType.trim());
        if (!matcher.matches()) {
            return null;
        }
        return new BigDecimal(matcher.group(1));
    }

    /**
     * 만원 단위 분양 최고가 문자열을 원 단위 Long으로 변환.
     */
    private Long parsePriceWon(String rawManWon) {
        if (rawManWon == null || rawManWon.isBlank()) {
            return null;
        }
        String digits = rawManWon.replace(",", "").trim();
        try {
            return Math.multiplyExact(Long.parseLong(digits), MAN_WON);
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    /**
     * 시작일·종료일 쌍으로 기간 일정을 추가. 시작일 누락이나 날짜 역전 시 제외하고 사유를 남김.
     */
    private void addRangeSchedule(JsonNode node, String key, String supplyType, String type, String area,
                                  String startField, String endField,
                                  List<ScheduleSlot> schedules, List<MissingField> missingFields) {
        String rawStart = textOrNull(node, startField);
        String rawEnd = textOrNull(node, endField);
        if (rawStart == null && rawEnd == null) {
            return;
        }
        LocalDate start = parseDate(node, startField, missingFields);
        if (start == null) {
            if (rawStart == null) {
                missingFields.add(new MissingField(startField, "시작일이 누락되어 일정을 제외했습니다."));
            }
            return;
        }
        LocalDate end = parseDate(node, endField, missingFields);
        // 종료일 원문이 있는데 파싱 실패면 불완전 슬롯을 만들지 않음(기존 DB 종료일을 null로 덮지 않음).
        if (rawEnd != null && end == null) {
            return;
        }
        if (end != null && end.isBefore(start)) {
            missingFields.add(new MissingField(startField + "/" + endField,
                "종료일이 시작일보다 앞서 일정을 제외했습니다."));
            return;
        }
        schedules.add(new ScheduleSlot(key, supplyType, type, area, start, end));
    }

    /**
     * 단일 날짜 필드(예: 당첨자 발표일)를 시작일=종료일인 일정 슬롯으로 추가.
     */
    private void addSingleDateSchedule(JsonNode node, String key, String supplyType, String type, String area,
                                       String dateField, List<ScheduleSlot> schedules, List<MissingField> missingFields) {
        String raw = textOrNull(node, dateField);
        if (raw == null) {
            return;
        }
        LocalDate date = parseDate(node, dateField, missingFields);
        if (date != null) {
            schedules.add(new ScheduleSlot(key, supplyType, type, area, date, date));
        }
    }

    /**
     * 날짜 문자열(YYYY-MM-DD)을 LocalDate로 파싱하고, 형식이 잘못되면 missingFields에 기록.
     */
    private LocalDate parseDate(JsonNode node, String field, List<MissingField> missingFields) {
        String raw = textOrNull(node, field);
        if (raw == null) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            missingFields.add(new MissingField(field, "날짜 형식을 해석할 수 없습니다: " + raw));
            return null;
        }
    }

    /**
     * JSON 필드를 문자열로 읽음. 키 누락·null·객체·배열·공백뿐인 값은 null로 돌려줌.
     */
    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode valueNode = node.get(field);
        if (!valueNode.isValueNode() || valueNode.isObject() || valueNode.isArray()) {
            return null;
        }
        String value = valueNode.asString();
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * 선택 정수 필드. {@code recordMissingOnInvalid}이면 잘못된 값을 missingFields에 남기고 null을 돌려줌.
     */
    private Integer readOptionalInteger(JsonNode node, String field, String fieldPath,
                                        List<MissingField> missingFields, boolean recordMissingOnInvalid) {
        if (node == null || !node.has(field)) {
            return null;
        }
        IntegerParse parsed = parseIntegerNode(node.get(field));
        if (parsed.kind() == IntegerParseKind.INVALID) {
            if (recordMissingOnInvalid) {
                missingFields.add(new MissingField(fieldPath, parsed.error()));
            }
            return null;
        }
        if (parsed.kind() == IntegerParseKind.NULL_VALUE) {
            return null;
        }
        return parsed.value();
    }

    /**
     * JSON 노드를 정수로 해석. 객체·범위 밖·잘못된 표기는 INVALID로 구분해 예외를 던지지 않음.
     */
    static IntegerParse parseIntegerNode(JsonNode valueNode) {
        if (valueNode == null || valueNode.isNull()) {
            return IntegerParse.nullValue();
        }
        if (valueNode.isIntegralNumber()) {
            long number = valueNode.asLong();
            if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
                return IntegerParse.invalid("정수 범위를 벗어남: " + valueNode);
            }
            return IntegerParse.value((int) number);
        }
        if (!valueNode.isValueNode() || valueNode.isObject() || valueNode.isArray() || valueNode.isBinary()) {
            return IntegerParse.invalid("수량을 숫자로 해석할 수 없음: " + valueNode.getNodeType());
        }
        if (valueNode.isBoolean() || valueNode.isFloatingPointNumber()) {
            return IntegerParse.invalid("수량을 정수로 해석할 수 없음: " + valueNode);
        }
        String text = valueNode.asString();
        if (text == null || text.isBlank()) {
            return IntegerParse.nullValue();
        }
        String trimmed = text.trim();
        String normalized;
        if (PLAIN_INT.matcher(trimmed).matches()) {
            normalized = trimmed;
        } else if (THOUSANDS_GROUPED_INT.matcher(trimmed).matches()) {
            normalized = trimmed.replace(",", "");
        } else {
            return IntegerParse.invalid("수량을 해석할 수 없음: " + trimmed);
        }
        try {
            long number = Long.parseLong(normalized);
            if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
                return IntegerParse.invalid("정수 범위를 벗어남: " + trimmed);
            }
            return IntegerParse.value((int) number);
        } catch (NumberFormatException e) {
            return IntegerParse.invalid("수량을 해석할 수 없음: " + trimmed);
        }
    }

    enum IntegerParseKind {
        VALUE,
        NULL_VALUE,
        INVALID
    }

    record IntegerParse(IntegerParseKind kind, Integer value, String error) {
        static IntegerParse value(int value) {
            return new IntegerParse(IntegerParseKind.VALUE, value, null);
        }

        static IntegerParse nullValue() {
            return new IntegerParse(IntegerParseKind.NULL_VALUE, null, null);
        }

        static IntegerParse invalid(String error) {
            return new IntegerParse(IntegerParseKind.INVALID, null, error);
        }
    }
}
