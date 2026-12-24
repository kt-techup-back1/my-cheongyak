package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * 정규화된 공고({@link Notice})의 내용 지문(SHA-256 16진수)을 생성함(ERD 2절).
 *
 * <p>청약홈 API 응답에는 수정 여부나 수정일 필드가 없어, 새로 수집한 공고의 내용 지문과
 * DB에 저장된 기존 지문을 비교해 정정 여부를 판별함.
 * {@link AnnouncementImportService}에서 호출하며, 수집 시각·상태 값은 포함하지 않음.
 * 규제지역 값도 제외함. 넣으면 기존 공고에 값이 처음 채워질 때 전체 revision이 오르므로 수집 서비스가 따로 비교함(#330).
 */
final class NoticeFingerprint {
    private NoticeFingerprint() {
    }

    /**
     * 공고 내용 필드를 정렬·정규화해 64자리 SHA-256 16진수 지문을 반환함(ERD 2절).
     *
     * @param notice 정규화된 공고 1건
     * @return 64자리 SHA-256 16진수 지문 문자열
     */
    static String of(Notice notice) {
        StringBuilder sb = new StringBuilder();
        appendBasicFields(sb, notice);
        appendAreaCodes(sb, notice.housingAreaCodes());
        appendModels(sb, notice.models(), notice.complexes() != null);
        appendSchedules(sb, notice.schedules());
        appendMissingFields(sb, notice.missingFields());
        return sha256Hex(sb.toString());
    }

    /**
     * 공고 기본 정보를 직렬화함.
     * 정정공고 시 공고명·공고일·공식 링크 변경이나 지역·공급주소·주택 분류 오기 수정을 감지함.
     */
    private static void appendBasicFields(StringBuilder sb, Notice notice) {
        appendValue(sb, notice.title());
        appendValue(sb, notice.region());
        appendValue(sb, notice.noticeDate() == null ? null : notice.noticeDate().toString());
        appendValue(sb, notice.officialUrl());
        appendValue(sb, notice.sourceAddress());
        appendValue(sb, notice.housingClassification());
        if (notice.recruitment() != null) {
            var metadata = notice.recruitment();
            appendValue(sb, metadata.housingType().name());
            appendValue(sb, metadata.recruitmentType().name());
            appendValue(sb, metadata.remainingSupplyKind() == null ? null : metadata.remainingSupplyKind().name());
            appendValue(sb, metadata.beforeSourceNoticeNo());
            appendValue(sb, metadata.lhPanId());
        }
    }

    /**
     * 주택건설지역 코드를 정렬해 직렬화함.
     * 자격 판정의 지역 우선순위 입력값이며, null(원천 없음)과 빈 목록을 구분함.
     */
    private static void appendAreaCodes(StringBuilder sb, List<String> housingAreaCodes) {
        if (housingAreaCodes == null) {
            sb.append("null;");
            return;
        }
        List<String> sortedCodes = housingAreaCodes.stream()
                .sorted(Comparator.nullsFirst(Comparator.naturalOrder()))
                .toList();
        sb.append("list:").append(sortedCodes.size()).append('[');
        for (String code : sortedCodes) {
            appendValue(sb, code);
        }
        sb.append("];");
    }

    /**
     * 주택형 목록을 모델 번호 순으로 정렬해 직렬화함.
     * 전용면적·분양가·공급 유형별 세대 수 정정 및 주택형 추가·제외를 감지함.
     * 전용면적은 소수점 끝 0을 제거해(예: 84.90과 84.9) 같은 값으로 취급함.
     */
    private static void appendModels(StringBuilder sb, List<Model> models, boolean explicitComplexes) {
        List<Model> sortedModels = models.stream()
                .sorted(Comparator.comparing(Model::modelKey, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        sb.append("models:").append(sortedModels.size()).append('[');
        if (explicitComplexes) {
            sb.append("model-link-v1:");
        }
        for (Model model : sortedModels) {
            if (explicitComplexes) {
                appendValue(sb, model.modelKey());
                appendValue(sb, model.complexKey());
            }
            appendValue(sb, model.modelNo());
            appendValue(sb, model.name());
            appendValue(sb, model.exclusiveAreaM2() == null
                    ? null
                    : model.exclusiveAreaM2().stripTrailingZeros().toPlainString());
            appendValue(sb, model.topPriceWon() == null ? null : model.topPriceWon().toString());
            appendValue(sb, model.specialHouseholdTotal() == null ? null : model.specialHouseholdTotal().toString());
            appendSupplyCounts(sb, model.sourceSupplyCounts());
        }
        sb.append("];");
    }

    /**
     * 주택형별 원천 공급 수량 맵을 키 순으로 정렬해 직렬화함.
     * null(미확인)과 0(배정 없음)을 구분함(ERD 2절).
     */
    private static void appendSupplyCounts(StringBuilder sb, Map<String, Integer> sourceSupplyCounts) {
        List<Map.Entry<String, Integer>> sortedCounts = sourceSupplyCounts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        sb.append("counts:").append(sortedCounts.size()).append('[');
        for (Map.Entry<String, Integer> entry : sortedCounts) {
            appendValue(sb, entry.getKey());
            appendValue(sb, entry.getValue() == null ? null : entry.getValue().toString());
        }
        sb.append("];");
    }

    /**
     * 일정 목록을 일정 키 순으로 정렬해 직렬화함.
     * 접수·당첨·계약일 정정이나 일정 슬롯 추가·제외를 감지함.
     */
    private static void appendSchedules(StringBuilder sb, List<ScheduleSlot> schedules) {
        List<ScheduleSlot> sortedSchedules = schedules.stream()
                .sorted(Comparator.comparing(ScheduleSlot::key, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        sb.append("schedules:").append(sortedSchedules.size()).append('[');
        for (ScheduleSlot slot : sortedSchedules) {
            appendValue(sb, slot.key());
            // supply_id가 없으면 DB 복원 시 supplyType이 null이 될 수 있어 event_key 관례로 동일 의미를 맞춤.
            appendValue(sb, scheduleSupplyTypeForFingerprint(slot));
            appendValue(sb, slot.type());
            appendValue(sb, slot.area());
            appendValue(sb, slot.startsOn() == null ? null : slot.startsOn().toString());
            appendValue(sb, slot.endsOn() == null ? null : slot.endsOn().toString());
        }
        sb.append("];");
    }

    /**
     * 일정 공급 유형. 명시값이 없고 event_key가 GENERAL_이면 GENERAL로 본다.
     */
    private static String scheduleSupplyTypeForFingerprint(ScheduleSlot slot) {
        if (slot.supplyType() != null && !slot.supplyType().isBlank()) {
            return slot.supplyType();
        }
        String key = slot.key();
        if (key != null && key.startsWith("GENERAL_")) {
            return "GENERAL";
        }
        return null;
    }

    /**
     * 누락 필드 목록을 필드·사유 순으로 정렬해 직렬화함.
     * 이전 수집에서 비어 있거나 해석 실패했던 원천 값이 채워지거나 새로 누락된 경우를 감지함.
     */
    private static void appendMissingFields(StringBuilder sb, List<MissingField> missingFields) {
        List<MissingField> sortedMissing = missingFields.stream()
                .sorted(Comparator.comparing(MissingField::field, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(MissingField::cause, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        sb.append("missing:").append(sortedMissing.size()).append('[');
        for (MissingField missing : sortedMissing) {
            appendValue(sb, missing.field());
            appendValue(sb, missing.cause());
        }
        sb.append("];");
    }

    /**
     * 문자열 길이를 접두사로 붙여 직렬화함.
     * 단순 구분자만 쓰면 값 안에 구분자가 들어 있을 때 경계가 겹칠 수 있고, null과 빈 문자열을 구분하기 위해 사용함.
     */
    private static void appendValue(StringBuilder sb, String value) {
        if (value == null) {
            sb.append("null;");
        } else {
            sb.append(value.length()).append(':').append(value).append(';');
        }
    }

    /**
     * 정규화된 문자열을 UTF-8 바이트로 변환해 SHA-256 16진수 문자열로 해시함.
     *
     * @throws IllegalStateException JVM에 SHA-256 알고리즘이 없는 경우
     */
    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
