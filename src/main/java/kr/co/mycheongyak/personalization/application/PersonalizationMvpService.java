package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarDays;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.CalendarEvents;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.ScheduleType;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/** 공개 및 회원 조회 계약을 조합하는 캘린더·추천·대시보드의 시작점입니다. */
@Service
public class PersonalizationMvpService {
    public CalendarDays calendar(AnalysisIdentity identity, CalendarScope scope, LocalDate from, LocalDate to,
                                 ScheduleType eventType) {
        // TODO: KST 날짜 양 끝을 포함하고 일별 상세와 같은 일정 집합·정정 반영 기준으로 건수를 계산합니다.
        throw ApiException.notImplemented();
    }

    public CalendarEvents calendarDay(AnalysisIdentity identity, CalendarScope scope, LocalDate day,
                                      ScheduleType eventType) {
        // TODO: 공고·일정 공개 계약을 사용하고 후보·즐겨찾기 범위가 다른 회원에게 노출되지 않게 합니다.
        throw ApiException.notImplemented();
    }

    public DiscoveryPage search(AnalysisIdentity identity, DiscoveryQuery query) {
        // TODO: 공개 공고 조회 → 자격 결과 통합 → 도보 상태 반영 → 정렬·페이지 순으로 구현합니다.
        // TODO: 공급·명의별 미평가, D1 추정, 미래 결과, 확인된 미충족을 섞어서 제외하지 않습니다.
        throw ApiException.notImplemented();
    }

    public Dashboard dashboard(AnalysisIdentity identity) {
        // TODO: 공고·일정·관심·가점 공개 조회를 조합합니다. 확정·미래 후보 건수를 구분하고 익명에게 회원 데이터를 숨깁니다.
        throw ApiException.notImplemented();
    }

    public enum CalendarScope {
        ALL, CANDIDATE, FAVORITES
    }
}
