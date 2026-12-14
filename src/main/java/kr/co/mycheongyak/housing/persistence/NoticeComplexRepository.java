package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * 수집이 단지 행을 저장·갱신하고, COMPLETE에서 비게 된 자동 생성(NOTICE_GROUP) 단지만 삭제합니다.
 */
public interface NoticeComplexRepository extends Repository<NoticeComplex, Long> {
    List<NoticeComplex> findByAnnouncementId(Long announcementId);

    NoticeComplex save(NoticeComplex row);

    void delete(NoticeComplex row);
}
