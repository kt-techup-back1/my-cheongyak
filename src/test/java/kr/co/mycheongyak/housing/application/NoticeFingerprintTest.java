package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NoticeFingerprint 정규화·해시 규칙 단위 테스트(ERD 2절, #64).
 */
class NoticeFingerprintTest {
    @Test
    void sameContentWithDifferentListOrderYieldsSameFingerprint() {
        // Given: 모델·일정·지역코드·누락필드 순서만 다른 두 Notice
        Notice left = notice(
                List.of("11", "41"),
                List.of(model("02", "B"), model("01", "A")),
                List.of(schedule("B"), schedule("A")),
                List.of(new MissingField("b", "2"), new MissingField("a", "1")));
        Notice right = notice(
                List.of("41", "11"),
                List.of(model("01", "A"), model("02", "B")),
                List.of(schedule("A"), schedule("B")),
                List.of(new MissingField("a", "1"), new MissingField("b", "2")));

        // When / Then: 정렬 후 해시하므로 지문이 같음
        assertThat(NoticeFingerprint.of(left)).isEqualTo(NoticeFingerprint.of(right));
    }

    @Test
    void nullHousingAreaCodesDifferFromEmptyList() {
        // Given: housingAreaCodes null(원천 없음)과 빈 목록은 의미가 다름
        Notice absent = notice(null, List.of(model("01", "A")), List.of(), List.of());
        Notice empty = notice(List.of(), List.of(model("01", "A")), List.of(), List.of());

        // When / Then
        assertThat(NoticeFingerprint.of(absent)).isNotEqualTo(NoticeFingerprint.of(empty));
    }

    @Test
    void bigDecimalTrailingZerosDoNotChangeFingerprint() {
        // Given: 전용면적 84.90과 84.9는 같은 값으로 정규화함
        Notice withTrailingZero = notice(
                null,
                List.of(new Model("01", "084.90A", new BigDecimal("84.90"), 1L, null, Map.of())),
                List.of(),
                List.of());
        Notice withoutTrailingZero = notice(
                null,
                List.of(new Model("01", "084.90A", new BigDecimal("84.9"), 1L, null, Map.of())),
                List.of(),
                List.of());

        // When / Then
        assertThat(NoticeFingerprint.of(withTrailingZero))
                .isEqualTo(NoticeFingerprint.of(withoutTrailingZero));
    }

    @Test
    void changingOneFieldChangesFingerprint() {
        // Given: 일정 시작일만 다른 Notice
        Notice original = notice(
                null,
                List.of(model("01", "A")),
                List.of(new ScheduleSlot(
                        "PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))),
                List.of());
        Notice corrected = notice(
                null,
                List.of(model("01", "A")),
                List.of(new ScheduleSlot(
                        "PRIORITY_1_RECEIPT:LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 25))),
                List.of());

        // When / Then
        assertThat(NoticeFingerprint.of(original)).isNotEqualTo(NoticeFingerprint.of(corrected));
        assertThat(NoticeFingerprint.of(original)).hasSize(64);
    }

    @Test
    void generalEventKeyWithNullSupplyTypeMatchesExplicitGeneral() {
        Notice withExplicit = notice(
                null,
                List.of(model("01", "A")),
                List.of(new ScheduleSlot(
                        "GENERAL_RANK1_LOCAL", "GENERAL", "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))),
                List.of());
        Notice withNullSupplyType = notice(
                null,
                List.of(model("01", "A")),
                List.of(new ScheduleSlot(
                        "GENERAL_RANK1_LOCAL", null, "PRIORITY_1_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))),
                List.of());

        assertThat(NoticeFingerprint.of(withExplicit)).isEqualTo(NoticeFingerprint.of(withNullSupplyType));
    }

    @Test
    void nonGeneralEventKeyWithNullSupplyTypeDoesNotMatchExplicitType() {
        Notice withExplicit = notice(
                null,
                List.of(model("01", "A")),
                List.of(new ScheduleSlot(
                        "SPECIAL_RECEIPT", "SPECIAL", "SPECIAL_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))),
                List.of());
        Notice withNullSupplyType = notice(
                null,
                List.of(model("01", "A")),
                List.of(new ScheduleSlot(
                        "SPECIAL_RECEIPT", null, "SPECIAL_RECEIPT", "LOCAL",
                        LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 24))),
                List.of());

        assertThat(NoticeFingerprint.of(withExplicit)).isNotEqualTo(NoticeFingerprint.of(withNullSupplyType));
    }

    private static Notice notice(List<String> areaCodes, List<Model> models, List<ScheduleSlot> schedules,
                                 List<MissingField> missingFields) {
        return new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/notice",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                areaCodes == null ? null : new ArrayList<>(areaCodes),
                new ArrayList<>(models),
                new ArrayList<>(schedules),
                new ArrayList<>(missingFields));
    }

    private static Model model(String modelNo, String name) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("SUPLY_HSHLDCO", 51);
        return new Model(modelNo, name, new BigDecimal("84.9409"), 1_827_000_000L, 0, counts);
    }

    private static ScheduleSlot schedule(String keySuffix) {
        return new ScheduleSlot(
                "PRIORITY_1_RECEIPT:" + keySuffix,
                "GENERAL",
                "PRIORITY_1_RECEIPT",
                "LOCAL",
                LocalDate.of(2026, 11, 24),
                LocalDate.of(2026, 11, 24));
    }
}
