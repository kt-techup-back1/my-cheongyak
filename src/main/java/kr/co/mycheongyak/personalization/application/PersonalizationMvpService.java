package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import org.springframework.stereotype.Service;

import java.util.Set;

/** 공개 및 회원 조회 계약을 조합하는 맞춤 추천의 시작점입니다. 대시보드는 {@link DashboardMvpService}입니다. */
@Service
public class PersonalizationMvpService {
    private final RecommendationSearch recommendations;
    private final RequestRateLimiter limiter;

    PersonalizationMvpService(RecommendationSearch recommendations, RequestRateLimiter limiter) {
        this.recommendations = recommendations;
        this.limiter = limiter;
    }

    public DiscoveryPage search(AnalysisIdentity identity, DiscoveryQuery query) {
        return recommendations.search(identity, query);
    }

    /**
     * 주어진 공고 중 맞춤 후보인 ID만 돌려줍니다. 후보 기준은 {@link #search}와 같고 접수가 마감된 공고도 포함합니다.
     * 활성 상태가 아니거나 정정으로 대체된 공고는 빠집니다.
     */
    public Set<Long> findCandidateAnnouncementIds(AnalysisIdentity identity, Set<Long> announcementIds) {
        return recommendations.findCandidateAnnouncementIds(identity, announcementIds);
    }

    /** 대시보드(#194)가 쓰는 후보 수입니다. 프로필이나 임시 입력이 있는 호출에만 씁니다. */
    RecommendationSearch.CandidateCounts countCandidates(AnalysisIdentity identity) {
        return limiter.runAnalysis(() -> recommendations.countCandidates(identity));
    }
}
