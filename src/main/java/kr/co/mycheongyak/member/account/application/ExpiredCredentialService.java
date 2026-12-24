package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransactionRepository;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 더 쓸 수 없는 인증 자료를 지웁니다. 다른 요청이 잠근 행은 기다리지 않고 다음 실행에 맡깁니다. */
@Service
public class ExpiredCredentialService {
    private final MemberOneTimeTokenRepository oneTimeTokens;
    private final KakaoLoginTransactionRepository kakaoTransactions;

    ExpiredCredentialService(MemberOneTimeTokenRepository oneTimeTokens,
                             KakaoLoginTransactionRepository kakaoTransactions) {
        this.oneTimeTokens = oneTimeTokens;
        this.kakaoTransactions = kakaoTransactions;
    }

    /** @return 지운 일회성 토큰 수 */
    @Transactional
    public int purgeOneTimeTokens() {
        return oneTimeTokens.deleteExpiredOrUsed();
    }

    /** @return 지운 카카오 거래 수 */
    @Transactional
    public int purgeKakaoTransactions() {
        return kakaoTransactions.deleteExpiredOrFinished();
    }
}
