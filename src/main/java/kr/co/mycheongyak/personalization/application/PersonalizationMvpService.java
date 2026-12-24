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
        // TODO(김한욱, #195): #316의 공고 단위 자격 결과 조회가 병합되면 RecommendationSearch를 연결합니다.
        //   - NoticeEligibilityReader 구현을 연결하고 RecommendationSearch·WalkingEvaluator·WalkingSearchSettings를 Bean으로 등록합니다.
        //   - MvpFeatureAcceptanceTest의 #195 테스트와 OpenAPI의 미구현 목록을 함께 정리합니다.
        //   - 공고 수천 건에서 실제 판정을 포함한 SQL 수와 응답 시간을 다시 잽니다.
        //   - 요청 제한(현재 COMPUTE)은 위 측정 결과를 보고 조정할지 정합니다.
        throw ApiException.notImplemented();
    }

}
