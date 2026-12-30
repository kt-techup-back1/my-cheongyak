package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * DB의 {@code announcement} 테이블 한 행을 Java 객체로 표현한 JPA Entity입니다(공고 1건).
 *
 * <h2>ORM·JPA·Hibernate란?</h2>
 * DB는 표(테이블)로, Java는 객체로 데이터를 다룹니다. 둘 사이를 자동으로 번역해 주는 기술을 ORM이라고 하며,
 * JPA는 Java의 ORM 표준 규칙, Hibernate는 그 규칙을 실제로 구현한 라이브러리입니다.
 * {@code repository.findById(1024)}를 호출하면 Hibernate가 {@code select ... from announcement where id = ?} SQL을
 * 만들어 실행하고, 결과 행을 이 클래스의 객체로 채워 줍니다.
 *
 * <h2>이 클래스의 설계 선택</h2>
 * <ul>
 *   <li><b>쓰기는 수집 기능만</b>: setter 대신 {@code applyContent·applyState·markSeen}을 두며 값만 옮깁니다. 언제 revision을 올리고
 *       상태를 바꿀지는 {@code AnnouncementImportService}가 정합니다. 연관 목록은 {@code insertable = false, updatable = false}라
 *       읽기 전용이며, 하위 행은 각자의 Repository로 저장합니다.</li>
 *   <li><b>{@code protected} 기본 생성자</b>: JPA가 DB 값을 채울 빈 객체를 만들 때 사용합니다. 외부 코드가 반쯤 빈 공고를 만들지 못하게 protected로 둡니다.</li>
 *   <li><b>일부 열만 매핑</b>: 택지 원천값 열(large_scale_site 등)은 아직 쓰는 기능이 없어 매핑하지 않았습니다.
 *       {@code application.yml}의 {@code ddl-auto: validate}는 "매핑한 열이 실제 DB에 있는지"만 검사합니다.
 *       필드 이름 {@code noticeDate}는 Spring의 기본 이름 규칙으로 열 {@code notice_date}에 자동 연결됩니다.</li>
 *   <li><b>JSON 열</b>: {@code @JdbcTypeCode(SqlTypes.JSON)}으로 PostgreSQL jsonb 열을 Map·List로 읽습니다.</li>
 * </ul>
 *
 * <h2>연관관계와 지연 로딩, N+1 문제</h2>
 * 공고 1건은 단지·주택형·공급·일정을 여러 개 가집니다(1:N, {@code @OneToMany}). JPA의 OneToMany는 기본이 <b>지연 로딩</b>이라,
 * {@code supplies()}를 처음 읽는 순간에야 별도 SELECT가 실행됩니다. 그래서 반드시 트랜잭션 안에서 읽어야 합니다
 * ({@code AnnouncementQueryService.getAnnouncement}의 {@code @Transactional}).
 * 목록 N건 각각에 대해 추가 쿼리가 1번씩 더 나가면 쿼리가 N+1번 실행되는데, 이를 <b>N+1 문제</b>라고 합니다.
 * 상세 조회는 공고 1건이라 컬렉션마다 쿼리 1번이지만, 주택형별 수량은 {@code NoticeHousingModel}의 {@code @BatchSize}로 묶어 읽습니다.
 * 공고 <b>목록</b> API를 구현할 때 각 공고의 공급 유형을 이런 식으로 하나씩 읽으면 N+1이 생기므로 쿼리 수를 꼭 확인하세요.
 *
 * <h2>{@code @OrderBy}가 중요한 이유</h2>
 * SQL은 ORDER BY가 없으면 행 순서를 보장하지 않습니다. 순서가 실행마다 바뀌면 같은 공고의 응답이 달라지고,
 * 화면과 계약 테스트가 흔들립니다(1차 감사 Mutation M6: 공급 정렬을 DESC로 바꾸면 통합 테스트가 잡아냄).
 *
 * <p>DB 제약(PK·FK·UNIQUE·CHECK)은 {@code db/migration/V1__first_integration.sql}과 V2에 있으며, 설명은
 * {@code docs/LEARNING_GUIDE.md}의 "DB 스키마와 마이그레이션"을 참고하세요.
 */
@Entity
@Table(name = "announcement")
public class Announcement {
    private static final String GAP_PREFIX = "complexes[";
    private static final String GAP_SUFFIX = "].coordinates";

    /** 기본 키(PK). 테이블에서 행 하나를 유일하게 가리키는 번호이며, API의 공고 ID(예: 1024)입니다. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    /** 원천 식별 키(source, houseManageNo, noticeNo). 재수집 때 같은 공고를 찾는 기준이며 만든 뒤 바꾸지 않습니다. */
    private String source;
    private String houseManageNo;
    private String noticeNo;
    private String title;
    private String region;
    private LocalDate noticeDate;
    private String officialUrl;
    /** ACTIVE / MISSING_UNCONFIRMED / CANCELED_CONFIRMED. 전이 규칙은 AnnouncementImportService 설명 참고. */
    private String sourceStatus;
    /** 공고 버전. 조회·분석에 의미 있는 변경이 있을 때마다 1씩 오릅니다. */
    private long revision;
    private OffsetDateTime updatedAt;
    /** 원천에서 이 공고를 마지막으로 정상 수신한 시각. 같은 내용을 재수집하면 이 값만 갱신됩니다. */
    private OffsetDateTime lastSeenAt;
    private String sourceAddress;
    /** 규칙 입력에 영향을 주는 공고 내용의 지문. 수집 시각·상태 값은 넣지 않습니다(ERD 2절). */
    private String noticeFingerprint;
    /** PRIVATE / NATIONAL / UNKNOWN. 새 공고의 기본값은 UNKNOWN입니다. */
    private String housingClassification = "UNKNOWN";
    private String housingType = "UNKNOWN";
    private String recruitmentType = "MAIN";
    private String remainingSupplyKind;
    private String beforeSourceNoticeNo;
    @Column(insertable = false, updatable = false)
    private Long supersededByAnnouncementId;
    private String lhPanId;
    /** 검증된 주택건설지역 코드. 근거가 없으면 null이며 빈 목록과 구별합니다. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> housingAreaCodes;
    /** 투기과열지구·조정대상지역 원문. null은 "값 없음"이며 "규제 아님"(N)과 다릅니다. 지문에는 넣지 않습니다. */
    private String speculativeOverheated;
    private String adjustmentArea;
    /** 공식 취소 근거(JSON). V2 제약상 CANCELED_CONFIRMED이면 원천 키·공식 URL·공고일·확인 시각·entireNotice=true가 필수입니다. */
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> cancellationEvidence;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<NoticeMissingField> missingFields;
    // 자식 테이블의 announcement_id 열(FK)로 이 공고에 속한 행을 찾습니다. 읽기 전용이므로 insertable/updatable=false.
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeComplex> complexes;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeHousingModel> models;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeSupply> supplies;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeSchedule> schedules;

    /** JPA 전용 기본 생성자. 직접 호출하지 않습니다. */
    protected Announcement() { }

    /** 새 원천 공고. 저장 전에 applyContent·applyState·markSeen으로 필수 열을 모두 채워야 합니다. */
    public Announcement(String source, String houseManageNo, String noticeNo) {
        this.source = source;
        this.houseManageNo = houseManageNo;
        this.noticeNo = noticeNo;
    }

    /** 원천에서 읽은 공고 내용을 옮깁니다. 변경 여부 판단과 revision 갱신은 호출자의 책임입니다. */
    public void applyContent(Content content) {
        title = content.title();
        region = content.region();
        noticeDate = content.noticeDate();
        officialUrl = content.officialUrl();
        sourceAddress = content.sourceAddress();
        housingClassification = content.housingClassification();
        housingAreaCodes = content.housingAreaCodes();
        noticeFingerprint = content.noticeFingerprint();
        missingFields = content.missingFields();
    }

    /** 주소로 좌표를 확인하지 못했다고 기록한 단지의 complex_key입니다(#256). 지문에는 넣지 않습니다. */
    public Set<String> coordinateGaps() {
        Set<String> keys = new LinkedHashSet<>();
        for (NoticeMissingField missing : missingFields) {
            if (isCoordinateGap(missing)) {
                keys.add(missing.field().substring(GAP_PREFIX.length(),
                        missing.field().length() - GAP_SUFFIX.length()));
            }
        }
        return keys;
    }

    /** 좌표를 확인하지 못한 단지 기록을 바꿉니다. 원천에서 빠진 다른 필드 기록은 그대로 둡니다. */
    public void recordCoordinateGaps(Set<String> complexKeys) {
        List<NoticeMissingField> next = new ArrayList<>(missingFields);
        next.removeIf(Announcement::isCoordinateGap);
        complexKeys.forEach(key -> next.add(new NoticeMissingField(GAP_PREFIX + key + GAP_SUFFIX, "UNVERIFIED_MAPPING")));
        if (!next.equals(missingFields)) {
            missingFields = next;
        }
    }

    /** 서버가 좌표를 확인하지 못했다는 기록인지, 원천에서 빠진 필드인지 구분합니다. */
    public static boolean isCoordinateGap(NoticeMissingField missing) {
        return missing.field().startsWith(GAP_PREFIX) && missing.field().endsWith(GAP_SUFFIX);
    }

    /** 출처 상태·취소 근거·버전을 함께 바꿉니다. 허용되는 전이인지는 호출자가 먼저 확인합니다. */
    public void applyState(String newStatus, Map<String, Object> evidence, long newRevision, OffsetDateTime changedAt) {
        sourceStatus = newStatus;
        cancellationEvidence = evidence;
        revision = newRevision;
        updatedAt = changedAt;
    }

    /** 정규화된 원천의 모집 유형을 저장합니다. 유형의 교차 제약은 V3가 확인합니다. */
    public void recordRecruitment(String housingType, String recruitmentType, String remainingSupplyKind) {
        this.housingType = housingType;
        this.recruitmentType = recruitmentType;
        this.remainingSupplyKind = remainingSupplyKind;
    }

    /** 직전 원천 번호와 확인된 LH 공고 번호를 보존합니다. 실제 계보 연결은 전용 저장소에서 처리합니다. */
    public void recordSourceLineage(String beforeSourceNoticeNo, String lhPanId) {
        this.beforeSourceNoticeNo = beforeSourceNoticeNo;
        this.lhPanId = lhPanId;
    }

    /** 규제지역 원문을 옮깁니다. 빠진 값의 보존과 revision 갱신은 호출자가 판단합니다. */
    public void recordRegulatedArea(String speculativeOverheated, String adjustmentArea) {
        this.speculativeOverheated = speculativeOverheated;
        this.adjustmentArea = adjustmentArea;
    }

    /** 확인된 주택 유형을 옮깁니다. 기존 값 보존과 revision 갱신은 호출자가 판단합니다(#404). */
    public void recordHousingType(String housingType) {
        this.housingType = housingType;
    }

    public String speculativeOverheated() {
        return speculativeOverheated;
    }

    public String adjustmentArea() {
        return adjustmentArea;
    }

    public String housingType() {
        return housingType;
    }

    public String recruitmentType() {
        return recruitmentType;
    }

    public String remainingSupplyKind() {
        return remainingSupplyKind;
    }

    public String lhPanId() {
        return lhPanId;
    }

    public Long supersededByAnnouncementId() {
        return supersededByAnnouncementId;
    }

    public void markSeen(OffsetDateTime seenAt) {
        lastSeenAt = seenAt;
    }

    /** applyContent에 넘기는 공고 내용 묶음. */
    public record Content(String title, String region, LocalDate noticeDate, String officialUrl, String sourceAddress,
                          String housingClassification, List<String> housingAreaCodes, String noticeFingerprint,
                          List<NoticeMissingField> missingFields) { }

    public String source() {
        return source;
    }

    public String houseManageNo() {
        return houseManageNo;
    }

    public String noticeNo() {
        return noticeNo;
    }

    public String noticeFingerprint() {
        return noticeFingerprint;
    }

    public String housingClassification() {
        return housingClassification;
    }

    public List<String> housingAreaCodes() {
        return housingAreaCodes;
    }

    public Long id() {
        return id;
    }

    public String title() {
        return title;
    }

    public String region() {
        return region;
    }

    public LocalDate noticeDate() {
        return noticeDate;
    }

    public String officialUrl() {
        return officialUrl;
    }

    public String sourceStatus() {
        return sourceStatus;
    }

    public long revision() {
        return revision;
    }

    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    public OffsetDateTime lastSeenAt() {
        return lastSeenAt;
    }

    public String sourceAddress() {
        return sourceAddress;
    }

    public Map<String, Object> cancellationEvidence() {
        return cancellationEvidence;
    }

    public List<NoticeMissingField> missingFields() {
        return missingFields;
    }

    public List<NoticeComplex> complexes() {
        return complexes;
    }

    public List<NoticeHousingModel> models() {
        return models;
    }

    public List<NoticeSupply> supplies() {
        return supplies;
    }

    public List<NoticeSchedule> schedules() {
        return schedules;
    }
}
