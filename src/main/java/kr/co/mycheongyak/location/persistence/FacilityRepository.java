package kr.co.mycheongyak.location.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

// TODO(김동윤, #257): 이용허락을 확인한 기본 시설 데이터를 (source, source_key) 기준으로 다시 실행해도 중복 없이 적재합니다.
/** 시설 후보의 범위 조회를 지원합니다. 정확한 직선거리 계산은 애플리케이션이 맡습니다. */
public interface FacilityRepository extends Repository<Facility, Long> {
    Optional<Facility> findById(long id);

    Facility save(Facility facility);

    @Query("""
            select f from Facility f where f.category = :category
              and f.latitude between :south and :north and f.longitude between :west and :east
            """)
    List<Facility> findCandidates(@Param("category") Facility.Category category,
                                  @Param("south") BigDecimal south, @Param("north") BigDecimal north,
                                  @Param("west") BigDecimal west, @Param("east") BigDecimal east);
}
