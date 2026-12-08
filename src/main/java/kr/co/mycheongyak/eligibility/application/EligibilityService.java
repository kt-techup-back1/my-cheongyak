package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.stereotype.Service;

/**
 * 자격 분석의 처리 순서를 맡습니다. 담당: 박상민(자격 분석). <b>현재 미구현(501)</b>.
 *
 * <p>다른 도메인은 그 도메인의 Service만 부릅니다(Repository 직접 사용 금지, {@code ArchitectureTest}).
 * 결과는 저장하지 않고 요청 때마다 계산합니다.
 *
 * <h2>개발 순서와 테스트</h2>
 * {@code EligibilitySource}·{@code GuestAnswers} 가상 값(Mock)으로 평가기를 먼저 개발하고, 제공자 구현이 끝나면 실제로 연결합니다.
 * {@code EligibilityEvaluatorTest}(단위, 경계값), {@code EligibilityServiceTest}(Mock), {@code EligibilityApiTest}(통합)의
 * 비활성 시나리오를 채웁니다. 근거: docs/TEAM_PREPARATION.md 작업 표 "자격 분석", 06 청약 규칙, OpenAPI analyzeGuestEligibility.
 */
@Service
public class EligibilityService {
    private final GuestDraftService drafts;
    private final AnnouncementQueryService announcements;
    private final RuleSetCatalog rules;
    private final EligibilityEvaluator evaluator;

    public EligibilityService(GuestDraftService drafts, AnnouncementQueryService announcements,
                              RuleSetCatalog rules, EligibilityEvaluator evaluator) {
        this.drafts = drafts;
        this.announcements = announcements;
        this.rules = rules;
        this.evaluator = evaluator;
    }

    /**
     * @param announcementId 공고 ID
     * @param supplyId 공급 ID
     * @param housingModelId 선택 주택형 ID(선택하지 않으면 null)
     * @param cookieToken 임시 입력 쿠키의 토큰(없으면 null). 로그에 남기지 않습니다
     * @return 조건별 분석 결과
     * @throws ApiException 초안이 없거나 만료면 404, 다른 공고 소속이면 404, 현재는 501
     */
    public EligibilityResult analyze(long announcementId, long supplyId, Long housingModelId, String cookieToken) {
        // TODO(Sara03C, #69): [자격 1] 아래 순서로 검증한다. 개인 입력을 먼저 확인해야 한다(03 보안 요구사항 1절).
        //   1) drafts.requireActiveAnswers(cookieToken). 404는 그대로 전달한다.
        //   2) announcements.requireEligibilitySource로 소속·revision·기준일을 받는다.
        //   이 호출들을 외부 트랜잭션으로 감싸면 공고 조회가 요구하는 REPEATABLE_READ가 적용되는지 확인해야 한다.
        // TODO(Sara03C, #71): [자격 2] 공고 상태·개정·검증된 규칙으로 EligibilityResult를 조립한다.
        //   3) 공식 취소는 NOTICE_CANCELED, 그 밖의 출처 미확인은 MISSING_NOTICE_EVIDENCE이며 checks는 빈 목록이다.
        //   4) 정상 공고는 rules.select → evaluator.evaluate 순으로 호출한다.
        //   5) announcementRevision에는 분석에 쓴 공고 버전을 기록한다. 같은 버전의 반복 요청은 같은 결과다.
        throw ApiException.notImplemented();
    }
}
