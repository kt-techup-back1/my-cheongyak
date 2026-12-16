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
        // TODO(김한욱, #195): 공개 공고 조회 → 자격 결과 통합 → 도보 상태 반영 → 정렬·페이지 순으로 구현합니다.
        // TODO(김한욱, #195): 공급·명의별 미평가, D1 추정, 미래 결과, 확인된 미충족을 섞어서 제외하지 않습니다.
        throw ApiException.notImplemented();
    }

}
