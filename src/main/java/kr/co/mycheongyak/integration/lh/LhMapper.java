package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.lh.LhClient.NoticeKey;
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
 * LH <strong>일반</strong> 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * LH JSON 필드명·단위·유형별 주소 칸이 마이홈·청약홈과 다릅니다. 외부 형식을 housing 입력으로
 * 정규화해야 저장·교차 매칭이 원천 API 변경에 흔들리지 않습니다(07 MVP 구현명세 §4).
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 수집 단계({@link LhClient} 응답을 넘기는 쪽),
 * 저장은 {@code AnnouncementImportService} 등 housing이 합니다.
 * 확인하지 못한 값은 추정해서 채우지 않고 null과 누락 사유로 남깁니다.
 * 비주거 필터({@code UPP_AIS_TP_CD}·{@code 가정어린이집} 제외)와 후보 매칭·확정 근거 판정은 수집 단계와
 * 계보 서비스의 책임이라 여기서 하지 않습니다.
 * 사전청약 응답 매핑은 {@code integration.lhpresubscription}의 Mapper가 담당합니다.
 *
 * <h2>입력 데이터셋</h2>
 * 목록 행은 분양임대공고조회 명세(공공데이터포털 15058530)의 {@code dsList} 행 1건,
 * 상세 본문은 분양임대공고별상세정보조회 명세(15057999)의 {@code dsSbd}·{@code dsSplScdl},
 * 공급 본문은 분양임대공고별공급정보조회 명세(15056765)의 {@code dsList01}부터 {@code dsList03}입니다.
 * 상세·공급 본문이 없으면(신규 등록 단계) 목록 정보만으로 변환합니다.
 *
 * <h2>합의 필요</h2>
 * <ul>
 *   <li>주택 분류({@code housingClassification})의 LH 매핑표는 승인 문서에 없어 {@code UNKNOWN}을 유지합니다.</li>
 *   <li>{@link SourceKey}는 이슈 #189의 {@code (LH, panId, region)} 표기를 따라
 *       {@code (PAN_ID, 지역)}으로 만듭니다. 원천 식별자 통일(#162)이 확정되면 조정합니다.</li>
 *   <li>주택형의 단지 구분 키와 일정 구분별 {@code event_key} 규칙은 이 변환의 규칙을 기준으로 하며,
 *       실측 표본으로 확정할 때 함께 바꿉니다.</li>
 *   <li>임대보증금·월임대료는 {@link Model}에 자리가 없고 LH 값은 {@code "공고문 참조"}가 많아 매핑하지 않습니다(07 §4).</li>
 * </ul>
 */
@Component
public class LhMapper {
    /** 공급 응답에서 주택형 행을 읽는 데이터셋. 유형별로 분양·임대·분납이 나뉩니다. */
    private static final List<String> SUPPLY_DATASETS = List.of("dsList01", "dsList02", "dsList03");
    /** 금회·총·모집 세대수 원천 필드. 원본 필드명을 키로 보존합니다. */
    private static final List<String> COUNT_FIELDS = List.of(
        "SIL_HSH_CNT", "NOW_HSH_CNT", "TOT_HSH_CNT", "HSH_CNT", "GNR_SPL_RMNO", "LTR_SPL_RMNO", "QUP_CNT");
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
        DateTimeFormatter.ofPattern("yyyy.MM.dd"),
        DateTimeFormatter.BASIC_ISO_DATE,
        DateTimeFormatter.ISO_LOCAL_DATE);

    /**
     * 목록 행 1건과 상세·공급 응답 본문을 {@link Notice}로 바꿉니다.
     *
     * <p>목록에서 공고명·지역·모집공고일·공식 URL·식별 코드를 읽고, 상세에서 공급주소와 일정을,
     * 공급에서 주택형을 꺼냅니다. 상세·공급이 null이면 해당 정보는 비어 있습니다.
     * 날짜는 {@code yyyyMMdd}·{@code yyyy.MM.dd}·{@code yyyy-MM-dd}와 시각이 붙은 값을 모두 받습니다.
     * 해석할 수 없는 값은 추정하지 않고 {@code missingFields}에 사유를 남깁니다.
     *
     * @param announcement 목록 {@code dsList} 행 1건. null이면 null 필드만으로 변환합니다
     * @param detail       상세 응답 본문. 없으면 null
     * @param supply       공급 응답 본문. 없으면 null
     * @return 정규화된 공고
     */
    public Notice toNotice(JsonNode announcement, JsonNode detail, JsonNode supply) {
        List<MissingField> missingFields = new ArrayList<>();

        String panId = textOrNull(announcement, "PAN_ID");
        String region = toStoredRegion(textOrNull(announcement, "CNP_CD_NM"));
        LocalDate noticeDate = firstDate(announcement, missingFields, "PAN_DT", "PAN_NT_ST_DT");

        List<Model> models = toModels(supply, missingFields);
        List<ScheduleSlot> schedules = toSchedules(detail, missingFields);
        String sourceAddress = toSourceAddress(announcement, detail, supply);

        RecruitmentMetadata recruitment = new RecruitmentMetadata(
            housingTypeOf(announcement), RecruitmentType.MAIN, null, null, panId);

        return new Notice(
            new SourceKey(panId, region),
            textOrNull(announcement, "PAN_NM"),
            region,
            noticeDate,
            textOrNull(announcement, "DTL_URL"),
            sourceAddress,
            "UNKNOWN",
            null,
            models,
            schedules,
            missingFields,
            recruitment);
    }

    /**
     * 목록 행에서 상세·공급 조회에 필요한 식별 코드를 꺼냅니다.
     *
     * @param announcement 목록 {@code dsList} 행 1건
     * @return 상세·공급 요청용 공고 식별 코드
     * @throws IllegalArgumentException {@code PAN_ID}·{@code SPL_INF_TP_CD}·{@code CCR_CNNT_SYS_DS_CD}·
     *                                  {@code UPP_AIS_TP_CD} 중 하나라도 비어 있을 때
     */
    public NoticeKey toNoticeKey(JsonNode announcement) {
        return new NoticeKey(
            textOrNull(announcement, "PAN_ID"),
            textOrNull(announcement, "SPL_INF_TP_CD"),
            textOrNull(announcement, "CCR_CNNT_SYS_DS_CD"),
            textOrNull(announcement, "UPP_AIS_TP_CD"),
            textOrNull(announcement, "AIS_TP_CD"));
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
        // LH 공급 응답에는 특별공급 총계 필드가 확인되지 않아 null로 둡니다.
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
        for (JsonNode row : rows) {
            if (keys.contains("CONTRACT")) {
                break;
            }
            addRange(schedules, keys, "CONTRACT", "CONTRACT",
                textOrNull(row, "CTRT_ST_DT"), textOrNull(row, "CTRT_ED_DT"),
                "CTRT_ST_DT", "CTRT_ED_DT", missingFields);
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
     * 공급주소를 유형별 원천 칸에서 꺼냅니다(07 §4-2). 상세 단지의 도로명·지번 주소가 먼저이고,
     * 없으면 공급 행의 주택정보와 시군구명을 붙입니다.
     */
    private String toSourceAddress(JsonNode announcement, JsonNode detail, JsonNode supply) {
        JsonNode complex = firstRow(LhResponses.dataset(detail, "dsSbd"));
        if (complex != null) {
            String road = joinAddress(textOrNull(complex, "LGDN_ADR"), textOrNull(complex, "LGDN_DTL_ADR"));
            if (road != null) {
                return road;
            }
            String lot = joinAddress(textOrNull(complex, "LCT_ARA_ADR"), textOrNull(complex, "LCT_ARA_DTL_ADR"));
            if (lot != null) {
                return lot;
            }
        }
        JsonNode firstSupply = firstRow(LhResponses.dataset(supply, "dsList01"));
        if (firstSupply != null) {
            String housingInfo = prefixedAddress(
                textOrNull(firstSupply, "SGG_NM"), textOrNull(firstSupply, "DNG_HS_ADR"));
            if (housingInfo != null) {
                return housingInfo;
            }
            if ("133".equals(textOrNull(announcement, "SPL_INF_TP_CD"))) {
                String remodelRoad = textOrNull(firstSupply, "SBD_LGO_ADR");
                if (remodelRoad != null) {
                    return remodelRoad;
                }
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

    private static String joinAddress(String main, String detail) {
        if (main == null) {
            return detail;
        }
        return detail == null ? main : main + " " + detail;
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

    private LocalDate firstDate(JsonNode node, List<MissingField> missingFields, String... fields) {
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
        missingFields.add(new MissingField(field, "날짜 형식을 해석할 수 없습니다: " + raw));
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
