package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import org.springframework.stereotype.Service;

/** 대시보드 요약의 시작점입니다. 추천(#195)과 병렬로 개발하도록 분리했으며, 다른 기능은 공개 조회로만 조합합니다. */
@Service
public class DashboardMvpService {
    public Dashboard dashboard(AnalysisIdentity identity) {
        // TODO(김동윤, #194): 공고·일정·관심·가점 공개 조회를 조합합니다. 확정·미래 후보 건수를 구분하고 익명에게 회원 데이터를 숨깁니다.
        throw ApiException.notImplemented();
    }
}
