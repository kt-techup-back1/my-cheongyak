package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RegulatedArea;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.lh.LhMapperSupport;
import kr.co.mycheongyak.integration.lh.LhMapperSupport.IntegerParse;
import kr.co.mycheongyak.integration.lh.LhMapperSupport.IntegerParseKind;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private static final long MAN_WON = 10_000L;
    private static final Set<String> KNOWN_HOUSE_SECD = Set.of("01", "09", "10");
    private static final Set<String> KNOWN_HOUSE_DTL_SECD = Set.of("01", "03");
    private static final Set<String> KNOWN_RENT_SECD = Set.of("0", "1", "2");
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
        return toNotice(announcement, models, null);
    }

    /** 모집 메타데이터를 함께 담아 공고를 만듭니다. 잔여세대·임의공급(#209)에서 사용합니다. */
    public Notice toNotice(JsonNode announcement, List<JsonNode> models, RecruitmentMetadata recruitment) {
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
        // TODO(김동윤, #256): 주소 원문을 카카오 검색으로 검증한 좌표로 바꿉니다. 실패·모호하면 좌표를 null로 두고 임의 좌표를 만들지 않습니다.
        String sourceAddress = textOrNull(announcement, "HSSPLY_ADRES");
        String housingClassification = mapHousingClassification(stringTextOrNull(announcement, "HOUSE_DTL_SECD"));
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
        if (textOrNull(announcement, "RCEPT_BGNDE") != null || textOrNull(announcement, "RCEPT_ENDDE") != null) {
            addRangeSchedule(announcement, "RECEIPT", null, "RECEIPT", null,
                "RCEPT_BGNDE", "RCEPT_ENDDE", schedules, missingFields);
        } else {
            // 잔여세대·임의공급 응답은 RCEPT_* 대신 SUBSCRPT_RCEPT_*를 사용합니다(#209).
            addRangeSchedule(announcement, "RECEIPT", null, "RECEIPT", null,
                "SUBSCRPT_RCEPT_BGNDE", "SUBSCRPT_RCEPT_ENDDE", schedules, missingFields);
        }
        addRangeSchedule(announcement, "GENERAL_RECEIPT", "GENERAL", "RECEIPT", null,
            "GNRL_RCEPT_BGNDE", "GNRL_RCEPT_ENDDE", schedules, missingFields);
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

        HousingType housingType = recruitment != null ? null : mapMainHousingType(
            stringTextOrNull(announcement, "HOUSE_SECD"),
            stringTextOrNull(announcement, "HOUSE_DTL_SECD"),
            stringTextOrNull(announcement, "RENT_SECD"));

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
            missingFields,
            recruitment,
            null,
            // APT 상세에만 있는 필드입니다. 잔여세대·임의공급은 키가 없어 값 없음으로 남습니다(#330).
            new RegulatedArea(textOrNull(announcement, "SPECLT_RDN_EARTH_AT"),
                textOrNull(announcement, "MDAT_TRGET_AREA_SECD")),
            housingType
        );
    }

    /**
     * 청약홈 본청약(MAIN) 원천 코드로 주택 유형을 판별합니다(#404).
     * 원천에서 확인된 등록 코드(HOUSE_SECD 01·09·10, HOUSE_DTL_SECD 01·03, RENT_SECD 0·1·2)만 판별 근거로 삼습니다.
     * 01/01/0이면 PRIVATE_APT, 세 값이 모두 등록 코드이면서 01/01/0이 아니면 UNKNOWN(명시적 반증),
     * 하나라도 누락·빈 값·미등록이면 null(기존 확인 값 보존)을 돌려줍니다.
     */
    static HousingType mapMainHousingType(String houseSecd, String houseDtlSecd, String rentSecd) {
        if (houseSecd == null || houseDtlSecd == null || rentSecd == null) {
            return null;
        }
        String house = houseSecd.trim();
        String detail = houseDtlSecd.trim();
        String rent = rentSecd.trim();
        if (!KNOWN_HOUSE_SECD.contains(house)
                || !KNOWN_HOUSE_DTL_SECD.contains(detail)
                || !KNOWN_RENT_SECD.contains(rent)) {
            return null;
        }
        if ("01".equals(house) && "01".equals(detail) && "0".equals(rent)) {
            return HousingType.PRIVATE_APT;
        }
        return HousingType.UNKNOWN;
    }

    /** 잔여세대 HOUSE_SECD(04 무순위·06 불법행위 재공급)를 세부 구분으로 매핑합니다. 알 수 없으면 null입니다. */
    static RemainingSupplyKind remainingKindOf(String houseSecd) {
        return switch (houseSecd == null ? "" : houseSecd.trim()) {
            case "04" -> RemainingSupplyKind.POST_UNRANKED;
            case "06" -> RemainingSupplyKind.ILLEGAL_RESUPPLY;
            default -> null;
        };
    }

    /**
     * 원천 지역명·코드를 DB·API가 요구하는 SEOUL|GYEONGGI로 맞춤. 모르는 값은 그대로 둠.
     */
    static String toStoredRegion(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return switch (trimmed) {
            case "서울", "SEOUL" -> "SEOUL";
            case "경기", "GYEONGGI" -> "GYEONGGI";
            default -> trimmed;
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
        if (code == null) {
            return "UNKNOWN";
        }
        String trimmed = code.trim();
        if ("01".equals(trimmed)) {
            return "PRIVATE";
        }
        if ("03".equals(trimmed)) {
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
        String value = raw.trim();
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            try {
                // 임의공급(getOPT*)은 YYYYMMDD 형식을 씁니다(실호출 확인).
                return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
            } catch (DateTimeParseException e2) {
                missingFields.add(new MissingField(field, "날짜 형식을 해석할 수 없습니다: " + raw));
                return null;
            }
        }
    }

    /**
     * JSON 문자열 노드만 읽습니다. 불리언·숫자·객체·배열·공백뿐인 값은 null로 돌려줍니다(#404).
     */
    private String stringTextOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field)) {
            return null;
        }
        JsonNode valueNode = node.get(field);
        if (valueNode == null || !valueNode.isString()) {
            return null;
        }
        String value = valueNode.asString();
        return value == null || value.isBlank() ? null : value;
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
        return LhMapperSupport.parseCount(valueNode);
    }
}
