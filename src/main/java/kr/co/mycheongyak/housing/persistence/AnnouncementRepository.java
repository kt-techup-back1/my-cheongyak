package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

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
 * 목록 조회 쿼리는 담당자가 아래 TODO 자리에 추가합니다.
 *
 * <p>규칙: Repository는 같은 도메인의 Service만 사용합니다. Controller나 다른 도메인이 직접 쓰면 {@code ArchitectureTest}가 실패합니다.
 */
public interface AnnouncementRepository extends Repository<Announcement, Long> {
    /** 공고가 없으면 빈 Optional을 돌려줍니다(null을 돌려주지 않음). */
    Optional<Announcement> findById(long id);

    /** 재수집에서 같은 원천 공고를 찾습니다(DB UNIQUE 키와 같은 조합). */
    Optional<Announcement> findBySourceAndHouseManageNoAndNoticeNo(String source, String houseManageNo,
                                                                   String noticeNo);

    /** 누락 판정 후보. 조회 범위에 속하는지는 AnnouncementImportService가 확인합니다. */
    List<Announcement> findBySource(String source);

    Announcement save(Announcement announcement);

    // TODO(Dy-990221, #61): [공고 1] 목록 조회 쿼리 메서드를 여기에 선언한다.
    //   조건: 취소(CANCELED_CONFIRMED) 제외, region이 null이면 전체 지역.
    //   정렬: notice_date DESC NULLS LAST, id DESC. 총건수는 같은 조건으로 센다.
    //   Spring Data의 Pageable을 입력, Page<Announcement>를 반환으로 두면 총건수를 함께 받는다.
    //   검색값은 바인딩 매개변수로 넘긴다(03 보안 요구사항 3절).
}
