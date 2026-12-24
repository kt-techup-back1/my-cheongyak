package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.integration.lh.LhClient.NoticeKey;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// TODO(강영훈, #296): LhMapperSupport의 매핑 분기 테스트를 보강합니다.
/**
 * LH 일반 Mapper를 명세 샘플 모양의 가상 표본으로 검증합니다. 실제 공고·키는 아닙니다.
 */
class LhMapperTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LIST_ROW = """
            {"PAN_ID":"2026120100001","PAN_NM":"테스트 행복주택","CNP_CD_NM":"서울특별시",
             "PAN_DT":"20261201","PAN_NT_ST_DT":"2026.12.01","CLSG_DT":"2026.12.11","PAN_SS":"공고중",
             "DTL_URL":" https://example.test/notice/1 ",
             "UPP_AIS_TP_CD":"06","AIS_TP_CD":"09","SPL_INF_TP_CD":"063","CCR_CNNT_SYS_DS_CD":"03",
             "UPP_AIS_TP_NM":"임대주택","AIS_TP_CD_NM":"행복주택"}
            """;

    @Test
    void listOnlyNoticeKeepsCoreFieldsAndBuildsNoticeKey() throws Exception {
        // Given: 목록 행만 있고 상세·공급은 아직 없는 신규 공고.
        LhMapper mapper = new LhMapper();

        // When: 목록만으로 변환하고 상세 조회 키를 꺼낸다.
        Notice notice = mapper.toNotice(read(LIST_ROW), null, null);
        NoticeKey key = mapper.toNoticeKey(read(LIST_ROW));

        // Then: 핵심 필드와 식별 코드가 명세 이름으로 채워진다.
        assertEquals("2026120100001", notice.key().houseManageNo());
        assertEquals("SEOUL", notice.key().noticeNo());
        assertEquals("테스트 행복주택", notice.title());
        assertEquals("SEOUL", notice.region());
        assertEquals(LocalDate.of(2026, 12, 1), notice.noticeDate());
        assertEquals("https://example.test/notice/1", notice.officialUrl());
        assertEquals("UNKNOWN", notice.housingClassification());
        assertNull(notice.housingAreaCodes());
        assertTrue(notice.models().isEmpty());
        assertTrue(notice.schedules().isEmpty());
        assertTrue(notice.missingFields().isEmpty());
        assertEquals(HousingType.HAPPY_RENTAL, notice.recruitment().housingType());
        assertEquals(RecruitmentType.MAIN, notice.recruitment().recruitmentType());
        assertEquals("2026120100001", notice.recruitment().lhPanId());
        assertNull(notice.recruitment().beforeSourceNoticeNo());

        assertEquals("2026120100001", key.panId());
        assertEquals("063", key.supplyInfoTypeCode());
        assertEquals("03", key.customerCenterSystemCode());
        assertEquals("06", key.upperTypeCode());
        assertEquals("09", key.typeCode());
    }

    @Test
    void detailAndSupplyEnrichAddressSchedulesAndModels() throws Exception {
        // Given: 국민임대 상세(dsSbd·dsSplScdl)와 공급(dsList01) 표본.
        String row = LIST_ROW.replace("행복주택", "국민임대");
        JsonNode detail = read("""
                [{"dsSbd":[{"LGDN_ADR":"경기도 광명시 소하로 10","LGDN_DTL_ADR":"(휴먼시아)"}],
                  "dsSplScdl":[{"SBSC_ACP_ST_DT":"2026.12.02","SBSC_ACP_CLSG_DT":"2026.12.04",
                                "PZWR_ANC_DT":"20261218","CTRT_ST_DT":"20261221","CTRT_ED_DT":"20261223"}]}]
                """);
        JsonNode supply = read("""
                [{"dsList01":[{"SBD_LGO_NM":"광명소하 국민임대 A-1","HTY_NNA":"39A","DDO_AR":"39.72",
                                "HSH_CNT":"40","NOW_HSH_CNT":"40","LS_GMY":"공고문 참조","RFE":"공고문 참조"}]}]
                """);

        // When: 변환한다.
        Notice notice = new LhMapper().toNotice(read(row), detail, supply);

        // Then: 주소는 단지 주소+상세, 일정은 접수·발표·계약, 주택형은 원문 세대수를 보존한다.
        assertEquals("경기도 광명시 소하로 10 (휴먼시아)", notice.sourceAddress());
        assertEquals(HousingType.NATIONAL_RENTAL, notice.recruitment().housingType());
        assertEquals(3, notice.schedules().size());
        assertEquals("RECEIPT", notice.schedules().get(0).key());
        assertEquals("RECEIPT", notice.schedules().get(0).type());
        assertEquals(LocalDate.of(2026, 12, 2), notice.schedules().get(0).startsOn());
        assertEquals(LocalDate.of(2026, 12, 4), notice.schedules().get(0).endsOn());
        assertEquals("WINNER", notice.schedules().get(1).key());
        assertEquals(LocalDate.of(2026, 12, 18), notice.schedules().get(1).startsOn());
        assertEquals("CONTRACT", notice.schedules().get(2).key());
        assertEquals(LocalDate.of(2026, 12, 21), notice.schedules().get(2).startsOn());
        assertEquals(LocalDate.of(2026, 12, 23), notice.schedules().get(2).endsOn());

        assertEquals(1, notice.models().size());
        var model = notice.models().getFirst();
        assertEquals("39A", model.name());
        assertEquals(0, new BigDecimal("39.72").compareTo(model.exclusiveAreaM2()));
        assertNull(model.topPriceWon());
        assertNull(model.specialHouseholdTotal());
        assertEquals(40, model.sourceSupplyCounts().get("HSH_CNT"));
        assertEquals(40, model.sourceSupplyCounts().get("NOW_HSH_CNT"));
        assertFalse(model.sourceSupplyCounts().containsKey("LS_GMY"));
    }

    @Test
    void saleSupplyUsesPriceAndApplicationRangeSchedules() throws Exception {
        // Given: 분양주택 공급(dsList01)과 구분별 신청일시 범위 일정 표본.
        String row = LIST_ROW.replace("행복주택", "분양주택")
            .replace("\"서울특별시\"", "\"경기도\"");
        JsonNode detail = read("""
                [{"dsSbd":[{"LCT_ARA_ADR":"경기도 구리시 갈매길 103-1","LCT_ARA_DTL_ADR":"(갈매동)"}],
                  "dsSplScdl":[
                    {"HS_SBSC_ACP_TRG_CD_NM":"일반1순위","ACP_DTTM":"2026.12.02 10:00 ~ 2026.12.03 17:00",
                     "PZWR_ANC_DT":"20261210"},
                    {"HS_SBSC_ACP_TRG_CD_NM":"기관추천 특별공급","ACP_DTTM":"2026.12.01 10:00 ~ 2026.12.02 17:00"}]}]
                """);
        JsonNode supply = read("""
                [{"dsList01":[{"BZDT_NM":"구리갈매 B3","HTY_NM":"84.0000H","RSDN_DDO_AR":"84.96",
                                "TOT_HSH_CNT":"170","SIL_HSH_CNT":"1","SIL_AMT":"341360000"}]}]
                """);

        Notice notice = new LhMapper().toNotice(read(row), detail, supply);

        assertEquals("GYEONGGI", notice.region());
        assertEquals(HousingType.PUBLIC_SALE, notice.recruitment().housingType());
        assertEquals("경기도 구리시 갈매길 103-1 (갈매동)", notice.sourceAddress());
        assertEquals(3, notice.schedules().size());
        assertEquals("GENERAL_RANK1", notice.schedules().get(0).key());
        assertEquals("PRIORITY_1_RECEIPT", notice.schedules().get(0).type());
        assertEquals(LocalDate.of(2026, 12, 2), notice.schedules().get(0).startsOn());
        assertEquals(LocalDate.of(2026, 12, 3), notice.schedules().get(0).endsOn());
        assertEquals("SPECIAL_RECEIPT_기관추천_특별공급", notice.schedules().get(1).key());
        assertEquals("SPECIAL_RECEIPT", notice.schedules().get(1).type());
        assertEquals("WINNER", notice.schedules().get(2).key());

        var model = notice.models().getFirst();
        assertEquals("84.0000H", model.name());
        assertEquals(0, new BigDecimal("84.96").compareTo(model.exclusiveAreaM2()));
        assertEquals(341_360_000L, model.topPriceWon());
        assertEquals(170, model.sourceSupplyCounts().get("TOT_HSH_CNT"));
        assertEquals(1, model.sourceSupplyCounts().get("SIL_HSH_CNT"));
    }

    @Test
    void fallsBackToHousingInfoAddressFromSupply() throws Exception {
        // Given: 상세는 없고 공급 행의 주택정보·시군구만 있는 표본.
        JsonNode supply = read("""
                [{"dsList01":[{"SGG_NM":"서울특별시 강남구","DNG_HS_ADR":"101동 행복빌라","HTY_NNA":"A"}]}]
                """);

        Notice notice = new LhMapper().toNotice(read(LIST_ROW), null, supply);

        assertEquals("서울특별시 강남구 101동 행복빌라", notice.sourceAddress());
    }

    @Test
    void recordsMissingForInvalidValuesAndFallsBackNoticeDate() throws Exception {
        // Given: 모집공고일이 깨졌고 접수 기간이 역전됐으며 세대수가 숫자가 아닌 표본.
        String row = LIST_ROW.replace("\"PAN_DT\":\"20261201\"", "\"PAN_DT\":\"2026.13.01\"")
            .replace("\"2026.12.01\"", "\"2026.12.05\"");
        JsonNode detail = read("""
                [{"dsSplScdl":[{"SBSC_ACP_ST_DT":"2026.12.04","SBSC_ACP_CLSG_DT":"2026.12.02",
                                "PZWR_ANC_DT":"2026.13.40"}]}]
                """);
        JsonNode supply = read("""
                [{"dsList01":[{"HTY_NNA":"39A","DDO_AR":"공고문 참조","NOW_HSH_CNT":"공고문 참조"}]}]
                """);

        Notice notice = new LhMapper().toNotice(read(row), detail, supply);

        // Then: 게시일로 날짜를 대신하고, 잘못된 일정·수량은 슬롯 없이 누락 사유로만 남는다.
        assertEquals(LocalDate.of(2026, 12, 5), notice.noticeDate());
        assertTrue(notice.schedules().isEmpty());
        assertNull(notice.models().getFirst().exclusiveAreaM2());
        assertFalse(notice.models().getFirst().sourceSupplyCounts().containsKey("NOW_HSH_CNT"));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "PAN_DT".equals(f.field())));
        assertTrue(notice.missingFields().stream()
            .anyMatch(f -> "SBSC_ACP_ST_DT/SBSC_ACP_CLSG_DT".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "PZWR_ANC_DT".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> f.field().endsWith("NOW_HSH_CNT")));
    }

    @Test
    void passesThroughUnknownRegionAndType() throws Exception {
        String row = LIST_ROW.replace("\"서울특별시\"", "\"전국\"").replace("행복주택", "알수없는유형");

        Notice notice = new LhMapper().toNotice(read(row), null, null);

        assertEquals("전국", notice.region());
        assertEquals("전국", notice.key().noticeNo());
        assertEquals(HousingType.UNKNOWN, notice.recruitment().housingType());
    }

    @Test
    void noticeKeyRejectsMissingRequiredCodes() throws Exception {
        String row = LIST_ROW.replace("\"CCR_CNNT_SYS_DS_CD\":\"03\",", "");

        assertThrows(IllegalArgumentException.class, () -> new LhMapper().toNoticeKey(read(row)));
    }

    @Test
    void malformedDetailAndSupplyDatasetsThrowInsteadOfBecomingEmpty() throws Exception {
        LhMapper mapper = new LhMapper();
        JsonNode malformedDetail = read("""
                [{"dsSbd":[{"LGDN_ADR":"서울특별시 노원구 공릉동"}],
                  "dsSplScdl":{"SBSC_ACP_ST_DT":"2026.12.02"}}]
                """);
        JsonNode malformedSupply = read("""
                [{"dsList01":{"HTY_NM":"39A"}}]
                """);

        assertThrows(IllegalArgumentException.class,
            () -> mapper.toNotice(read(LIST_ROW), malformedDetail, null));
        assertThrows(IllegalArgumentException.class,
            () -> mapper.toNotice(read(LIST_ROW), null, malformedSupply));
    }

    @Test
    void emptyArrayDatasetsAreNormalEmptyResults() throws Exception {
        JsonNode detail = read("""
                [{"dsSbd":[],"dsSplScdl":[]}]
                """);
        JsonNode supply = read("""
                [{"dsList01":[]}]
                """);

        Notice notice = new LhMapper().toNotice(read(LIST_ROW), detail, supply);

        assertTrue(notice.models().isEmpty());
        assertTrue(notice.schedules().isEmpty());
    }

    private static JsonNode read(String json) throws Exception {
        return JSON.readTree(json);
    }
}
