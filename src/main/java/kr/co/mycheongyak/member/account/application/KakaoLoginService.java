package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.KakaoIdentityProvider.Identity;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessSession;
import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransaction;
import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransactionRepository;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccount;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberSession;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 카카오 로그인·가입과 기존 계정 연결을 처리합니다(보안 요구사항 4절, ERD 6절).
 *
 * <p>콜백은 거래 소비를 먼저 커밋하고 카카오를 호출하므로, 어떤 실패 뒤에도 같은 콜백을 다시 쓸 수 없습니다.
 */
@Service
public class KakaoLoginService {
    public static final String TRANSACTION_COOKIE = "mycheongyak_kakao_tx";
    /** 거래와 연결 대기의 유효 시간이며, 거래 쿠키도 같은 시간 동안 둡니다. */
    public static final Duration TRANSACTION_LIFETIME = Duration.ofMinutes(10);

    private static final Logger LOG = LoggerFactory.getLogger(KakaoLoginService.class);
    private static final int MAX_EMAIL_LENGTH = 254;

    private final KakaoIdentityProvider kakao;
    private final KakaoLoginTransactionRepository kakaoTransactions;
    private final KakaoLinkStore links;
    private final MemberExternalAccountRepository externalAccounts;
    private final MemberAccountRepository accounts;
    private final MemberSessionRepository sessions;
    private final MemberAuthService auth;
    private final InitialNotificationSettings initialSettings;
    private final AccountMailer mailer;
    private final TransactionTemplate transactions;
    private final Clock clock;

    KakaoLoginService(KakaoIdentityProvider kakao, KakaoLoginTransactionRepository kakaoTransactions,
                      KakaoLinkStore links, MemberExternalAccountRepository externalAccounts,
                      MemberAccountRepository accounts, MemberSessionRepository sessions, MemberAuthService auth,
                      InitialNotificationSettings initialSettings, AccountMailer mailer,
                      PlatformTransactionManager transactionManager, Clock clock) {
        this.kakao = kakao;
        this.kakaoTransactions = kakaoTransactions;
        this.links = links;
        this.externalAccounts = externalAccounts;
        this.accounts = accounts;
        this.sessions = sessions;
        this.auth = auth;
        this.initialSettings = initialSettings;
        this.mailer = mailer;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** 알림 수신 선택은 가입(SIGNUP)에서만 받습니다. state와 결속 값은 해시로만 저장합니다. */
    public Start start(KakaoMode mode, Boolean notifyInApp, Boolean notifyEmail) {
        requireConfigured();
        String state = auth.newToken();
        String binding = auth.newToken();
        transactions.executeWithoutResult(status -> {
            var now = sessions.databaseTime();
            kakaoTransactions.save(new KakaoLoginTransaction(MemberAuthService.tokenHash(state),
                    MemberAuthService.tokenHash(binding), KakaoLoginTransaction.Mode.valueOf(mode.name()),
                    notifyInApp, notifyEmail, now, now.plus(TRANSACTION_LIFETIME)));
        });
        return new Start(kakao.authorizationUrl(state), binding);
    }

    /** {@code error}가 있으면 사용자가 취소했거나 카카오가 거절한 콜백입니다. 원문은 기록하지 않습니다. */
    public Result complete(String code, String state, String error, String binding) {
        requireConfigured();
        if (!MemberAuthService.isTokenFormat(state) || !MemberAuthService.isTokenFormat(binding)) {
            throw ApiException.accessDenied();
        }
        var started = consume(MemberAuthService.tokenHash(state), MemberAuthService.tokenHash(binding));
        if (error != null && !error.isBlank()) {
            return fail(started);
        }
        Identity identity;
        try {
            identity = kakao.exchangeCode(code);
        } catch (ApiException ex) {
            return fail(started);
        }
        // 같은 카카오 계정·이메일의 가입이나 탈퇴가 먼저 커밋되면 바뀐 상태로 한 번 더 판단합니다.
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                var result = transactions.execute(status -> settle(started, identity, status));
                if (result != null) {
                    return result;
                }
            } catch (DataIntegrityViolationException ex) {
                LOG.info("카카오 로그인이 다른 계정 변경과 겹쳐 다시 확인합니다.");
            }
        }
        return fail(started);
    }

    /** 소비를 별도 트랜잭션으로 커밋합니다. 결속을 입증하지 못하면 403, 입증했지만 만료·소비된 거래면 409입니다. */
    private KakaoLoginTransaction consume(byte[] stateHash, byte[] bindingHash) {
        var consumed = Objects.requireNonNull(transactions.execute(status ->
                kakaoTransactions.consumeCallback(stateHash, bindingHash)));
        return consumed.orElseThrow(() ->
                kakaoTransactions.existsByStateHashAndBrowserBindingHash(stateHash, bindingHash)
                        ? ApiException.stateConflict() : ApiException.accessDenied());
    }

    /** null이면 겹친 변경 때문에 이번 판단을 되돌린 것입니다. */
    private Result settle(KakaoLoginTransaction started, Identity identity, TransactionStatus status) {
        String subject = identity.providerMemberId();
        var linked = externalAccounts.findByProviderAndSubject(MemberExternalAccount.Provider.KAKAO, subject);
        if (linked.isPresent()) {
            return accounts.findForUpdate(linked.get().memberId())
                    .map(account -> signIn(started, account)).orElse(null);
        }
        String email = normalizeEmail(identity.email());
        var sameEmail = email == null ? Optional.<MemberAccount>empty() : accounts.findByEmail(email);
        if (sameEmail.isPresent()) {
            // 카카오 응답을 기다리는 사이 만료돼 파기된 거래는 연결을 이어 갈 수 없습니다.
            return kakaoTransactions.markLinkPending(started.id(), subject, sameEmail.get().id(),
                    sessions.databaseTime().plus(TRANSACTION_LIFETIME)) == 1 ? Pending.LINK_REQUIRED : Pending.FAILED;
        }
        if (started.mode() != KakaoLoginTransaction.Mode.SIGNUP) {
            kakaoTransactions.finishCallback(started.id(), false);
            return Pending.SIGNUP_REQUIRED;
        }
        // 확인되지 않은 주소를 저장하면 비밀번호 재설정도 못 하는 계정이 남의 주소를 선점하므로 비워 둡니다.
        String ownedEmail = identity.emailVerified() ? email : null;
        var account = accounts.save(new MemberAccount(ownedEmail, null, OffsetDateTime.now(clock)));
        if (externalAccounts.linkKakao(account.id(), subject, sessions.databaseTime()) != 1) {
            status.setRollbackOnly();
            return null;
        }
        initialSettings.initialize(account.id(), started.notifyInApp(),
                started.notifyEmail() && ownedEmail != null);
        return signIn(started, account);
    }

    private Result signIn(KakaoLoginTransaction started, MemberAccount account) {
        var session = auth.issueSession(account, MemberSession.AuthMethod.KAKAO);
        kakaoTransactions.finishCallback(started.id(), true);
        return new SignedIn(session);
    }

    private Result fail(KakaoLoginTransaction started) {
        transactions.executeWithoutResult(status -> kakaoTransactions.finishCallback(started.id(), false));
        return Pending.FAILED;
    }

    /** 탈퇴·비밀번호 재설정과 같이 회원 행을 먼저 잠급니다. 연결 충돌은 거래 소비를 커밋한 뒤 409로 알립니다. */
    public void link(long memberId, UUID sessionId, String binding) {
        if (!MemberAuthService.isTokenFormat(binding)) {
            throw ApiException.accessDenied();
        }
        byte[] bindingHash = MemberAuthService.tokenHash(binding);
        var outcome = Objects.requireNonNull(transactions.execute(status -> {
            var account = accounts.findForUpdate(memberId).orElseThrow(ApiException::authenticationRequired);
            auth.requireRecentLogin(memberId, sessionId, MemberSession.AuthMethod.PASSWORD);
            String verifiedEmail = account.emailVerifiedAt() == null ? null : account.email();
            var result = links.complete(memberId, bindingHash);
            if (result == KakaoLinkStore.Result.NO_UNIQUE_LIVE_TRANSACTION
                    && !kakaoTransactions.existsByBrowserBindingHashAndLinkMemberId(bindingHash, memberId)) {
                throw ApiException.accessDenied();
            }
            return new LinkOutcome(result, verifiedEmail);
        }));
        if (outcome.result() != KakaoLinkStore.Result.LINKED) {
            throw ApiException.stateConflict();
        }
        if (outcome.verifiedEmail() != null) {
            mailer.dispatch(() -> Optional.of(mailer.kakaoLinked(outcome.verifiedEmail())));
        }
    }

    private void requireConfigured() {
        if (!kakao.configured()) {
            throw ApiException.dependencyUnavailable();
        }
    }

    /** 가입과 같은 규칙으로 맞춥니다. 저장할 수 없는 모양이면 이메일이 없는 것으로 봅니다. */
    private static String normalizeEmail(String email) {
        if (email == null) {
            return null;
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        return normalized.length() <= MAX_EMAIL_LENGTH && normalized.matches("[^\\s@]+@[^\\s@]+") ? normalized : null;
    }

    public enum KakaoMode {
        LOGIN, SIGNUP
    }

    /** {@code binding}은 시작한 브라우저의 쿠키로만 내보냅니다. */
    public record Start(URI authorizationUrl, String binding) {
        @Override
        public String toString() {
            return "Start";
        }
    }

    public sealed interface Result {
    }

    public record SignedIn(AccessSession session) implements Result {
    }

    /** 로그인하지 않고 끝난 결과입니다. */
    public enum Pending implements Result {
        SIGNUP_REQUIRED, LINK_REQUIRED, FAILED
    }

    private record LinkOutcome(KakaoLinkStore.Result result, String verifiedEmail) {
        @Override
        public String toString() {
            return "LinkOutcome";
        }
    }
}
