package kr.co.mycheongyak.integration.lhpresubscription;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LH 사전청약 Mapper를 명세 샘플 모양의 가상 표본으로 검증합니다. 실제 공고·키는 아닙니다.
 */
class LhPresubscriptionMapperTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LIST_ROW = """
            {"PAN_ID":"2026120100053","OTXT_PAN_ID":"2026120100053",
             "PAN_NM":"2026년 12월 사전청약 일반형 공공분양주택 입주자모집공고",
             "CNP_CD":"11","CNP_CD_NM":"전국","PAN_NT_ST_DT":"2026.12.01","CLSG_DT":"2026.12.19",
             "DTL_URL":"https://example.test/presubscription/53",
             "AIS_TP_CD_NM":"일반형 공공분양주택","UPP_AIS_TP_NM":"사전청약"}
            """;

    @Test
    void listOnlyNoticeUsesRegionCodeAndKeepsPanId() throws Exception {
        // Given: 지역명이 전국이지만 시도 코드가 있는 목록 행.
        Notice notice = new LhPresubscriptionMapper().toNotice(read(LIST_ROW), null, null);

        // Then: 코드로 지역을 정하고 원본 식별자는 이전 공고로 보지 않는다.
        assertEquals("2026120100053", notice.key().houseManageNo());
        assertEquals("SEOUL", notice.key().noticeNo());
        assertEquals("SEOUL", notice.region());
        assertEquals(LocalDate.of(2026, 12, 1), notice.noticeDate());
        assertEquals("https://example.test/presubscription/53", notice.officialUrl());
        assertNull(notice.sourceAddress());
        assertEquals("UNKNOWN", notice.housingClassification());
        assertTrue(notice.models().isEmpty());
        assertTrue(notice.schedules().isEmpty());
        assertTrue(notice.missingFields().isEmpty());
        assertEquals(HousingType.PUBLIC_SALE, notice.recruitment().housingType());
        assertEquals(RecruitmentType.MAIN, notice.recruitment().recruitmentType());
        assertEquals("2026120100053", notice.recruitment().lhPanId());
        assertNull(notice.recruitment().beforeSourceNoticeNo());
    }

    @Test
    void correctedNoticeKeepsOriginalPanIdAsBeforeSource() throws Exception {
        // Given: 원본 공고 아이디가 자기 아이디와 다른 정정공고 행.
        String row = LIST_ROW.replace("\"PAN_ID\":\"2026120100053\"", "\"PAN_ID\":\"2026120100054\"")
            .replace("[정정공고]", "");

        Notice notice = new LhPresubscriptionMapper().toNotice(read(row), null, null);

        assertEquals("2026120100054", notice.recruitment().lhPanId());
        assertEquals("2026120100053", notice.recruitment().beforeSourceNoticeNo());
    }

    @Test
    void detailAndSupplyProvideSchedulesAndModels() throws Exception {
        // Given: 사전청약 상세의 구분별 신청일시 범위와 공급 주택형 표본.
        JsonNode detail = read("""
                [{"dsSplScdl":[
                    {"HS_SBSC_ACP_TRG_CD_NM":"기관추천 특별공급","ACP_DTTM":"2026.12.16 10:00 ~ 2026.12.17 17:00",
                     "PZWR_ANC_DT":"2026.12.24"},
                    {"HS_SBSC_ACP_TRG_CD_NM":"일반공급(우선)","ACP_DTTM":"2026.12.18 10:00 ~ 2026.12.19 17:00",
                     "PZWR_ANC_DT":"2026.12.24"}]}]
                """);
        JsonNode supply = read("""
                [{"dsList01":[{"HTY_NM":"59A","RSDN_DDO_AR":"59.9","SIL_HSH_CNT":"120","TOT_HSH_CNT":"300"}]}]
                """);

        Notice notice = new LhPresubscriptionMapper().toNotice(read(LIST_ROW), detail, supply);

        assertEquals(3, notice.schedules().size());
        assertEquals("SPECIAL_RECEIPT_기관추천_특별공급", notice.schedules().get(0).key());
        assertEquals("SPECIAL_RECEIPT", notice.schedules().get(0).type());
        assertEquals(LocalDate.of(2026, 12, 16), notice.schedules().get(0).startsOn());
        assertEquals(LocalDate.of(2026, 12, 17), notice.schedules().get(0).endsOn());
        assertEquals("RECEIPT_일반공급_우선", notice.schedules().get(1).key());
        assertEquals("RECEIPT", notice.schedules().get(1).type());
        assertEquals(LocalDate.of(2026, 12, 18), notice.schedules().get(1).startsOn());
        assertEquals("WINNER", notice.schedules().get(2).key());
        assertEquals(LocalDate.of(2026, 12, 24), notice.schedules().get(2).startsOn());

        assertEquals(1, notice.models().size());
        var model = notice.models().getFirst();
        assertEquals("59A", model.name());
        assertEquals(0, new BigDecimal("59.9").compareTo(model.exclusiveAreaM2()));
        assertEquals(120, model.sourceSupplyCounts().get("SIL_HSH_CNT"));
        assertEquals(300, model.sourceSupplyCounts().get("TOT_HSH_CNT"));
    }

    @Test
    void reversedApplicationRangeIsSkippedButWinnerRemains() throws Exception {
        // Given: 신청일시 범위가 역전됐지만 발표일은 정상인 상세 표본.
        JsonNode detail = read("""
                [{"dsSplScdl":[
                    {"HS_SBSC_ACP_TRG_CD_NM":"일반공급(우선)","ACP_DTTM":"2026.12.19 10:00 ~ 2026.12.18 17:00",
                     "PZWR_ANC_DT":"2026.12.24"}]}]
                """);

        Notice notice = new LhPresubscriptionMapper().toNotice(read(LIST_ROW), detail, null);

        assertEquals(1, notice.schedules().size());
        assertEquals("WINNER", notice.schedules().getFirst().key());
        assertTrue(notice.missingFields().stream().anyMatch(f -> "ACP_DTTM/ACP_DTTM".equals(f.field())));
    }

    @Test
    void fallsBackToRegionNameAndUnknownType() throws Exception {
        // Given: 시도 코드가 비어 있고 유형명이 낯선 목록 행.
        String row = LIST_ROW.replace("\"CNP_CD\":\"11\"", "\"CNP_CD\":\"\"")
            .replace("\"전국\"", "\"경기도\"")
            .replace("일반형 공공분양주택", "알수없는유형");

        Notice notice = new LhPresubscriptionMapper().toNotice(read(row), null, null);

        assertEquals("GYEONGGI", notice.region());
        assertEquals(HousingType.UNKNOWN, notice.recruitment().housingType());
    }

    private static JsonNode read(String json) throws Exception {
        return JSON.readTree(json);
    }
}
