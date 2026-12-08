package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

/**
 * 비회원 임시 답변(초안)을 저장·조회·교체·삭제하는 서비스입니다. 담당: 심민승(임시 입력).
 *
 * <h2>비회원 초안이란?</h2>
 * 로그인 없이 자격 분석을 해 보려는 사용자의 답변을 서버에 잠시(최초 저장 후 168시간 = 7일) 보관합니다.
 * 브라우저에는 무작위 토큰을 쿠키로 주고, DB에는 토큰 원문이 아니라 해시만 저장합니다.
 * DB가 유출되어도 해시만으로는 쿠키를 만들 수 없게 하려는 것입니다(03 보안 요구사항(산출물/02_설계문서/03_보안요구사항.md) 2절).
 *
 * <h2>지켜야 할 규칙(계약)</h2>
 * <ul>
 *   <li>만료 시각은 최초 저장 시 정해지고, 답변을 교체해도 늘어나지 않습니다.</li>
 *   <li>현재 시각은 {@code java.time.Clock}으로 받습니다. 테스트에서 시계를 고정해 "만료 1초 전/정각" 경계를 재현하기 위해서입니다.</li>
 *   <li>쿠키가 없거나, 다른 브라우저의 토큰이거나, 만료되었으면 모두 같은 404(GUEST_DRAFT_NOT_FOUND)입니다.
 *       "있지만 만료됨"을 따로 알려 주면 남의 토큰이 유효했는지 추측할 단서가 되기 때문입니다.</li>
 * </ul>
 *
 * <p>호출자: GuestDraftController(초안 API), 그리고 자격 분석(EligibilityController → 향후 EligibilityService)이
 * 최신 답변을 얻을 때 {@link #requireActiveAnswers}를 사용합니다. 다른 도메인은 이 Service만 부르고 Repository는 직접 쓰지 않습니다.
 */
@Service
public class GuestDraftService {
    /**
     * 쿠키 토큰으로 현재 유효한 초안의 최신 답변을 돌려줍니다. 자격 분석의 첫 단계에서 사용합니다.
     *
     * @param cookieToken 브라우저 쿠키의 토큰 원문(null일 수 있음). 로그에 남기지 않습니다
     * @return 최신 답변의 방어 복사본
     * @throws kr.co.mycheongyak.common.ApiException 초안이 없거나 만료면 404, 현재는 구현 전이라 501
     *
     * TODO [임시 2] 쿠키 해시와 Clock으로 현재 초안의 소유·만료를 확인한다.
     * 누락·만료는 GUEST_DRAFT_NOT_FOUND, 유효하면 최신 답변의 방어 복사를 반환한다.
     * 구현 시 신규 작성할 GuestDraftApiTest에서 다른 브라우저·만료 경계·교체 이후 최신 값을 검증한다.
     */
    public GuestAnswers requireActiveAnswers(String cookieToken) {
        throw ApiException.notImplemented();
    }
}
