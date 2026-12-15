package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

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
    String VISIBLE_NOTICES = """
            FROM announcement
            WHERE source_status <> 'CANCELED_CONFIRMED'
              AND superseded_by_announcement_id IS NULL
              AND (CAST(:region AS text) IS NULL OR region = :region)
            """;

    /** 공고가 없으면 빈 Optional을 돌려줍니다(null을 돌려주지 않음). */
    Optional<Announcement> findById(long id);

    /** 재수집에서 같은 원천 공고를 찾습니다(DB UNIQUE 키와 같은 조합). */
    Optional<Announcement> findBySourceAndHouseManageNoAndNoticeNo(String source, String houseManageNo,
                                                                   String noticeNo);

    /** 지역별로 저장하는 마이홈·LH의 원천 공고를 찾습니다. */
    Optional<Announcement> findBySourceAndHouseManageNoAndNoticeNoAndRegion(String source, String houseManageNo,
                                                                            String noticeNo, String region);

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
