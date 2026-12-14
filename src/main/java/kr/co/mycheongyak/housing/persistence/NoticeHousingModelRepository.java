package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * 수집이 주택형 행을 저장·갱신하고, COMPLETE 정정본에서 빠진 주택형만 삭제합니다.
 */
public interface NoticeHousingModelRepository extends Repository<NoticeHousingModel, Long> {
    List<NoticeHousingModel> findByAnnouncementId(Long announcementId);

    NoticeHousingModel save(NoticeHousingModel row);

    void delete(NoticeHousingModel row);
}
