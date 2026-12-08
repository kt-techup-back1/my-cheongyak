package kr.co.mycheongyak.housing.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 공고 상세 API의 응답 모양(DTO)입니다. 필드 이름과 구조는 OpenAPI의 {@code AnnouncementDetail} 스키마와 1:1로 같습니다.
 *
 * <h2>청약 도메인 용어로 읽기</h2>
 * <pre>
 *   공고(Announcement) 1건 ─┬─ 단지(Complex) 0..N ── 주택형(HousingModel) 0..N ── 공급별 세대 수(Quantity)
 *                          ├─ 단지에 연결되지 않은 주택형(unassignedHousingModels)
 *                          ├─ 공급 방식(Supply): GENERAL(일반공급), NEWLYWED(신혼부부 특별공급) …
 *                          ├─ 일정(Schedule): 1순위 접수, 2순위 접수, 당첨자 발표, 계약 …
 *                          └─ 누락 필드(MissingField): 원천에서 받지 못한 항목과 이유
 * </pre>
 * <ul>
 *   <li><b>공고</b>: 입주자모집공고 1건(예: 해링턴 플레이스 문래, 공고일 2026-11-13).</li>
 *   <li><b>주택형</b>: 84A·84B처럼 전용면적·구조가 같은 집의 종류. 전용면적은 자격 판정(예치금 기준)에 쓰입니다.</li>
 *   <li><b>공급 방식</b>: 같은 주택형도 일반공급·특별공급(신혼부부·생애최초 등)으로 나뉘어 세대 수가 따로 배정됩니다.
 *       일반/특별 구분은 세부 유형({@code type})에서 파생합니다.</li>
 * </ul>
 *
 * <h2>null, 0, 누락은 서로 다른 뜻입니다</h2>
 * <ul>
 *   <li>{@code householdCount = 0} + {@code status = CONFIRMED}: 원천에서 "0세대"로 확인됨.</li>
 *   <li>{@code householdCount = null} + {@code status = SOURCE_EMPTY}: 원천에 값이 비어 있음(0으로 단정하면 안 됨).</li>
 *   <li>{@code householdCount = null} + {@code status = UNVERIFIED_MAPPING}: 원천 값은 있지만 어떤 공급인지 연결을 확인하지 못함.</li>
 *   <li>{@code missingFields}: 공고 단위로 받지 못한 필드와 이유.</li>
 * </ul>
 * 이 구분을 지우고 모두 0으로 바꾸면, 실제로는 공급이 있는데 "공급 없음"으로 안내하는 잘못이 생깁니다.
 *
 * <h2>record 문법</h2>
 * {@code record}는 값만 담는 불변(immutable) 객체입니다. 만든 뒤에는 필드를 바꿀 수 없으므로, 조립이 끝난 응답이
 * 중간에 다른 코드에 의해 바뀌는 실수를 막습니다. Jackson이 각 필드를 JSON 속성으로 직렬화합니다.
 *
 * <p>위치 이유: 서비스({@code application})가 만들고 Controller({@code web})가 반환하므로 application 패키지에 둡니다.
 * web 패키지에 두면 application → web 의존이 생겨 {@code ArchitectureTest}가 실패합니다.
 */
public record AnnouncementDetail(String id, String title, String region, LocalDate noticeDate, String officialUrl,
        String sourceStatus, List<String> supplyTypes, OffsetDateTime updatedAt, long announcementRevision,
        OffsetDateTime lastSeenAt, String noticeAddress, String cancellationNoticeUrl, List<Complex> complexes,
        List<HousingModel> unassignedHousingModels, List<Supply> supplies, List<Schedule> schedules,
        List<MissingField> missingFields) {
    /**
     * 단지. associationStatus는 단지 연결의 근거 수준입니다. NOTICE_GROUP은 공고 하나를 한 단지로 자동 묶은 상태,
     * VERIFIED는 원천 단지 식별자나 공식 단일 단지 근거를 확인한 상태입니다(ERD 2절). 소속이 불명확한 주택형은
     * 단지에 넣지 않고 unassignedHousingModels에 둡니다.
     */
    public record Complex(String id, String name, String address, String associationStatus,
                          List<HousingModel> housingModels) { }

    /** 주택형. 숫자 값은 원천에 없으면 null이며 0으로 채우지 않습니다. */
    public record HousingModel(String id, String name, BigDecimal exclusiveAreaM2, Long topPriceWon,
                               Integer specialHouseholdTotal, List<Quantity> supplyQuantities) { }

    /** 주택형 × 공급 방식별 세대 수와 그 값의 확인 상태(CONFIRMED / SOURCE_EMPTY / UNVERIFIED_MAPPING). */
    public record Quantity(String supplyId, Integer householdCount, String status) { }

    /** 공급 방식. 자격 분석 요청 주소의 {@code supplyId}가 이 ID입니다. */
    public record Supply(String id, String type) { }

    /** 일정. 같은 1순위 접수라도 해당지역·기타지역 날짜가 다르면 별도 슬롯입니다. supplyId가 null이면 공통 일정입니다. */
    public record Schedule(String id, String supplyId, String type, LocalDate startsOn, LocalDate endsOn, String area) { }

    /** 원천에서 받지 못한 필드 이름과 원인. */
    public record MissingField(String field, String cause) { }
}
