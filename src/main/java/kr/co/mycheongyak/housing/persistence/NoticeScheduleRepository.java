package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/** 수집이 일정 행을 저장하고 기존 ID를 유지하기 위해 읽는 Repository입니다. 삭제 메서드는 열지 않습니다. */
public interface NoticeScheduleRepository extends Repository<NoticeSchedule, Long> {
    List<NoticeSchedule> findByAnnouncementId(Long announcementId);

    NoticeSchedule save(NoticeSchedule row);
}
