package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 공고 Entity를 DB에서 읽는 Repository(저장소)입니다.
 *
 * <h2>구현 클래스가 없는데 어떻게 동작하나요?</h2>
 * Spring Data JPA는 이 인터페이스를 보고 실행 시점에 구현 객체를 자동으로 만들어 Bean으로 등록합니다.
 * 메서드 이름 {@code findById}를 해석해 "id로 한 건 조회" SQL을 만들어 줍니다. 그래서 Service는 이 인터페이스만
 * 생성자로 주입받아 사용합니다.
 *
 * <h2>왜 {@code JpaRepository}가 아니라 {@code Repository}를 상속하나요?</h2>
 * 상세·수집에 필요한 조회와 저장만 선별해 선언합니다. 전체 삭제처럼 업무 흐름에서 쓰지 않는 연산은 노출하지 않습니다.
 *
 * <p>규칙: Repository는 같은 도메인의 Service만 사용합니다. Controller나 다른 도메인이 직접 쓰면 {@code ArchitectureTest}가 실패합니다.
 */
public interface AnnouncementRepository extends Repository<Announcement, Long> {
    boolean existsById(long id);

    @Query("""
            select a.title as title, s.announcementId as announcementId, s.id as scheduleId, s.supplyId as supplyId,
                   s.type as eventType, s.startsOn as startsOn, s.endsOn as endsOn, s.area as area,
                   a.region as region
            from NoticeSchedule s, Announcement a
            where s.announcementId = a.id and a.supersededByAnnouncementId is null
              and a.sourceStatus = 'ACTIVE' and s.startsOn <= :to and coalesce(s.endsOn, s.startsOn) >= :from
            order by s.startsOn, s.id
            """)
    List<OfficialScheduleRow> findOfficialSchedules(@Param("from") LocalDate from, @Param("to") LocalDate to);

    interface OfficialScheduleRow {
        String getTitle();
        Long getAnnouncementId();
        Long getScheduleId();
        Long getSupplyId();
        String getEventType();
        LocalDate getStartsOn();
        LocalDate getEndsOn();
        String getArea();
        String getRegion();
    }

    @Query("select s from NoticeSchedule s where s.announcementId in :noticeIds order by s.id")
    List<NoticeSchedule> findSchedulesForNotices(@Param("noticeIds") List<Long> noticeIds);

    @Query("select c from NoticeComplex c where c.announcementId in :noticeIds order by c.id")
    List<NoticeComplex> findComplexesForNotices(@Param("noticeIds") List<Long> noticeIds);

    List<Announcement> findByIdInAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(
            java.util.Collection<Long> ids, String sourceStatus);

    List<Announcement> findByLhPanIdAndRegionAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(
            String lhPanId, String region, String sourceStatus);

    List<Announcement> findByLhPanIdAndRegionAndSupersededByAnnouncementIdIsNullOrderById(
            String lhPanId, String region);

    List<Announcement> findByRegionAndNoticeDateAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(
            String region, LocalDate noticeDate, String sourceStatus, org.springframework.data.domain.Pageable page);

    @Query("""
            select c from NoticeComplex c, Announcement a
            where c.announcementId = a.id and a.supersededByAnnouncementId is null and a.sourceStatus = 'ACTIVE'
              and (c.associationStatus = 'VERIFIED'
                   or (c.associationStatus = 'NOTICE_GROUP' and c.coordinateSource = 'KAKAO_LOCAL'))
              and c.coordinateSource is not null and c.coordinateVerifiedAt is not null
              and c.longitude between :west and :east and c.latitude between :south and :north
            order by c.id
            """)
    List<NoticeComplex> findVerifiedComplexesInBounds(@Param("west") BigDecimal west, @Param("south") BigDecimal south,
                                                      @Param("east") BigDecimal east, @Param("north") BigDecimal north);

    @Query(value = """
            select * from announcement
            where id > :afterId and source_status = 'ACTIVE' and superseded_by_announcement_id is null
            order by id limit :limit
            """, nativeQuery = true)
    List<Announcement> findActiveAfter(@Param("afterId") long afterId, @Param("limit") int limit);

    @Query("""
            select a.id from Announcement a
            where a.id > :afterId and a.sourceStatus = 'CANCELED_CONFIRMED'
            order by a.id
            """)
    List<Long> findCanceledIdsAfter(@Param("afterId") long afterId, org.springframework.data.domain.Limit limit);

    @Query("select m from NoticeHousingModel m where m.announcementId in :noticeIds order by m.id")
    List<NoticeHousingModel> findModelsForNotices(@Param("noticeIds") List<Long> noticeIds);

    @Query("select q from NoticeQuantity q where q.announcementId in :noticeIds order by q.supplyId")
    List<NoticeQuantity> findQuantitiesForNotices(@Param("noticeIds") List<Long> noticeIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update announcement a set source = :source, house_manage_no = :houseNo, notice_no = :noticeNo
            where a.id = :id and a.region = :region and a.lh_pan_id = :panId and a.source = 'LH'
              and a.superseded_by_announcement_id is null
              and not exists (select 1 from announcement other
                  where (other.source = :source or (:source = '청약홈' and other.source = 'CHEONGYAKHOME')
                         or (:source = 'CHEONGYAKHOME' and other.source = '청약홈'))
                    and other.house_manage_no = :houseNo and other.notice_no = :noticeNo)
            """, nativeQuery = true)
    int promoteLh(@Param("id") long id, @Param("region") String region, @Param("panId") String panId,
                  @Param("source") String source, @Param("houseNo") String houseNo, @Param("noticeNo") String noticeNo);

    String VISIBLE_NOTICES = """
            FROM announcement
            WHERE source_status <> 'CANCELED_CONFIRMED'
              AND superseded_by_announcement_id IS NULL
              AND (CAST(:region AS text) IS NULL OR region = :region)
            """;

    /** 목록과 같은 공개 조건의 공고를 접수 상태 계산에 필요한 열만 읽습니다. 일정이 없는 공고는 일정 열이 null입니다. */
    @Query(value = """
            SELECT a.id AS "announcementId", a.region AS "region", s.type AS "eventType",
                   s.starts_on AS "startsOn", s.ends_on AS "endsOn"
            FROM (SELECT id, region\s""" + VISIBLE_NOTICES + """
            ) a LEFT JOIN announcement_schedule s ON s.announcement_id = a.id
            """, nativeQuery = true)
    List<VisibleScheduleRow> findVisibleSchedules(@Param("region") String region);

    interface VisibleScheduleRow {
        Long getAnnouncementId();
        String getRegion();
        String getEventType();
        LocalDate getStartsOn();
        LocalDate getEndsOn();
    }

    /** 공고가 없으면 빈 Optional을 돌려줍니다(null을 돌려주지 않음). */
    Optional<Announcement> findById(long id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
    @Query("select a from Announcement a where a.id = :id")
    Optional<Announcement> lockCurrentForCorrection(@Param("id") long id);

    /** 재수집에서 같은 원천 공고를 찾습니다(DB UNIQUE 키와 같은 조합). */
    Optional<Announcement> findBySourceAndHouseManageNoAndNoticeNo(String source, String houseManageNo,
                                                                   String noticeNo);

    /** 누락 판정 후보. 조회 범위에 속하는지는 AnnouncementImportService가 확인합니다. */
    List<Announcement> findBySource(String source);

    Announcement save(Announcement announcement);

    @Query(value = "SELECT count(*) " + VISIBLE_NOTICES, nativeQuery = true)
    long countVisible(@Param("region") String region);

    @Query(value = "SELECT * " + VISIBLE_NOTICES + """
            ORDER BY notice_date DESC NULLS LAST, id DESC
            LIMIT :size OFFSET :offset
            """, nativeQuery = true)
    List<Announcement> findVisiblePage(@Param("region") String region, @Param("size") int size,
                                       @Param("offset") long offset);

    @Query("SELECT s FROM NoticeSupply s WHERE s.announcementId IN :noticeIds ORDER BY s.id")
    List<NoticeSupply> findSuppliesForNotices(@Param("noticeIds") List<Long> noticeIds);
}
