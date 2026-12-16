package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransactionRepository;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 최근 재인증을 확인한 계정 서비스가 외부 계정과 거래의 종료 상태를 원자적으로 저장합니다. */
@Service
public class KakaoLinkStore {
    private final KakaoLoginTransactionRepository transactions;
    private final MemberExternalAccountRepository accounts;
    private final MemberSessionRepository sessions;

    KakaoLinkStore(KakaoLoginTransactionRepository transactions, MemberExternalAccountRepository accounts,
                   MemberSessionRepository sessions) {
        this.transactions = transactions;
        this.accounts = accounts;
        this.sessions = sessions;
    }

    @Transactional
    public Result complete(long memberId, byte[] bindingHash) {
        var locked = transactions.lockBoundLinks(memberId, bindingHash);
        var now = sessions.databaseTime();
        var valid = locked.stream().filter(row -> row.expiresAt().isAfter(now)).toList();
        if (valid.size() != 1) {
            return Result.NO_UNIQUE_LIVE_TRANSACTION;
        }
        var row = valid.getFirst();
        boolean linked = accounts.linkKakao(memberId, row.kakaoSubject(), now) == 1;
        if (transactions.finishLink(row.id(), linked) != 1) {
            throw ApiException.stateConflict();
        }
        return linked ? Result.LINKED : Result.CONFLICT;
    }

    public enum Result { LINKED, CONFLICT, NO_UNIQUE_LIVE_TRANSACTION }
}
