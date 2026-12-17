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
 * 공고 지문(내용이 바뀌었는지 비교하는 해시) 계산 규칙의 단위 테스트입니다(ERD 2절, #64).
 * 지문이 같으면 "변경 없음", 다르면 정정으로 봅니다.
 */
class NoticeFingerprintTest {
    /** 목록 순서만 바뀐 재수집을 정정으로 오해하지 않는지 확인합니다. */
    @Test
    void sameContentWithDifferentListOrderYieldsSameFingerprint() {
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

        assertThat(NoticeFingerprint.of(left)).isEqualTo(NoticeFingerprint.of(right));
    }

    /** "원천에 지역 코드가 없음(null)"과 "빈 목록"은 다른 내용으로 보는지 확인합니다. */
    @Test
    void nullHousingAreaCodesDifferFromEmptyList() {
        Notice absent = notice(null, List.of(model("01", "A")), List.of(), List.of());
        Notice empty = notice(List.of(), List.of(model("01", "A")), List.of(), List.of());

        assertThat(NoticeFingerprint.of(absent)).isNotEqualTo(NoticeFingerprint.of(empty));
    }

    /** 전용면적 84.90과 84.9를 같은 값으로 보는지 확인합니다. */
    @Test
    void bigDecimalTrailingZerosDoNotChangeFingerprint() {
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

        assertThat(NoticeFingerprint.of(withTrailingZero))
                .isEqualTo(NoticeFingerprint.of(withoutTrailingZero));
    }

    /** 접수 시작일 하나만 바뀌어도 정정으로 잡아내는지 확인합니다. */
    @Test
    void changingOneFieldChangesFingerprint() {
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

        assertThat(NoticeFingerprint.of(original)).isNotEqualTo(NoticeFingerprint.of(corrected));
        assertThat(NoticeFingerprint.of(original)).hasSize(64);
    }

    /** 일반공급 일정은 공급 유형이 비어 있어도 "일반"으로 적은 것과 같게 보는지 확인합니다. */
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

    /** 일반공급이 아닌 일정은 공급 유형이 비었을 때와 있을 때를 다르게 보는지 확인합니다. */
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
