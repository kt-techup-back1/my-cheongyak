package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.stereotype.Service;

/**
 * 비회원 자격 분석의 진입점입니다. 담당: 박상민(자격 분석).
 *
 * <p>쿠키가 가리키는 임시 답변만 확인하고 판정은 회원과 같은 {@link MemberEligibilityService}에 맡깁니다.
 * 결과는 저장하지 않고 요청 때마다 계산합니다.
 */
@Service
public class EligibilityService {
    private final GuestDraftService drafts;
    private final MemberEligibilityService analysis;

    public EligibilityService(GuestDraftService drafts, MemberEligibilityService analysis) {
        this.drafts = drafts;
        this.analysis = analysis;
    }

    /**
     * @param announcementId 공고 ID
     * @param supplyId 공급 ID
     * @param housingModelId 선택 주택형 ID(선택하지 않으면 null)
     * @param role 신청 명의
     * @param cookieToken 임시 입력 쿠키의 토큰(없으면 null). 로그에 남기지 않습니다
     * @return 조건별 분석 결과
     * @throws ApiException 초안이 없거나 만료됐거나 유효한 공고·공급·주택형 조합이 없으면 404
     */
    public EligibilityResult analyze(long announcementId, long supplyId, Long housingModelId, ApplicantRole role,
                                     String cookieToken) {
        // 공고 조회 전에 활성 초안을 확인합니다(03 보안 요구사항 1절).
        var guest = new AnalysisIdentity.Guest(drafts.requireActiveAnswers(cookieToken));
        return analysis.analyzeSupply(guest, announcementId, supplyId, housingModelId, role);
    }
}
