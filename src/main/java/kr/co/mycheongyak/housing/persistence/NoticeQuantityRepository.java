package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * 수집이 수량 행을 저장·갱신하고, 주택형 삭제 전에 연결된 수량만 제거합니다.
 */
public interface NoticeQuantityRepository extends Repository<NoticeQuantity, NoticeQuantity.Key> {
    List<NoticeQuantity> findByAnnouncementId(Long announcementId);

    NoticeQuantity save(NoticeQuantity row);

    void delete(NoticeQuantity row);
}
