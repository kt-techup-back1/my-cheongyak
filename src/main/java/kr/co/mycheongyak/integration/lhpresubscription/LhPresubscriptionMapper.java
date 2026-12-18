package kr.co.mycheongyak.integration.lhpresubscription;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.lh.LhResponses;
import org.springframework.stereotype.Component;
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
 * LH <strong>사전청약</strong> 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * 사전청약 응답 필드(지구·블록·사전청약 세대수 등)는 일반 LH·청약홈과 다릅니다.
 * 외부 형식을 housing 입력으로 바꿔야 저장 계층이 API 차이에 묶이지 않습니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 {@link LhPresubscriptionClient} 응답을 넘기는 수집 단계,
 * 저장은 housing이 합니다. 확인하지 못한 값은 추정하지 않고 null과 누락 사유로 남깁니다.
 * 일반 LH 매핑은 {@code integration.lh.LhMapper}가 담당합니다.
 * 접수처 주소는 공급주소가 아니므로 {@code sourceAddress}에 넣지 않습니다.
 *
 * <h2>입력 데이터셋</h2>
 * 목록 행은 사전청약 분양임대공고조회 명세(공공데이터포털 15124599)의 {@code dsList} 행 1건,
 * 상세 본문은 같은 사전청약 상세정보조회 명세의 {@code dsSplScdl}입니다.
 * 공급 본문의 데이터셋 이름과 필드는 일반 LH 공급 명세로 실호출 확인하지 않았으므로
 * {@code dsList01}부터 {@code dsList03}의 주택형·전용면적·세대수 칸을 같은 이름으로 읽습니다.
 *
 * <h2>합의 필요</h2>
 * <ul>
 *   <li>사전청약의 저장 {@code source}·모집 유형·MVP 포함 여부는 승인 문서(#189)에 없습니다.
 *       이 변환은 {@code PAN_ID}를 {@code lhPanId}로 보존할 뿐 저장하고 저장하지 않을지는 정하지 않습니다.</li>
 *   <li>주택 분류({@code housingClassification})의 매핑표가 없어 {@code UNKNOWN}을 유지합니다.</li>
 *   <li>{@link SourceKey}는 {@code (PAN_ID, 지역)}으로 만듭니다. 원천 식별자 통일(#162)이 확정되면 조정합니다.</li>
 *   <li>공급 본문의 필드 확인과 공급주소 칸은 실측 표본으로 확정할 때 함께 바꿉니다.</li>
 * </ul>
 */
@Component
public class LhPresubscriptionMapper {
    /** 공급 응답에서 주택형 행을 읽는 데이터셋. 일반 LH와 같은 이름을 가정합니다. */
    private static final List<String> SUPPLY_DATASETS = List.of("dsList01", "dsList02", "dsList03");
    /** 세대수 원천 필드. 원본 필드명을 키로 보존합니다. */
    private static final List<String> COUNT_FIELDS = List.of(
        "SIL_HSH_CNT", "NOW_HSH_CNT", "TOT_HSH_CNT", "HSH_CNT", "GNR_SPL_RMNO", "LTR_SPL_RMNO", "QUP_CNT");
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
        DateTimeFormatter.ofPattern("yyyy.MM.dd"),
        DateTimeFormatter.BASIC_ISO_DATE,
        DateTimeFormatter.ISO_LOCAL_DATE);

    /**
     * 목록 행 1건과 상세·공급 응답 본문을 {@link Notice}로 바꿉니다.
     *
     * <p>목록에서 공고명·게시일·공식 URL·식별 코드를 읽고, 상세에서 일정을, 공급에서 주택형을 꺼냅니다.
     * 원본 공고 식별자({@code OTXT_PAN_ID})가 자기 식별자와 다르면 정정 계보의 이전 공고로 보존합니다.
     * 상세·공급이 null이면 해당 정보는 비어 있습니다. 해석할 수 없는 값은 추정하지 않고
     * {@code missingFields}에 사유를 남깁니다.
     *
     * @param announcement 목록 {@code dsList} 행 1건. null이면 null 필드만으로 변환합니다
     * @param detail       상세 응답 본문. 없으면 null
     * @param supply       공급 응답 본문. 없으면 null
     * @return 정규화된 공고
     */
    public Notice toNotice(JsonNode announcement, JsonNode detail, JsonNode supply) {
        List<MissingField> missingFields = new ArrayList<>();

        String panId = textOrNull(announcement, "PAN_ID");
        String region = regionOf(announcement);
        LocalDate noticeDate = parseDateValue(
            textOrNull(announcement, "PAN_NT_ST_DT"), "PAN_NT_ST_DT", missingFields);

        List<Model> models = toModels(supply, missingFields);
        List<ScheduleSlot> schedules = toSchedules(detail, missingFields);

        String originalPanId = textOrNull(announcement, "OTXT_PAN_ID");
        String beforeSourceNoticeNo = originalPanId != null && !originalPanId.equals(panId) ? originalPanId : null;
        RecruitmentMetadata recruitment = new RecruitmentMetadata(
            housingTypeOf(announcement), RecruitmentType.MAIN, null, beforeSourceNoticeNo, panId);

        return new Notice(
            new SourceKey(panId, region),
            textOrNull(announcement, "PAN_NM"),
            region,
            noticeDate,
            textOrNull(announcement, "DTL_URL"),
            toSourceAddress(supply),
            "UNKNOWN",
            null,
            models,
            schedules,
            missingFields,
            recruitment);
    }

    private List<Model> toModels(JsonNode supply, List<MissingField> missingFields) {
        List<Model> models = new ArrayList<>();
        int index = 0;
        for (String datasetName : SUPPLY_DATASETS) {
            for (JsonNode row : LhResponses.dataset(supply, datasetName)) {
                models.add(toModel(row, index++, missingFields));
            }
        }
        return models;
    }

    private Model toModel(JsonNode node, int index, List<MissingField> missingFields) {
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
        // 사전청약 공급 응답의 특별공급 총계 필드는 확인되지 않아 null로 둡니다.
        return new Model(name, name, exclusiveAreaM2, topPriceWon, null, supplyCounts);
    }

    private List<ScheduleSlot> toSchedules(JsonNode detail, List<MissingField> missingFields) {
        List<ScheduleSlot> schedules = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        List<JsonNode> rows = LhResponses.dataset(detail, "dsSplScdl");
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
        return schedules;
    }

    /**
     * 접수 기간을 행의 구분으로 나눠 슬롯을 만듭니다. 날짜 필드는 유형별로 달라
     * {@code SBSC_ACP} 계열, 전세 계열, 신청일시 범위 순으로 봅니다.
     */
    private void addReceiptSchedule(JsonNode row, List<ScheduleSlot> schedules, Set<String> keys,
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
    private void addRange(List<ScheduleSlot> schedules, Set<String> keys, String key, String type,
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
        String slug = text.trim().replaceAll("[^\\p{L}\\p{N}]+", "_").replaceAll("^_+|_+$", "");
        return slug.isBlank() ? "기타" : slug;
    }

    /**
     * 공급본문에서 공급주소 후보를 꺼냅니다. 공급주소 칸은 실측으로 확정하지 않았으므로
     * 일반 LH와 같은 주소 칸이 있을 때만 쓰고, 없으면 null입니다.
     */
    private String toSourceAddress(JsonNode supply) {
        JsonNode firstSupply = firstRow(LhResponses.dataset(supply, "dsList01"));
        if (firstSupply != null) {
            String housingInfo = prefixedAddress(
                textOrNull(firstSupply, "SGG_NM"), textOrNull(firstSupply, "DNG_HS_ADR"));
            if (housingInfo != null) {
                return housingInfo;
            }
        }
        JsonNode secondSupply = firstRow(LhResponses.dataset(supply, "dsList02"));
        if (secondSupply != null) {
            return prefixedAddress(textOrNull(secondSupply, "SGG_NM"), textOrNull(secondSupply, "DNG_HS_ADR"));
        }
        return null;
    }

    private static JsonNode firstRow(List<JsonNode> rows) {
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static String prefixedAddress(String prefix, String value) {
        if (value == null) {
            return null;
        }
        if (prefix == null || value.startsWith(prefix)) {
            return value;
        }
        return prefix + " " + value;
    }

    /**
     * 목록의 시도 코드({@code CNP_CD})가 있으면 그것으로, 없으면 지역명으로 지역을 정합니다.
     * 사전청약 목록은 지역이 {@code 전국}인 경우가 많아 코드가 비면 원문을 그대로 둡니다.
     */
    private String regionOf(JsonNode announcement) {
        String code = textOrNull(announcement, "CNP_CD");
        if ("11".equals(code)) {
            return "SEOUL";
        }
        if ("41".equals(code)) {
            return "GYEONGGI";
        }
        return toStoredRegion(textOrNull(announcement, "CNP_CD_NM"));
    }

    /**
     * 원천 지역명·코드를 DB·API가 요구하는 SEOUL·GYEONGGI로 맞춥니다. 모르는 값은 그대로 둡니다.
     */
    static String toStoredRegion(String raw) {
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
     * 공고세부·상위 유형명에 든 주택 유형 이름으로 {@link HousingType}을 고릅니다.
     * 명세 샘플에서 확인한 이름만 매핑하고 나머지는 UNKNOWN으로 둡니다.
     * 세부 매핑표는 합의 후 확정합니다.
     */
    private static HousingType housingTypeOf(JsonNode announcement) {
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

    private LocalDate parseDateValue(String raw, String field, List<MissingField> missingFields) {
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
        missingFields.add(new MissingField(field, "날짜 형식을 해석할 수 없음: " + raw));
        return null;
    }

    private BigDecimal parseExclusiveArea(String raw, String path, List<MissingField> missingFields) {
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
    private Long parseTopPrice(String raw, String path, List<MissingField> missingFields) {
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
     */
    private static String textOrNull(JsonNode node, String field) {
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

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = textOrNull(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /**
     * 세대수 JSON 노드를 정수로 해석합니다. 객체·범위 밖·잘못된 표기는 INVALID로 구분해 예외를 던지지 않습니다.
     */
    static IntegerParse parseCount(JsonNode valueNode) {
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
