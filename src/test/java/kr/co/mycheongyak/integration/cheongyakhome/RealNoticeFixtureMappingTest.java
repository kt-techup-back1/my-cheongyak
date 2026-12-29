package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 문래 외 실제 공고 fixture({@code fixtures/real-notice-samples.json},
 * {@code fixtures/cheongyakhome-remaining-optional-sample.json})가 {@link CheongyakHomeMapper}에서
 * 국민주택·경기 PROVINCE·일부 일정 미공개·가상 UNKNOWN 코드·잔여세대 구조로 정확히 변환되는지 검증합니다(#239).
 *
 * <p>PR #405의 {@code CheongyakHomeFlowTest}는 수정하지 않고 별도 단위 테스트로 분리했습니다.
 */
class RealNoticeFixtureMappingTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final CheongyakHomeMapper mapper = new CheongyakHomeMapper();

    /**
     * 축 A(국민주택)·C(경기·PROVINCE)·D(특공 일정 및 유형별 세대수 미공개):
     * 수원당수지구 B-3블록 공공분양주택(2026000648) API 실응답 변환과 유형·분류·규제지역 매핑을 확인합니다.
     */
    @Test
    void mapsNationalGyeonggiProvinceNoticeWithoutSpecialSchedule() throws Exception {
        JsonNode fixture = loadJson("fixtures/real-notice-samples.json").required("suwonDangsuB3");
        Notice notice = mapper.toNotice(fixture.required("announcement"), toList(fixture.required("models")));

        assertThat(notice.key().houseManageNo()).isEqualTo("2026000648");
        assertThat(notice.key().noticeNo()).isEqualTo("2026000648");
        assertThat(notice.title()).isEqualTo("수원당수지구 B-3블록 공공분양주택");
        assertThat(notice.region()).isEqualTo("GYEONGGI");
        assertThat(notice.noticeDate()).isEqualTo(LocalDate.of(2026, 12, 18));
        assertThat(notice.housingClassification()).isEqualTo("NATIONAL");
        assertThat(notice.housingType()).isEqualTo(HousingType.UNKNOWN);
        assertThat(notice.regulatedArea().speculativeOverheated()).isEqualTo("N");
        assertThat(notice.regulatedArea().adjustmentArea()).isEqualTo("N");
        assertThat(notice.missingFields()).isEmpty();

        assertThat(notice.models()).hasSize(3);
        assertThat(notice.models().get(0).name()).isEqualTo("059.0000A");
        assertThat(notice.models().get(0).exclusiveAreaM2()).isEqualByComparingTo(new BigDecimal("59.0000"));
        assertThat(notice.models().get(0).topPriceWon()).isEqualTo(508_010_000L);
        assertThat(notice.models().get(0).specialHouseholdTotal()).isEqualTo(109);
        assertThat(notice.models().get(0).sourceSupplyCounts())
                .containsOnlyKeys("SUPLY_HSHLDCO")
                .containsEntry("SUPLY_HSHLDCO", 37);

        List<String> scheduleKeys = notice.schedules().stream().map(ScheduleSlot::key).toList();
        assertThat(scheduleKeys).containsExactlyInAnyOrder(
                "RECEIPT",
                "GENERAL_RANK1_LOCAL",
                "GENERAL_RANK1_PROVINCE",
                "GENERAL_RANK1_OTHER_AREA",
                "GENERAL_RANK2_LOCAL",
                "GENERAL_RANK2_PROVINCE",
                "GENERAL_RANK2_OTHER_AREA",
                "WINNER",
                "CONTRACT");
        assertThat(scheduleKeys).doesNotContain("SPECIAL_RECEIPT");

        ScheduleSlot rank1Province = notice.schedules().stream()
                .filter(slot -> "GENERAL_RANK1_PROVINCE".equals(slot.key()))
                .findFirst()
                .orElseThrow();
        assertThat(rank1Province.area()).isEqualTo("PROVINCE");
        assertThat(rank1Province.startsOn()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(rank1Province.endsOn()).isEqualTo(LocalDate.of(2026, 12, 29));
    }

    /**
     * 축 A 보강(가상 코드 UNKNOWN 범위):
     * APT API 실응답 134건에는 01(민영)·03(국민)만 존재하므로,
     * 가상 HOUSE_DTL_SECD 코드(99)의 분류는 UNKNOWN이 되고 유형은 정하지 않는지(null) 확인합니다.
     */
    @Test
    void mapsSyntheticUnknownHouseDtlSecdToUnknown() throws Exception {
        JsonNode root = loadJson("fixtures/real-notice-samples.json");
        String syntheticCode = root.required("syntheticUnknownHouseDtlSecd").required("HOUSE_DTL_SECD").asString();
        ObjectNode syntheticAnn = (ObjectNode) root.required("suwonDangsuB3").required("announcement").deepCopy();
        syntheticAnn.put("HOUSE_DTL_SECD", syntheticCode);

        Notice notice = mapper.toNotice(syntheticAnn, List.of());
        assertThat(notice.housingClassification()).isEqualTo("UNKNOWN");
        assertThat(notice.housingType()).isNull();
    }

    /**
     * 축 C(경기 성남)·E(실제 정정공고 사례):
     * 남한산성입구역 한신더휴 아르크엘(2026000610) API 실응답의 민영 분류·유형·규제지역·7개 주택형(15㎡~104㎡)을 확인합니다.
     */
    @Test
    void mapsGyeonggiPrivateCorrectedNoticeWithSevenModels() throws Exception {
        JsonNode fixture = loadJson("fixtures/real-notice-samples.json").required("namhansanseongArkL");
        Notice notice = mapper.toNotice(fixture.required("announcement"), toList(fixture.required("models")));

        assertThat(notice.key().houseManageNo()).isEqualTo("2026000610");
        assertThat(notice.region()).isEqualTo("GYEONGGI");
        assertThat(notice.housingClassification()).isEqualTo("PRIVATE");
        assertThat(notice.housingType()).isEqualTo(HousingType.PRIVATE_APT);
        assertThat(notice.regulatedArea().speculativeOverheated()).isEqualTo("Y");
        assertThat(notice.regulatedArea().adjustmentArea()).isEqualTo("Y");
        assertThat(notice.noticeDate()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(notice.models()).hasSize(7);
        assertThat(notice.models().get(0).exclusiveAreaM2()).isEqualByComparingTo(new BigDecimal("15.9900"));
        assertThat(notice.models().get(0).topPriceWon()).isEqualTo(195_400_000L);
        assertThat(notice.models().get(6).exclusiveAreaM2()).isEqualByComparingTo(new BigDecimal("104.9900"));
        assertThat(notice.models().get(6).topPriceWon()).isEqualTo(1_493_300_000L);
        assertThat(notice.schedules()).extracting(ScheduleSlot::key).containsExactlyInAnyOrder(
                "RECEIPT",
                "SPECIAL_RECEIPT",
                "GENERAL_RANK1_LOCAL",
                "GENERAL_RANK1_OTHER_AREA",
                "GENERAL_RANK2_LOCAL",
                "GENERAL_RANK2_OTHER_AREA",
                "WINNER",
                "CONTRACT");
    }

    /**
     * 축 B(잔여세대·임의공급)·C(경기 김포)·D(접수 1일·YYYYMMDD):
     * 기존 {@code fixtures/cheongyakhome-remaining-optional-sample.json}의 임의공급 표본(2026940275)을 확인합니다.
     */
    @Test
    void mapsOptionalSupplyFixtureWithCompactDatesCommasAndTrailingSpaceType() throws Exception {
        JsonNode optNode = loadJson("fixtures/cheongyakhome-remaining-optional-sample.json")
                .required("optionalSupply");
        Notice notice = mapper.toNotice(
                optNode.required("announcement"),
                toList(optNode.required("models")),
                new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                        RemainingSupplyKind.OPTIONAL_SUPPLY, null, null));

        assertThat(notice.key().houseManageNo()).isEqualTo("2026940275");
        assertThat(notice.region()).isEqualTo("GYEONGGI");
        assertThat(notice.noticeDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(notice.housingClassification()).isEqualTo("UNKNOWN");
        assertThat(notice.models()).hasSize(3);
        assertThat(notice.models().get(0).topPriceWon()).isEqualTo(758_400_000L);
        assertThat(notice.models().get(2).exclusiveAreaM2()).isEqualByComparingTo(new BigDecimal("105.9852"));
        assertThat(notice.schedules()).extracting(ScheduleSlot::key)
                .containsExactly("RECEIPT", "WINNER", "CONTRACT");
        assertThat(notice.schedules().get(0).startsOn()).isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(notice.schedules().get(0).endsOn()).isEqualTo(LocalDate.of(2026, 12, 23));
    }

    private static JsonNode loadJson(String relativePath) throws Exception {
        return JSON.readTree(Files.readString(Path.of(relativePath)));
    }

    private static List<JsonNode> toList(JsonNode arrayNode) {
        List<JsonNode> list = new ArrayList<>();
        arrayNode.forEach(list::add);
        return list;
    }
}
