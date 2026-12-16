package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarDays;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvents;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/** 캘린더 월간·일간 조회에서 공유하는 애플리케이션 진입점입니다. */
@Service
public class CalendarMvpService {
    public CalendarDays calendar(AnalysisIdentity identity, CalendarScope scope, LocalDate from, LocalDate to,
                                 ScheduleType eventType) {
        // TODO(심민승, #186): KST 날짜 양 끝을 포함하고 일별 상세와 같은 일정 집합·정정 반영 기준으로 건수를 계산합니다.
        throw ApiException.notImplemented();
    }

    public CalendarEvents calendarDay(AnalysisIdentity identity, CalendarScope scope, LocalDate day,
                                      ScheduleType eventType) {
        // TODO(심민승, #186): 공고·일정 공개 계약을 사용하고 후보·즐겨찾기 범위가 다른 회원에게 노출되지 않게 합니다.
        throw ApiException.notImplemented();
    }

    public enum CalendarScope {
        ALL, CANDIDATE, FAVORITES
    }
}
