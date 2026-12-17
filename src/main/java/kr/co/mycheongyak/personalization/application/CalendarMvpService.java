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
        // TODO(심민승, #186): 기간 안의 날짜별 청약 일정 건수를 돌려줍니다.
        //   - 날짜는 한국 시간이며 from과 to 당일을 포함합니다.
        //   - 일별 상세(calendarDay)와 같은 일정 조회를 써서 건수와 상세 항목 수가 같게 합니다. 일정은 findOfficialSchedules로 한 번만 조회합니다.
        //   - 정정으로 대체됐거나 ACTIVE가 아닌 공고는 뺍니다.
        //   - 지역(region) 필터는 2026-12-17 합의 사항이며 계약 문서 반영 뒤에 추가합니다(#186 본문).
        throw ApiException.notImplemented();
    }

    public CalendarEvents calendarDay(AnalysisIdentity identity, CalendarScope scope, LocalDate day,
                                      ScheduleType eventType) {
        // TODO(심민승, #186): 선택한 날짜의 일정 목록을 돌려줍니다.
        //   - 다른 도메인은 공개 Service로만 조회합니다.
        //   - CANDIDATE(맞춤 후보)·FAVORITES(즐겨찾기)는 본인 것만 보여 줍니다. 비회원의 FAVORITES 요청은 401입니다.
        //   - 관심·추천(#185·#195)이 없으면 테스트용 대역으로 개발합니다.
        throw ApiException.notImplemented();
    }

    public enum CalendarScope {
        ALL, CANDIDATE, FAVORITES
    }
}
