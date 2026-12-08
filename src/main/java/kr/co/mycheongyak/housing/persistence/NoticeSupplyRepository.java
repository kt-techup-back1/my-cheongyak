package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/** 수집이 공급 방식 행을 저장하고 기존 ID를 유지하기 위해 읽는 Repository입니다. 삭제 메서드는 열지 않습니다. */
public interface NoticeSupplyRepository extends Repository<NoticeSupply, Long> {
    List<NoticeSupply> findByAnnouncementId(Long announcementId);

    NoticeSupply save(NoticeSupply row);
}
