package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import org.springframework.stereotype.Service;

/** 공개 및 회원 조회 계약을 조합하는 맞춤 추천의 시작점입니다. 대시보드는 {@link DashboardMvpService}입니다. */
@Service
public class PersonalizationMvpService {
    private final RecommendationSearch recommendations;

    PersonalizationMvpService(RecommendationSearch recommendations) {
        this.recommendations = recommendations;
    }

    public DiscoveryPage search(AnalysisIdentity identity, DiscoveryQuery query) {
        return recommendations.search(identity, query);
    }
}
