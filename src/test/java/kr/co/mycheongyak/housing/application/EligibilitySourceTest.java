package kr.co.mycheongyak.housing.application;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** G4-FINAL-02: 주택 유형 추가 후에도 기존 13·14개 인자 생성자가 같은 의미로 동작하는지 확인합니다. */
class EligibilitySourceTest {
    private static final EligibilitySource.Recruitment REMAINING = new EligibilitySource.Recruitment(
            EligibilitySource.RecruitmentType.REMAINING, EligibilitySource.RemainingSupplyKind.UNKNOWN);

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

    @Test
    void housingTypeIsKeptAndNullMeansUnknown() {
        var typed = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "NATIONAL", null, 2, "GENERAL",
                null, List.of(), REMAINING, AnnouncementImportService.HousingType.HAPPY_RENTAL);
        var missing = new EligibilitySource(1, 1, null, null, null, "SEOUL", "ACTIVE", "NATIONAL", null, 2, "GENERAL",
                null, List.of(), REMAINING, null);

        assertThat(typed.housingType()).isEqualTo(AnnouncementImportService.HousingType.HAPPY_RENTAL);
        assertThat(missing.housingType()).isEqualTo(AnnouncementImportService.HousingType.UNKNOWN);
    }
}
