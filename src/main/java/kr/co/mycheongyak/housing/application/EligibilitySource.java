package kr.co.mycheongyak.housing.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 공고 도메인이 자격 분석 도메인에 넘겨 주는 "분석 재료" 묶음입니다({@code AnnouncementQueryService.requireEligibilitySource}의 반환값).
 *
 * <h2>왜 Entity 대신 이 record를 넘기나요?</h2>
 * 자격 분석 코드가 공고 Entity를 직접 받으면 공고 테이블 구조에 묶이고, 트랜잭션 밖에서 지연 로딩 오류가 날 수 있습니다.
 * 필요한 값만 담은 불변 record를 계약으로 정하면, 두 팀원이 서로의 내부 구현과 무관하게 병렬로 개발할 수 있습니다.
 *
 * <h2>주요 필드의 의미</h2>
 * <ul>
 *   <li>{@code revision}: 공고 버전. 판정 결과에 함께 돌려주며, 같은 입력·같은 revision·같은 규칙이면 결과가 같아야 합니다(NFR-03).</li>
 *   <li>{@code noticeFingerprint}: 판정에 영향을 주는 공고 내용으로 만든 지문. 정정공고로 내용이 바뀌었는지 알아냅니다.</li>
 *   <li>{@code noticeDate}: 공고 기준일. 나이·거주 기간을 이 날짜 기준으로 계산합니다(문래 예: 2026-11-13).</li>
 *   <li>{@code sourceStatus}: ACTIVE / MISSING_UNCONFIRMED / CANCELED_CONFIRMED. 취소 확정 공고는 분석 사유가 NOTICE_CANCELED입니다.</li>
 *   <li>{@code housingClassification}: PRIVATE(민영) / NATIONAL(국민) / UNKNOWN. 첫 통합의 민영 규칙은 PRIVATE에만 적용합니다.</li>
 *   <li>{@code housingAreaCodes}: 공고의 주택건설지역 코드. 근거가 없으면 null이며, 빈 목록과 구별합니다.</li>
 *   <li>{@code model}: 요청에서 주택형을 선택하지 않으면 null입니다.</li>
 *   <li>{@code housingType}: 공고의 주택 유형 8종(후보 조회 {@code CandidateNotice}와 같은 타입). 확인하지 못했으면 UNKNOWN입니다.</li>
 *   <li>{@code regulatedArea}: 투기과열지구·조정대상지역 여부. 값이 없거나 모르는 코드면 UNKNOWN이며 "규제 아님"과 구별합니다.</li>
 * </ul>
 *
 * <h2>compact 생성자의 방어 복사</h2>
 * {@code List.copyOf}는 수정할 수 없는 새 목록을 만듭니다. 호출자가 원래 목록을 나중에 바꿔도 이 record의 값은
 * 바뀌지 않습니다. 단, {@code housingAreaCodes}는 "근거 없음(null)"을 보존해야 하므로 null이면 그대로 둡니다.
 */
public record EligibilitySource(long announcementId, long revision, String noticeFingerprint,
                                LocalDate noticeDate, String officialUrl, String region, String sourceStatus,
                                String housingClassification, List<String> housingAreaCodes, long supplyId,
                                String supplyType, Model model, List<Schedule> schedules,
                                Recruitment recruitment, AnnouncementImportService.HousingType housingType,
                                RegulatedArea regulatedArea, SupplyQuantity supplyQuantity) {
    public EligibilitySource {
        if (model != null) {
            supplyQuantity = SupplyQuantity.of(model.quantityStatus(), model.householdCount());
        } else if (supplyQuantity == null) {
            supplyQuantity = SupplyQuantity.UNKNOWN;
        }
        housingAreaCodes = housingAreaCodes == null ? null : List.copyOf(housingAreaCodes);
        schedules = List.copyOf(schedules);
        housingType = housingType == null ? AnnouncementImportService.HousingType.UNKNOWN : housingType;
        regulatedArea = regulatedArea == null
                ? new RegulatedArea(RegulationStatus.UNKNOWN, RegulationStatus.UNKNOWN) : regulatedArea;
    }

    public EligibilitySource(long announcementId, long revision, String noticeFingerprint, LocalDate noticeDate,
                             String officialUrl, String region, String sourceStatus, String housingClassification,
                             List<String> housingAreaCodes, long supplyId, String supplyType, Model model,
                             List<Schedule> schedules, Recruitment recruitment,
                             AnnouncementImportService.HousingType housingType, RegulatedArea regulatedArea) {
        this(announcementId, revision, noticeFingerprint, noticeDate, officialUrl, region, sourceStatus,
                housingClassification, housingAreaCodes, supplyId, supplyType, model, schedules, recruitment,
                housingType, regulatedArea, SupplyQuantity.UNKNOWN);
    }

    public boolean confirmedZeroQuantity() {
        return supplyQuantity == SupplyQuantity.ZERO;
    }

    /** 선택한 주택형의 수량 또는 주택형을 생략한 공급 전체의 배정 여부. */
    public enum SupplyQuantity {
        POSITIVE, ZERO, UNKNOWN;

        static SupplyQuantity of(String status, Integer count) {
            if (!"CONFIRMED".equals(status) || count == null || count < 0) {
                return UNKNOWN;
            }
            return count == 0 ? ZERO : POSITIVE;
        }
    }

    /** 규제지역 정보가 없는 기존 호출은 두 값 모두 UNKNOWN으로 둡니다. */
    public EligibilitySource(long announcementId, long revision, String noticeFingerprint, LocalDate noticeDate,
                             String officialUrl, String region, String sourceStatus, String housingClassification,
                             List<String> housingAreaCodes, long supplyId, String supplyType, Model model,
                             List<Schedule> schedules, Recruitment recruitment,
                             AnnouncementImportService.HousingType housingType) {
        this(announcementId, revision, noticeFingerprint, noticeDate, officialUrl, region, sourceStatus,
                housingClassification, housingAreaCodes, supplyId, supplyType, model, schedules, recruitment,
                housingType, null);
    }

    /** 주택 유형이 없는 기존 호출은 UNKNOWN으로 둡니다. */
    public EligibilitySource(long announcementId, long revision, String noticeFingerprint, LocalDate noticeDate,
                             String officialUrl, String region, String sourceStatus, String housingClassification,
                             List<String> housingAreaCodes, long supplyId, String supplyType, Model model,
                             List<Schedule> schedules, Recruitment recruitment) {
        this(announcementId, revision, noticeFingerprint, noticeDate, officialUrl, region, sourceStatus,
                housingClassification, housingAreaCodes, supplyId, supplyType, model, schedules, recruitment,
                AnnouncementImportService.HousingType.UNKNOWN);
    }

    /** 기존 v1 호출은 V3 이전과 같은 본청약 입력을 사용합니다. */
    public EligibilitySource(long announcementId, long revision, String noticeFingerprint, LocalDate noticeDate,
                             String officialUrl, String region, String sourceStatus, String housingClassification,
                             List<String> housingAreaCodes, long supplyId, String supplyType, Model model,
                             List<Schedule> schedules) {
        this(announcementId, revision, noticeFingerprint, noticeDate, officialUrl, region, sourceStatus,
                housingClassification, housingAreaCodes, supplyId, supplyType, model, schedules,
                new Recruitment(RecruitmentType.MAIN, null));
    }

    /** 잔여세대는 세부 유형을 반드시 가지고, 확인되지 않은 세부 유형은 UNKNOWN으로 표현합니다. */
    public record Recruitment(RecruitmentType type, RemainingSupplyKind remainingSupplyKind) {
        public Recruitment {
            if (type == null || (type == RecruitmentType.REMAINING) != (remainingSupplyKind != null)) {
                throw new IllegalArgumentException("모집 유형과 잔여세대 세부 유형의 조합이 올바르지 않습니다.");
            }
        }
    }

    public enum RecruitmentType {
        MAIN, REMAINING, UNKNOWN
    }

    public enum RemainingSupplyKind {
        POST_UNRANKED, OPTIONAL_SUPPLY, ILLEGAL_RESUPPLY, UNKNOWN
    }

    /** 공고가 표시한 투기과열지구·조정대상지역 여부. 두 지정은 서로 독립이라 따로 전달합니다. */
    public record RegulatedArea(RegulationStatus speculativeOverheated, RegulationStatus adjustmentArea) {
        public RegulatedArea {
            java.util.Objects.requireNonNull(speculativeOverheated);
            java.util.Objects.requireNonNull(adjustmentArea);
        }
    }

    /** UNKNOWN은 원천에 값이 없거나 모르는 코드인 경우입니다. "규제 아님"으로 간주하지 않습니다. */
    public enum RegulationStatus {
        REGULATED, NOT_REGULATED, UNKNOWN;

        /** 청약홈 명세의 Y·N만 해석합니다. */
        static RegulationStatus fromSource(String value) {
            return switch (value) {
                case "Y" -> REGULATED;
                case "N" -> NOT_REGULATED;
                case null, default -> UNKNOWN;
            };
        }
    }

    /** 선택한 주택형. 전용면적은 예치금 기준 구간을, quantityStatus는 세대 수 값의 확인 상태를 판단하는 데 씁니다. */
    public record Model(long id, BigDecimal exclusiveAreaM2, Integer householdCount, String quantityStatus) { }

    /** 해당 공급의 접수 일정. 근거가 확인된 일정만 넣습니다. */
    public record Schedule(long id, String type, LocalDate startsOn, LocalDate endsOn, String area) { }
}
