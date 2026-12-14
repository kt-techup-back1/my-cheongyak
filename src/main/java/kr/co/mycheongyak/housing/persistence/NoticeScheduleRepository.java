package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * 수집이 일정 행을 저장·갱신하고, 정정본에서 빠진 슬롯만 같은 트랜잭션에서 삭제합니다.
 * 부분 실패·파싱 실패만으로 기존 행을 지우지 않도록 호출부에서 가드합니다(ERD 4절).
 */
public interface NoticeScheduleRepository extends Repository<NoticeSchedule, Long> {
    List<NoticeSchedule> findByAnnouncementId(Long announcementId);

    NoticeSchedule save(NoticeSchedule row);

    void delete(NoticeSchedule row);
}
