package kr.co.mycheongyak.member.account.application;

import io.micrometer.core.instrument.MeterRegistry;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccount;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 탈퇴한 회원의 카카오 연결 해제를 요청합니다. 실패해도 탈퇴는 그대로이며 재시도용 회원번호를 남기지 않습니다(ERD 6절). */
@Component
class KakaoUnlinker {
    private static final Logger LOG = LoggerFactory.getLogger(KakaoUnlinker.class);
    private static final int ATTEMPTS = 2;

    private final KakaoIdentityProvider kakao;
    private final MemberExternalAccountRepository externalAccounts;
    private final MeterRegistry meters;

    KakaoUnlinker(KakaoIdentityProvider kakao, MemberExternalAccountRepository externalAccounts, MeterRegistry meters) {
        this.kakao = kakao;
        this.externalAccounts = externalAccounts;
        this.meters = meters;
    }

    /** 회원 행을 지우기 전에 같은 트랜잭션에서 읽습니다. */
    Optional<String> linkedSubject(long memberId) {
        return externalAccounts.findByMemberIdAndProvider(memberId, MemberExternalAccount.Provider.KAKAO)
                .map(MemberExternalAccount::subject);
    }

    /** 탈퇴를 커밋한 뒤 트랜잭션 밖에서 부릅니다. 예외를 밖으로 던지지 않습니다. */
    void unlink(String subject) {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                kakao.unlink(subject);
                return;
            } catch (RuntimeException ex) {
                LOG.debug("카카오 연결 해제 시도 실패");
            }
        }
        meters.counter("mycheongyak.kakao.unlink.failed").increment();
        LOG.warn("카카오 연결 해제 실패: 탈퇴는 완료했고 카카오 쪽 연결이 남을 수 있습니다.");
    }
}
