package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/** 수집이 주택형별 공급 수량 행을 저장하고 기존 ID를 유지하기 위해 읽는 Repository입니다. 삭제 메서드는 열지 않습니다. */
public interface NoticeQuantityRepository extends Repository<NoticeQuantity, NoticeQuantity.Key> {
    List<NoticeQuantity> findByAnnouncementId(Long announcementId);

    NoticeQuantity save(NoticeQuantity row);
}
