package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import org.springframework.stereotype.Service;

/** 공개 및 회원 조회 계약을 조합하는 맞춤 추천의 시작점입니다. 대시보드는 {@link DashboardMvpService}입니다. */
@Service
public class PersonalizationMvpService {
    public DiscoveryPage search(AnalysisIdentity identity, DiscoveryQuery query) {
        // TODO(김한욱, #195): 맞춤 청약 후보를 검색합니다. 순서: 공개 공고 조회 → 자격 결과 합치기 → 도보 상태 반영 → 정렬·페이지.
        //   - 공고를 제외하는 조건은 하나입니다. 모든 신청 명의·공급·주택형이 확정 미충족(NOT_MET)일 때.
        //   - 미평가, 공고일 상태 추정(D1), 미래 기준일 결과, 도보 확인 실패는 제외 사유가 아닙니다.
        //   - 혼합 사례별 상태는 #195 '상세 구현 기준'의 표를 따릅니다. #186·#194가 쓸 조회 메서드가 필요하면 시그니처를 먼저 올립니다.
        throw ApiException.notImplemented();
    }

}
