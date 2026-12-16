package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class MemberAccountAccess {
    private final MemberAccountRepository accounts;

    MemberAccountAccess(MemberAccountRepository accounts) {
        this.accounts = accounts;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long memberId) {
        accounts.findForUpdate(memberId).orElseThrow(ApiException::authenticationRequired);
    }

    public EmailState emailState(long memberId) {
        var account = accounts.findById(memberId).orElseThrow(ApiException::authenticationRequired);
        if (account.email() == null) {
            return EmailState.MISSING;
        }
        return account.emailVerifiedAt() == null ? EmailState.UNVERIFIED : EmailState.VERIFIED;
    }

    /** 발송 워커에서 실제 전송 직전에 검증된 주소만 조회합니다. */
    public Optional<VerifiedEmail> findVerifiedEmail(long memberId) {
        return accounts.findById(memberId)
                .filter(account -> account.emailVerifiedAt() != null && account.email() != null)
                .map(account -> new VerifiedEmail(account.email()));
    }

    public record VerifiedEmail(String address) {
        @Override
        public String toString() {
            return "VerifiedEmail";
        }
    }

    public enum EmailState { MISSING, UNVERIFIED, VERIFIED }
}
