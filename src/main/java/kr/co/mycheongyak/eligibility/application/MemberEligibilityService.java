package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import org.springframework.stereotype.Service;

/** 회원·비회원 공통 분석의 구현 시작점입니다. 기존 비회원 v1 평가 경로와 분리합니다. */
@Service
public class MemberEligibilityService {
    private final AnnouncementQueryService announcements;

    public MemberEligibilityService(AnnouncementQueryService announcements) {
        this.announcements = announcements;
    }

    /** #192 회원 공급별 분석의 진입점으로 공고·공급·주택형 소속을 먼저 검증합니다. */
    public EligibilityResult analyzeSupply(AnalysisIdentity.Member member, long announcementId, long supplyId,
                                           Long housingModelId) {
        announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);
        // TODO(박상민, #192): 인증된 회원의 프로필로 공급별 자격을 평가합니다.
        throw ApiException.notImplemented();
    }

    public AnalysisCounts summarize(AnalysisIdentity identity) {
        // TODO(박상민, #191): 프로필·공고 공개 계약으로 명의·공급별 결과를 읽고 같은 공고를 한 번만 집계합니다.
        // TODO(박상민, #191): D1 추정·처분 보류와 D2 모집 유형, D3 가족 기본 판정의 확인 범위를 유지합니다.
        throw ApiException.notImplemented();
    }

    public ScoreResult score(AnalysisIdentity identity, long announcementId, long supplyId) {
        announcements.requireEligibilitySource(announcementId, supplyId, null);
        // TODO(박상민, #191): 공고·공급 소속, 기준일, 명의 및 규칙을 확인한 뒤 확정 총점과 부분 확인 점수를 분리합니다.
        // TODO(박상민, #191): 현재 사실을 가정한 그룹과 부족 요건의 근거를 결과에 보존합니다.
        throw ApiException.notImplemented();
    }
}
