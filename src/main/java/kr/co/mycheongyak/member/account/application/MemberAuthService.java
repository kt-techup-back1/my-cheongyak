package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberSession;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** 회원 인증 업무를 처리합니다. 검증된 요청과 쿠키 결속값을 받고 실제 외부 호출은 하지 않습니다. */
@Service
public class MemberAuthService {
    public static final String REFRESH_COOKIE = "mycheongyak_refresh";
    public static final String KAKAO_TRANSACTION_COOKIE = "mycheongyak_kakao_tx";

    private static final Duration SESSION_LIFETIME = Duration.ofDays(14);

    private final MemberSessionRepository sessions;
    private final MemberAccountRepository accounts;
    private final InitialNotificationSettings initialSettings;
    private final AccessTokenIssuer accessTokens;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom refreshRandom = new SecureRandom();
    /** 비밀번호가 72바이트를 넘어도 잘리지 않도록 BCrypt 대신 PBKDF2를 씁니다. 접두어로 이후 방식 교체를 구분합니다. */
    private final PasswordEncoder passwords = new DelegatingPasswordEncoder("pbkdf2", Map.of("pbkdf2",
            new Pbkdf2PasswordEncoder("", 16, 600_000,
                    Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256)));
    /** 없는 계정도 같은 시간이 걸리게 비교하는 대상입니다. */
    private final String absentPasswordHash;

    private final long reuseGraceSeconds;

    MemberAuthService(MemberSessionRepository sessions, MemberAccountRepository accounts,
                      InitialNotificationSettings initialSettings, AccessTokenIssuer accessTokens,
                      PlatformTransactionManager transactionManager, Clock clock,
                      @Value("${mycheongyak.security.refresh-reuse-grace-seconds:10}") long reuseGraceSeconds) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.initialSettings = initialSettings;
        this.accessTokens = accessTokens;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.reuseGraceSeconds = reuseGraceSeconds;
        this.absentPasswordHash = passwords.encode(newRefresh());
    }

    public void signUp(String normalizedEmail, String password, boolean inApp, boolean email) {
        // 느린 해시 계산 동안 DB 연결을 잡지 않도록 트랜잭션 밖에서 먼저 만듭니다.
        String passwordHash = passwords.encode(normalizePassword(password));
        transactions.executeWithoutResult(status -> {
            var account = create(new MemberAccount(normalizedEmail, passwordHash, OffsetDateTime.now(clock)));
            initialSettings.initialize(account.id(), inApp, email);
        });
    }

    private MemberAccount create(MemberAccount account) {
        try {
            return accounts.save(account);
        } catch (DataIntegrityViolationException ex) {
            if (ex.getCause() instanceof ConstraintViolationException violation
                    && "member_email_key".equals(violation.getConstraintName())) {
                throw ApiException.emailExists();
            }
            throw ex;
        }
    }

    public AccessSession login(String normalizedEmail, String password) {
        var account = accounts.findByEmail(normalizedEmail).orElse(null);
        String passwordHash = account == null ? null : account.passwordHash();
        boolean matches = passwords.matches(normalizePassword(password),
                passwordHash == null ? absentPasswordHash : passwordHash);
        if (passwordHash == null || !matches) {
            throw ApiException.authenticationRequired();
        }
        return Objects.requireNonNull(transactions.execute(status -> startSession(account.id(), passwordHash)));
    }

    private AccessSession startSession(long memberId, String verifiedPasswordHash) {
        // 확인과 발급 사이에 비밀번호 변경·탈퇴가 끝났다면 세션을 만들지 않습니다.
        var account = accounts.findForUpdate(memberId)
                .filter(current -> verifiedPasswordHash.equals(current.passwordHash()))
                .orElseThrow(ApiException::authenticationRequired);
        String refresh = newRefresh();
        var now = sessions.databaseTime();
        var session = sessions.save(new MemberSession(memberId, MemberSession.AuthMethod.PASSWORD,
                refreshHash(refresh), now, now.plus(SESSION_LIFETIME)));
        return new AccessSession(accessTokens.issue(memberId, account.role().name(), session.id()),
                refresh, SESSION_LIFETIME);
    }

    /** 같은 글자가 입력기에 따라 다른 바이트가 되지 않도록 해시 전에 NFC로 맞춥니다(NIST SP 800-63B). */
    private static String normalizePassword(String password) {
        return Normalizer.normalize(password, Normalizer.Form.NFC);
    }

    private String newRefresh() {
        var bytes = new byte[32];
        refreshRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Transactional
    public ReissueResult reissue(String refresh) {
        return reissue(refresh, rotation -> {
            // TODO(김한욱, #82): 회전 결과의 동일 sid, 절대 만료, 새 Refresh로 응답을 발급합니다.
            throw ApiException.notImplemented();
        });
    }

    /** 응답 발급 실패 시 회전도 롤백됩니다. 발급 콜백은 외부 부작용 없이 응답 값만 만듭니다. */
    @Transactional
    public ReissueResult reissue(String refresh, Function<Rotation, AccessSession> issuer) {
        if (refresh == null || !refresh.matches("[A-Za-z0-9_-]{43}")) {
            return ReissueResult.Rejected.KEEP_COOKIE;
        }
        byte[] hash = refreshHash(refresh);
        var matches = sessions.findByRefreshHashForUpdate(hash);
        if (matches.size() != 1) {
            return ReissueResult.Rejected.KEEP_COOKIE;
        }
        var session = matches.getFirst();
        var now = sessions.databaseTime();
        if (session.revokedAt() != null || !session.expiresAt().isAfter(now)) {
            return ReissueResult.Rejected.EXPIRE_COOKIE;
        }
        if (session.matchesCurrentRefreshHash(hash)) {
            String next = newRefresh();
            if (sessions.rotate(session.id(), hash, refreshHash(next), now) != 1) {
                return ReissueResult.Rejected.KEEP_COOKIE;
            }
            return Objects.requireNonNull(
                    issuer.apply(new Rotation(session.id(), session.memberId(), session.expiresAt(), next)));
        }
        if (session.rotatedAt() != null && now.isAfter(session.rotatedAt().plusSeconds(reuseGraceSeconds))) {
            sessions.revokeForReuse(session.id(), now);
            return ReissueResult.Rejected.EXPIRE_COOKIE;
        }
        return ReissueResult.Rejected.KEEP_COOKIE;
    }

    public record Rotation(UUID sessionId, long memberId, OffsetDateTime expiresAt, String refresh) {
        @Override
        public String toString() {
            return "Rotation";
        }
    }

    public sealed interface ReissueResult {
        enum Rejected implements ReissueResult { KEEP_COOKIE, EXPIRE_COOKIE }
    }

    public String logout(String refresh) {
        // TODO(김한욱, #82): 현재와 직전 Refresh 해시에 해당하는 세션을 폐기하고 쿠키를 만료합니다.
        throw ApiException.notImplemented();
    }

    public void requestPasswordReset(String normalizedEmail) {
        // TODO(김한욱, #181): 가입 여부를 노출하지 않고 일회성 토큰을 등록한 뒤 커밋 후 메일을 요청합니다.
        throw ApiException.notImplemented();
    }

    public void confirmPasswordReset(String token, String password) {
        // TODO(김한욱, #181): 유효 토큰 소비, 비밀번호 갱신, 전 세션 폐기를 하나의 트랜잭션에 묶습니다.
        throw ApiException.notImplemented();
    }

    public void requestEmailVerification(long memberId) {
        // TODO(김한욱, #181): 현재 가입 주소를 대상으로 일회성 확인 토큰을 교체하고 커밋 뒤 발송합니다.
        throw ApiException.notImplemented();
    }

    public void confirmEmailVerification(String token) {
        // TODO(김한욱, #181): 토큰을 한 번 소비하고 해당 회원의 이메일 소유 확인 시각을 기록합니다.
        throw ApiException.notImplemented();
    }

    public KakaoRedirect startKakaoLogin(KakaoMode mode, Boolean notifyInApp, Boolean notifyEmail) {
        // TODO(김한욱, #180): mode와 수신 선택을 거래에 저장하고 브라우저 결속 쿠키와 인가 URL을 발급합니다.
        throw ApiException.notImplemented();
    }

    public KakaoRedirect completeKakaoLogin(String code, String state, String error, String bindingCookie) {
        // TODO(김한욱, #180): state·결속값·만료를 확인해 거래를 먼저 소비하고, 공급자 오류와 계정 연결 대기를 구분합니다.
        throw ApiException.notImplemented();
    }

    public void completeKakaoLink(long memberId, UUID sessionId, String bindingCookie) {
        // TODO(김한욱, #180): 최근 재인증, 거래 소유·결속, 만료를 확인하고 계정 연결 및 거래 상태 기록을 원자 처리합니다.
        throw ApiException.notImplemented();
    }

    public String withdraw(long memberId, UUID sessionId) {
        // TODO(김한욱, #182): 최근 재인증 후 회원 삭제와 FK 파기를 완료하고 커밋 뒤 카카오 연결 해제를 요청합니다.
        throw ApiException.notImplemented();
    }

    private static byte[] refreshHash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", ex);
        }
    }

    public enum KakaoMode {
        LOGIN, SIGNUP
    }

    /** 토큰 또는 쿠키 값이 디버그 출력에 섞이지 않게 합니다. */
    public record AccessSession(AccessToken token, String refresh, Duration refreshLifetime) implements ReissueResult {
        @Override
        public String toString() {
            return "AccessSession";
        }
    }

    public record AccessToken(String accessToken, TokenType tokenType, int expiresInSeconds) {
        @Override
        public String toString() {
            return "AccessToken";
        }
    }

    public enum TokenType {
        @com.fasterxml.jackson.annotation.JsonProperty("Bearer")
        BEARER
    }

    public record KakaoRedirect(URI location, String setCookieHeader) {
        @Override
        public String toString() {
            return "KakaoRedirect";
        }
    }
}
