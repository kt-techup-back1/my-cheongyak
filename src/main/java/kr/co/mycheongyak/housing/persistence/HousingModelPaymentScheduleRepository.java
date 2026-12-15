package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** 공고 리비전과 함께 납부 원천 일정을 읽고 씁니다. */
public interface HousingModelPaymentScheduleRepository extends Repository<HousingModelPaymentSchedule, Long> {
    HousingModelPaymentSchedule save(HousingModelPaymentSchedule schedule);

    /**
     * 해당 공고·주택형에서 현재 공고 리비전과 일치한 회차를 순서대로 조회합니다.
     * 구 리비전 행이 남아 있어도 결과에 포함하지 않습니다.
     */
    @Query("""
            select s from HousingModelPaymentSchedule s join Announcement a on a.id = s.announcementId
            where s.announcementId = :announcementId and s.housingModelId = :modelId
              and s.announcementRevision = a.revision
            order by s.installmentOrder
            """)
    List<HousingModelPaymentSchedule> findForCurrentRevision(@Param("announcementId") long announcementId,
                                                             @Param("modelId") long modelId);
}
