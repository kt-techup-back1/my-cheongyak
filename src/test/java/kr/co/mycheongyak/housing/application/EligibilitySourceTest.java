package kr.co.mycheongyak.housing.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 주택 유형 항목을 추가한 뒤에도 옛 13·14개 인자 생성자가 같은 의미로 동작하는지 확인합니다. */
class EligibilitySourceTest {
    private static final EligibilitySource.Recruitment REMAINING = new EligibilitySource.Recruitment(
            EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.UNKNOWN);

    /** 옛 생성자로 만든 데이터는 모집 유형이 그대로이고 주택 유형은 UNKNOWN인지 확인합니다. */
    @Test
    void legacyConstructorsKeepRecruitmentAndDefaultHousingTypeToUnknown() {
        var v1 = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "PRIVATE", null, 2, "GENERAL",
                null, List.of());
        var v3 = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "PRIVATE", null, 2, "GENERAL",
                null, List.of(), REMAINING);

        assertThat(v1.recruitment().type()).isEqualTo(EligibilitySource.RecruitmentType.MAIN);
        assertThat(v1.housingType()).isEqualTo(AnnouncementImportService.HousingType.UNKNOWN);
        assertThat(v3.recruitment()).isEqualTo(REMAINING);
        assertThat(v3.housingType()).isEqualTo(AnnouncementImportService.HousingType.UNKNOWN);
    }

    /** 넘긴 주택 유형은 유지하고, 없으면(null) UNKNOWN인지 확인합니다. */
    @Test
    void housingTypeIsKeptAndNullMeansUnknown() {
        var typed = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "NATIONAL", null, 2, "GENERAL",
                null, List.of(), REMAINING, AnnouncementImportService.HousingType.HAPPY_RENTAL);
        var missing = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "NATIONAL", null, 2, "GENERAL",
                null, List.of(), REMAINING, null);

        assertThat(typed.housingType()).isEqualTo(AnnouncementImportService.HousingType.HAPPY_RENTAL);
        assertThat(missing.housingType()).isEqualTo(AnnouncementImportService.HousingType.UNKNOWN);
    }

    /** 원천 Y·N만 규제 여부로 읽고, 값이 없거나 모르는 코드는 "규제 아님"이 아니라 UNKNOWN인지 확인합니다. */
    @ParameterizedTest
    @CsvSource({"Y,REGULATED", "N,NOT_REGULATED", ",UNKNOWN", "S,UNKNOWN", "y,UNKNOWN"})
    void onlyDocumentedSourceValuesDecideRegulation(String sourceValue, EligibilitySource.RegulationStatus expected) {
        assertThat(EligibilitySource.RegulationStatus.fromSource(sourceValue)).isEqualTo(expected);
    }

    /** 규제지역 정보를 넘기지 않으면 두 값 모두 UNKNOWN인지 확인합니다. */
    @Test
    void missingRegulatedAreaMeansUnknown() {
        var legacy = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "PRIVATE", null, 2, "GENERAL",
                null, List.of(), REMAINING, AnnouncementImportService.HousingType.PRIVATE_APT);
        var missing = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "PRIVATE", null, 2, "GENERAL",
                null, List.of(), REMAINING, AnnouncementImportService.HousingType.PRIVATE_APT, null);

        assertThat(legacy.regulatedArea()).isEqualTo(new EligibilitySource.RegulatedArea(
                EligibilitySource.RegulationStatus.UNKNOWN, EligibilitySource.RegulationStatus.UNKNOWN));
        assertThat(missing.regulatedArea()).isEqualTo(legacy.regulatedArea());
    }
}
