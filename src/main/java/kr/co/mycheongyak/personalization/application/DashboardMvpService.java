package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import org.springframework.stereotype.Service;

/** 대시보드 요약의 시작점입니다. 추천(#195)과 병렬로 개발하도록 분리했으며, 다른 기능은 공개 조회로만 조합합니다. */
@Service
public class DashboardMvpService {
    public Dashboard dashboard(AnalysisIdentity identity) {
        // TODO(김동윤, #194): 첫 화면용 요약(관심 공고·일정·알림·후보 수·가점)을 모아 돌려줍니다.
        //   - 각 도메인의 공개 Service만 호출합니다. 아직 없는 기능은 테스트용 대역으로 개발합니다.
        //   - 확정 후보(candidateCount)와 미래 예상 후보(projectedCandidateCount)를 따로 셉니다.
        //   - 비회원 요청은 회원 데이터를 조회하지도, 응답에 담지도 않습니다.
        //   - 일부 조회가 실패하면 그 항목만 실패로 표시하고 가짜 값을 채우지 않습니다. 가점 정보가 부족하면 0점이 아니라 NEEDS_REVIEW입니다.
        //   - 가점은 #191의 profileScore를 씁니다(병합 전에는 대역).
        throw ApiException.notImplemented();
    }
}
