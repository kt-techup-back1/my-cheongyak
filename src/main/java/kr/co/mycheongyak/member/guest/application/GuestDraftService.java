package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

@Service
public class GuestDraftService {
    /**
     * TODO [임시 2] 쿠키 해시와 Clock으로 현재 초안의 소유·만료를 확인한다.
     * 누락·만료는 GUEST_DRAFT_NOT_FOUND, 유효하면 최신 답변의 방어 복사를 반환한다.
     * 구현 시 신규 작성할 GuestDraftApiTest에서 다른 브라우저·만료 경계·교체 이후 최신 값을 검증한다.
     */
    public GuestAnswers requireActiveAnswers(String cookieToken) {
        throw ApiException.notImplemented();
    }
}
