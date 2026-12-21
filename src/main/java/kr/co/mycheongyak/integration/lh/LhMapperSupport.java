package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * LH 일반·사전청약 Mapper가 함께 쓰는 JSON 변환 헬퍼입니다.
 *
 * <h2>왜 필요한가</h2>
 * 두 원천의 공급 응답 데이터셋·세대수 필드·일정 데이터셋이 이름이 같아 변환 규칙이 겹칩니다.
 * 규칙을 한곳에 두면 한쪽만 고쳐 생기는 필드 해석 차이를 막고 중복을 줄입니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * 주택형·일정·주소·날짜·세대수의 순수 변환만 담당합니다. 원천별 목록 행 해석과 공급주소 칸 선택은
 * 각 Mapper({@link LhMapper}·{@code integration.lhpresubscription}의 Mapper)가 맡습니다.
 * 확인하지 못한 값은 추정하지 않고 null과 누락 사유({@link MissingField})로 남깁니다.
 */
public final class LhMapperSupport {
    /** 공급 응답에서 주택형 행을 읽는 데이터셋. 유형별로 분양·임대·분납이 나뉩니다. */
    private static final List<String> SUPPLY_DATASETS = List.of("dsList01", "dsList02", "dsList03");
    /** 금회·총·모집 세대수 원천 필드. 원본 필드명을 키로 보존합니다. */
    private static final List<String> COUNT_FIELDS = List.of(
        "SIL_HSH_CNT", "NOW_HSH_CNT", "TOT_HSH_CNT", "HSH_CNT", "GNR_SPL_RMNO", "LTR_SPL_RMNO", "QUP_CNT");
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
        DateTimeFormatter.ofPattern("yyyy.MM.dd"),
        DateTimeFormatter.BASIC_ISO_DATE,
        DateTimeFormatter.ISO_LOCAL_DATE);

    private LhMapperSupport() {
    }

    /**
     * 공급 본문에서 주택형 목록을 만듭니다. 주택형 이름·전용면적·평균분양가격과 세대수 원본 필드를 읽습니다.
     *
     * @param supply        공급 응답 본문. 없으면 null
     * @param missingFields 해석할 수 없는 값의 누락 사유를 쌓는 목록
     * @return 정규화된 주택형 목록
     */
    public static List<Model> toModels(JsonNode supply, List<MissingField> missingFields) {
        List<Model> models = new ArrayList<>();
        int index = 0;
        for (String datasetName : SUPPLY_DATASETS) {
            for (JsonNode row : LhResponses.strictDataset(supply, datasetName)) {
                models.add(toModel(row, index++, missingFields));
            }
        }
        return models;
    }

    private static Model toModel(JsonNode node, int index, List<MissingField> missingFields) {
        String name = firstText(node, "HTY_NM", "HTY_NNA", "HTY_DS_NM");
        String path = "models[" + (name != null ? name : "#" + index) + "]";
        if (name == null) {
            missingFields.add(new MissingField(path + ".HTY_NM",
                "주택형 이름을 확인할 수 없음 (HTY_NM·HTY_NNA·HTY_DS_NM 없음)"));
        }

        BigDecimal exclusiveAreaM2 = parseExclusiveArea(
            firstText(node, "RSDN_DDO_AR", "DDO_AR"), path, missingFields);
        Long topPriceWon = parseTopPrice(textOrNull(node, "SIL_AMT"), path, missingFields);

        Map<String, Integer> supplyCounts = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            for (String field : COUNT_FIELDS) {
                if (!node.has(field)) {
                    continue;
                }
                IntegerParse parsed = parseCount(node.get(field));
                if (parsed.kind() == IntegerParseKind.INVALID) {
                    missingFields.add(new MissingField(path + "." + field, parsed.error()));
                    continue;
                }
                supplyCounts.put(field, parsed.kind() == IntegerParseKind.NULL_VALUE ? null : parsed.value());
            }
        }
        // LH 공급 응답에는 특별공급 총계 필드가 확인되지 않아 null로 둡니다.
        return new Model(name, name, exclusiveAreaM2, topPriceWon, null, supplyCounts);
    }

    /**
     * 상세 본문 일정 데이터셋에서 일정 슬롯을 만듭니다. 접수 기간을 구분별로 나눈 뒤
     * 당첨자 발표일과 계약 기간을 순서대로 붙입니다.
     *
     * @param detail          상세 응답 본문. 없으면 null
     * @param missingFields   해석할 수 없는 값의 누락 사유를 쌓는 목록
     * @param includeContract 계약 기간까지 읽을지 여부. 일반 LH는 true, 사전청약은 false입니다
     * @return 정규화된 일정 슬롯 목록
     */
    public static List<ScheduleSlot> toSchedules(JsonNode detail, List<MissingField> missingFields,
                                                 boolean includeContract) {
        List<ScheduleSlot> schedules = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        List<JsonNode> rows = LhResponses.strictDataset(detail, "dsSplScdl");
        for (JsonNode row : rows) {
            addReceiptSchedule(row, schedules, keys, missingFields);
        }
        for (JsonNode row : rows) {
            if (keys.contains("WINNER")) {
                break;
            }
            LocalDate winnerDate = parseDateValue(
                textOrNull(row, "PZWR_ANC_DT"), "PZWR_ANC_DT", missingFields);
            if (winnerDate != null && keys.add("WINNER")) {
                schedules.add(new ScheduleSlot("WINNER", null, "WINNER", null, winnerDate, winnerDate));
            }
        }
        if (includeContract) {
            for (JsonNode row : rows) {
                if (keys.contains("CONTRACT")) {
                    break;
                }
                addRange(schedules, keys, "CONTRACT", "CONTRACT",
                    textOrNull(row, "CTRT_ST_DT"), textOrNull(row, "CTRT_ED_DT"),
                    "CTRT_ST_DT", "CTRT_ED_DT", missingFields);
            }
        }
        return schedules;
    }

    /**
     * 접수 기간을 행의 구분으로 나눠 슬롯을 만듭니다. 날짜 필드는 유형별로 달라
     * {@code SBSC_ACP} 계열, 전세 계열, 신청일시 범위 순으로 봅니다.
     */
    private static void addReceiptSchedule(JsonNode row, List<ScheduleSlot> schedules, Set<String> keys,
                                           List<MissingField> missingFields) {
        String distinct = textOrNull(row, "HS_SBSC_ACP_TRG_CD_NM");
        String[] keyAndType = receiptKeyAndType(distinct);
        if (textOrNull(row, "SBSC_ACP_ST_DT") != null || textOrNull(row, "SBSC_ACP_CLSG_DT") != null) {
            addRange(schedules, keys, keyAndType[0], keyAndType[1],
                textOrNull(row, "SBSC_ACP_ST_DT"), textOrNull(row, "SBSC_ACP_CLSG_DT"),
                "SBSC_ACP_ST_DT", "SBSC_ACP_CLSG_DT", missingFields);
            return;
        }
        if (textOrNull(row, "UST_ACP_ST_DTTM") != null || textOrNull(row, "UST_ACP_CLSG_DTTM") != null) {
            addRange(schedules, keys, keyAndType[0], keyAndType[1],
                textOrNull(row, "UST_ACP_ST_DTTM"), textOrNull(row, "UST_ACP_CLSG_DTTM"),
                "UST_ACP_ST_DTTM", "UST_ACP_CLSG_DTTM", missingFields);
            return;
        }
        String applicationAt = textOrNull(row, "ACP_DTTM");
        if (applicationAt != null) {
            String[] parts = applicationAt.split("~");
            addRange(schedules, keys, keyAndType[0], keyAndType[1],
                parts[0].trim(), parts.length > 1 ? parts[1].trim() : null,
                "ACP_DTTM", "ACP_DTTM", missingFields);
        }
    }

    /**
     * 시작·종료일 쌍으로 기간 일정을 추가합니다. 시작일 누락이나 날짜 역전 시 제외하고 사유를 남깁니다.
     * 종료일 원문이 있는데 파싱에 실패하면 기존 일정을 지우지 않기 위해 슬롯을 만들지 않습니다.
     */
    private static void addRange(List<ScheduleSlot> schedules, Set<String> keys, String key, String type,
                                 String startRaw, String endRaw, String startField, String endField,
                                 List<MissingField> missingFields) {
        if (startRaw == null && endRaw == null) {
            return;
        }
        LocalDate start = startRaw == null ? null : parseDateValue(startRaw, startField, missingFields);
        if (startRaw != null && start == null) {
            return;
        }
        if (start == null) {
            missingFields.add(new MissingField(startField, "시작일이 누락되어 일정을 제외했습니다."));
            return;
        }
        LocalDate end = endRaw == null ? null : parseDateValue(endRaw, endField, missingFields);
        if (endRaw != null && end == null) {
            return;
        }
        if (end != null && end.isBefore(start)) {
            missingFields.add(new MissingField(startField + "/" + endField,
                "종료일이 시작일보다 앞서 일정을 제외했습니다."));
            return;
        }
        if (keys.add(key)) {
            schedules.add(new ScheduleSlot(key, null, type, null, start, end));
        }
    }

    /** 접수 구분명을 저장 일정 타입과 event_key로 나눕니다. */
    private static String[] receiptKeyAndType(String distinct) {
        if (distinct == null) {
            return new String[] {"RECEIPT", "RECEIPT"};
        }
        if (distinct.contains("특별공급")) {
            return new String[] {"SPECIAL_RECEIPT_" + slug(distinct), "SPECIAL_RECEIPT"};
        }
        if (distinct.contains("1순위")) {
            return new String[] {"GENERAL_RANK1", "PRIORITY_1_RECEIPT"};
        }
        if (distinct.contains("2순위")) {
            return new String[] {"GENERAL_RANK2", "PRIORITY_2_RECEIPT"};
        }
        return new String[] {"RECEIPT_" + slug(distinct), "RECEIPT"};
    }

    private static String slug(String text) {
        String slug = text.trim().replaceAll("[^\\p{L}\\p{N}]+", "_")
            .replaceAll("^_+", "").replaceAll("_+$", "");
        return slug.isBlank() ? "기타" : slug;
    }

    /**
     * 공고세부·상위 유형명에 든 주택 유형 이름으로 {@link HousingType}을 고릅니다.
     * 명세 샘플에서 확인한 이름만 매핑하고 나머지는 UNKNOWN으로 둡니다.
     *
     * @param announcement 목록 행 1건
     * @return 주택 유형 힌트에 대응하는 값
     */
    public static HousingType housingTypeOf(JsonNode announcement) {
        String hint = ((textOrNull(announcement, "AIS_TP_CD_NM") == null ? "" : textOrNull(announcement, "AIS_TP_CD_NM"))
            + " " + (textOrNull(announcement, "UPP_AIS_TP_NM") == null ? "" : textOrNull(announcement, "UPP_AIS_TP_NM")))
            .trim();
        if (hint.contains("신혼희망")) {
            return HousingType.PUBLIC_SALE;
        }
        if (hint.contains("행복주택")) {
            return HousingType.HAPPY_RENTAL;
        }
        if (hint.contains("오피스텔")) {
            return HousingType.OFFICETEL_URBAN;
        }
        if (hint.contains("전세임대")) {
            return HousingType.JEONSE_RENTAL;
        }
        if (hint.contains("매입임대")) {
            return HousingType.PURCHASE_RENTAL;
        }
        if (hint.contains("국민임대") || hint.contains("공공임대") || hint.contains("장기전세")
            || hint.contains("영구임대")) {
            return HousingType.NATIONAL_RENTAL;
        }
        if (hint.contains("분양")) {
            return HousingType.PUBLIC_SALE;
        }
        return HousingType.UNKNOWN;
    }

    /**
     * 원천 지역명·코드를 DB·API가 요구하는 SEOUL·GYEONGGI로 맞춥니다. 모르는 값은 그대로 둡니다.
     *
     * @param raw 원천 지역 원문
     * @return 저장용 지역 문자열. null이면 null
     */
    public static String toStoredRegion(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw) {
            case "서울특별시", "서울", "SEOUL" -> "SEOUL";
            case "경기도", "경기", "GYEONGGI" -> "GYEONGGI";
            default -> raw;
        };
    }

    /**
     * 필드목록 순서대로 처음 해석되는 날짜를 돌려줍니다.
     *
     * @param node          목록 행 1건
     * @param missingFields 해석할 수 없는 값의 누락 사유를 쌓는 목록
     * @param fields        순서대로 시도할 날짜 필드 이름
     * @return 날짜. 모두 없으면 null
     */
    public static LocalDate firstDate(JsonNode node, List<MissingField> missingFields, String... fields) {
        for (String field : fields) {
            String raw = textOrNull(node, field);
            if (raw != null) {
                LocalDate parsed = parseDateValue(raw, field, missingFields);
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        return null;
    }

    /**
     * 날짜 원문을 {@link LocalDate}로 바꿉니다. 시각이 붙은 값은 날짜 부분만 취합니다.
     *
     * @param raw           날짜 원문. null·공백이면 null
     * @param field         누락 사유에 남길 원천 필드 이름
     * @param missingFields 해석 실패 시 사유를 쌓는 목록
     * @return 날짜. 해석할 수 없으면 null
     */
    public static LocalDate parseDateValue(String raw, String field, List<MissingField> missingFields) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        int space = value.indexOf(' ');
        if (space > 0) {
            value = value.substring(0, space);
        }
        int timeMarker = value.indexOf('T');
        if (timeMarker > 0) {
            value = value.substring(0, timeMarker);
        }
        for (DateTimeFormatter formatter : DATE_FORMATS) {
            try {
                return LocalDate.parse(value, formatter);
            } catch (DateTimeParseException ignored) {
                // 다음 형식을 시도합니다.
            }
        }
        missingFields.add(new MissingField(field, "날짜 형식을 해석할 수 없습니다: " + raw));
        return null;
    }

    private static BigDecimal parseExclusiveArea(String raw, String path, List<MissingField> missingFields) {
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            missingFields.add(new MissingField(path + ".RSDN_DDO_AR/DDO_AR",
                "전용면적을 숫자로 해석할 수 없음: " + raw));
            return null;
        }
    }

    /** 분양 평균가격은 원 단위 숫자 문자열입니다. 임대 행에는 없어 null로 남깁니다. */
    private static Long parseTopPrice(String raw, String path, List<MissingField> missingFields) {
        if (raw == null) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            missingFields.add(new MissingField(path + ".SIL_AMT",
                "평균분양가격을 숫자로 해석할 수 없음: " + raw));
            return null;
        }
    }

    /**
     * JSON 필드를 문자열로 읽습니다. 키 누락·null·객체·배열·공백뿐인 값은 null로 돌려줍니다.
     *
     * @param node  JSON 노드. null이면 null
     * @param field 필드 이름
     * @return 다듬은 문자열. 읽을 수 없으면 null
     */
    public static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode valueNode = node.get(field);
        if (!valueNode.isValueNode() || valueNode.isObject() || valueNode.isArray()) {
            return null;
        }
        String value = valueNode.asString();
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * 필드목록 순서대로 처음 나오는 문자열 값을 돌려줍니다.
     *
     * @param node   JSON 노드
     * @param fields 순서대로 시도할 필드 이름
     * @return 문자열. 모두 없으면 null
     */
    public static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = textOrNull(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /** 데이터셋 행목록의 첫 행을 꺼냅니다. 비어 있으면 null입니다. */
    public static JsonNode firstRow(List<JsonNode> rows) {
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** 주소 본문과 상세 주소를 공백으로 붙입니다. 한쪽만 있으면 그대로 둡니다. */
    public static String joinAddress(String main, String detail) {
        if (main == null) {
            return detail;
        }
        return detail == null ? main : main + " " + detail;
    }

    /** 주소 앞에 시군구명을 붙입니다. 이미 붙어 있거나 접두사가 없으면 값을 그대로 둡니다. */
    public static String prefixedAddress(String prefix, String value) {
        if (value == null) {
            return null;
        }
        if (prefix == null || value.startsWith(prefix)) {
            return value;
        }
        return prefix + " " + value;
    }

    /**
     * 공급 본문 첫 데이터셋({@code dsList01})의 첫 행에서 시군구명이 붙은 주택정보 주소를 꺼냅니다.
     *
     * @param supply 공급 응답 본문. 없으면 null
     * @return 주소. 없으면 null
     */
    public static String firstSupplyAddress(JsonNode supply) {
        JsonNode firstSupply = firstRow(LhResponses.strictDataset(supply, "dsList01"));
        if (firstSupply == null) {
            return null;
        }
        return prefixedAddress(
            textOrNull(firstSupply, "SGG_NM"), textOrNull(firstSupply, "DNG_HS_ADR"));
    }

    /**
     * 공급 본문 두 번째 데이터셋({@code dsList02})의 첫 행에서 시군구명이 붙은 주택정보 주소를 꺼냅니다.
     *
     * @param supply 공급 응답 본문. 없으면 null
     * @return 주소. 없으면 null
     */
    public static String secondSupplyAddress(JsonNode supply) {
        JsonNode secondSupply = firstRow(LhResponses.strictDataset(supply, "dsList02"));
        if (secondSupply == null) {
            return null;
        }
        return prefixedAddress(
            textOrNull(secondSupply, "SGG_NM"), textOrNull(secondSupply, "DNG_HS_ADR"));
    }

    /**
     * 세대수 JSON 노드를 정수로 해석합니다. 객체·범위 밖·잘못된 표기는 INVALID로 구분해 예외를 던지지 않습니다.
     */
    public static IntegerParse parseCount(JsonNode valueNode) {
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
        if (trimmed.matches("[+-]?\\d+")) {
            normalized = trimmed;
        } else if (trimmed.matches("[+-]?\\d{1,3}(,\\d{3})*")) {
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

    public enum IntegerParseKind {
        VALUE,
        NULL_VALUE,
        INVALID
    }

    public record IntegerParse(IntegerParseKind kind, Integer value, String error) {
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
