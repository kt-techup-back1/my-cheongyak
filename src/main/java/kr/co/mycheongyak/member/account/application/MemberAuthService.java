package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeToken;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeTokenRepository;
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

/** 회원 인증 업무를 처리합니다. 검증된 요청과 쿠키 결속값을 받으며, 메일 발송은 {@link AccountMailer}에 맡깁니다. */
@Service
public class MemberAuthService {
    public static final String REFRESH_COOKIE = "mycheongyak_refresh";
    public static final String KAKAO_TRANSACTION_COOKIE = "mycheongyak_kakao_tx";

    private static final Duration SESSION_LIFETIME = Duration.ofDays(14);
    /** 탈퇴처럼 되돌릴 수 없는 요청에서 "최근 재인증"으로 인정하는 시간입니다(보안 요구사항 4절). */
    private static final Duration RECENT_LOGIN_LIFETIME = Duration.ofMinutes(5);
    private static final Duration PASSWORD_RESET_LIFETIME = Duration.ofMinutes(30);
    private static final Duration EMAIL_VERIFICATION_LIFETIME = Duration.ofHours(24);

    private final MemberSessionRepository sessions;
    private final MemberAccountRepository accounts;
    private final MemberOneTimeTokenRepository oneTimeTokens;
    private final AccountMailer mailer;
    private final InitialNotificationSettings initialSettings;
    private final AccessTokenIssuer accessTokens;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom tokenRandom = new SecureRandom();
    /** 비밀번호가 72바이트를 넘어도 잘리지 않도록 BCrypt 대신 PBKDF2를 씁니다. 접두어로 이후 방식 교체를 구분합니다. */
    private final PasswordEncoder passwords = new DelegatingPasswordEncoder("pbkdf2", Map.of("pbkdf2",
            new Pbkdf2PasswordEncoder("", 16, 600_000,
                    Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256)));
    /** 없는 계정도 같은 시간이 걸리게 비교하는 대상입니다. */
    private final String absentPasswordHash;

    private final long reuseGraceSeconds;

    MemberAuthService(MemberSessionRepository sessions, MemberAccountRepository accounts,
                      MemberOneTimeTokenRepository oneTimeTokens, AccountMailer mailer,
                      InitialNotificationSettings initialSettings, AccessTokenIssuer accessTokens,
                      PlatformTransactionManager transactionManager, Clock clock,
                      @Value("${my-cheongyak.security.refresh-reuse-grace-seconds:10}") long reuseGraceSeconds) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.oneTimeTokens = oneTimeTokens;
        this.mailer = mailer;
        this.initialSettings = initialSettings;
        this.accessTokens = accessTokens;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.reuseGraceSeconds = reuseGraceSeconds;
        this.absentPasswordHash = passwords.encode(newToken());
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
        String refresh = newToken();
        var now = sessions.databaseTime();
        var session = sessions.save(new MemberSession(memberId, MemberSession.AuthMethod.PASSWORD,
                tokenHash(refresh), now, now.plus(SESSION_LIFETIME)));
        return new AccessSession(accessTokens.issue(memberId, account.role().name(), session.id()),
                refresh, SESSION_LIFETIME);
    }

    /** 같은 글자가 입력기에 따라 다른 바이트가 되지 않도록 해시 전에 NFC로 맞춥니다(NIST SP 800-63B). */
    private static String normalizePassword(String password) {
        return Normalizer.normalize(password, Normalizer.Form.NFC);
    }

    private String newToken() {
        var bytes = new byte[32];
        tokenRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Transactional
    public ReissueResult reissue(String refresh) {
        return reissue(refresh, this::issueAfterRotation);
    }

    /** 절대 만료는 늘리지 않습니다. 쿠키 수명은 DB 시각 기준으로 남은 시간입니다. */
    private AccessSession issueAfterRotation(Rotation rotation) {
        var account = accounts.findById(rotation.memberId()).orElseThrow(ApiException::authenticationRequired);
        return new AccessSession(
                accessTokens.issue(rotation.memberId(), account.role().name(), rotation.sessionId()),
                rotation.refresh(), Duration.between(sessions.databaseTime(), rotation.expiresAt()));
    }

    /** 응답 발급 실패 시 회전도 롤백됩니다. 발급 콜백은 외부 부작용 없이 응답 값만 만듭니다. */
    @Transactional
    public ReissueResult reissue(String refresh, Function<Rotation, AccessSession> issuer) {
        if (!isTokenFormat(refresh)) {
            return ReissueResult.Rejected.KEEP_COOKIE;
        }
        byte[] hash = tokenHash(refresh);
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
            String next = newToken();
            if (sessions.rotate(session.id(), hash, tokenHash(next), now) != 1) {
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

    /** 현재 값이나 직전 값이 일치하는 이 브라우저의 세션만 폐기합니다. 일치하는 세션이 없어도 성공입니다. */
    @Transactional
    public void logout(String refresh) {
        if (isTokenFormat(refresh)) {
            sessions.logout(tokenHash(refresh), sessions.databaseTime());
        }
    }

    /** 가입 여부와 처리 시간이 응답에 드러나지 않도록 조회·발급·발송을 모두 응답 뒤에 처리합니다. */
    public void requestPasswordReset(String normalizedEmail) {
        mailer.dispatch(() -> transactions.execute(status -> accounts.findByEmail(normalizedEmail)
                .flatMap(found -> accounts.findForUpdate(found.id()))
                // 비밀번호가 없는 계정(외부 로그인 전용)에는 재설정으로 비밀번호를 새로 만들지 않습니다.
                .filter(account -> account.passwordHash() != null)
                .map(account -> mailer.passwordReset(account.email(), issueOneTimeToken(account.id(),
                        MemberOneTimeToken.Purpose.PASSWORD_RESET, PASSWORD_RESET_LIFETIME)))));
    }

    public void confirmPasswordReset(String token, String password) {
        byte[] hash = oneTimeTokenHash(token);
        // 느린 해시 계산은 회원 행을 잠그기 전에 끝냅니다.
        String passwordHash = passwords.encode(normalizePassword(password));
        transactions.executeWithoutResult(status -> {
            var account = consumeOneTimeToken(MemberOneTimeToken.Purpose.PASSWORD_RESET, hash);
            var now = sessions.databaseTime();
            account.changePasswordHash(passwordHash, now);
            sessions.revokeForPasswordReset(account.id(), now);
        });
    }

    /** 이미 확인했거나 주소가 없는 계정에는 보내지 않습니다. 다시 요청하면 이전 링크는 무효입니다. */
    public void requestEmailVerification(long memberId) {
        var mail = transactions.execute(status -> accounts.findForUpdate(memberId)
                .filter(account -> account.email() != null && account.emailVerifiedAt() == null)
                .map(account -> mailer.emailVerification(account.email(), issueOneTimeToken(account.id(),
                        MemberOneTimeToken.Purpose.EMAIL_VERIFICATION, EMAIL_VERIFICATION_LIFETIME))));
        mailer.dispatch(() -> mail);
    }

    public void confirmEmailVerification(String token) {
        byte[] hash = oneTimeTokenHash(token);
        transactions.executeWithoutResult(status ->
                consumeOneTimeToken(MemberOneTimeToken.Purpose.EMAIL_VERIFICATION, hash)
                        .verifyEmail(sessions.databaseTime()));
    }

    /** 원문은 메일로만 나가고 DB에는 해시만 남깁니다. 호출자의 트랜잭션에서 실행합니다. */
    private String issueOneTimeToken(long memberId, MemberOneTimeToken.Purpose purpose, Duration lifetime) {
        String token = newToken();
        var now = sessions.databaseTime();
        oneTimeTokens.replace(memberId, purpose, tokenHash(token), now, now.plus(lifetime));
        return token;
    }

    /** 로그인과 같이 회원 행을 먼저 잠근 뒤 토큰을 소비합니다. 없는·만료된·쓴 토큰은 구분하지 않습니다. */
    private MemberAccount consumeOneTimeToken(MemberOneTimeToken.Purpose purpose, byte[] hash) {
        var account = oneTimeTokens.findMemberId(purpose, hash)
                .flatMap(accounts::findForUpdate)
                .orElseThrow(ApiException::invalidRequest);
        if (oneTimeTokens.consume(purpose, hash).isEmpty()) {
            throw ApiException.invalidRequest();
        }
        return account;
    }

    private static byte[] oneTimeTokenHash(String token) {
        if (!isTokenFormat(token)) {
            throw ApiException.invalidRequest();
        }
        return tokenHash(token);
    }

    public KakaoRedirect startKakaoLogin(KakaoMode mode, Boolean notifyInApp, Boolean notifyEmail) {
        // TODO(김한욱, #180): 카카오 로그인·가입을 시작합니다.
        //   - 로그인인지 가입인지(mode)와 알림 수신 선택을 로그인 거래(kakao_login_transaction)에 저장합니다.
        //   - 같은 브라우저인지 확인할 쿠키를 발급하고, 카카오 로그인 화면 주소(인가 URL)를 돌려줍니다.
        throw ApiException.notImplemented();
    }

    public KakaoRedirect completeKakaoLogin(String code, String state, String error, String bindingCookie) {
        // TODO(김한욱, #180): 카카오에서 돌아온 요청(콜백)을 처리합니다.
        //   - state·브라우저 쿠키·만료를 확인하고 거래를 가장 먼저 사용 처리합니다. 실패한 시도도 다시 쓸 수 없어야 합니다.
        //   - 연결된 회원은 로그인합니다. 미가입자는 가입 화면에서 시작했으면 가입하고, 로그인 화면에서 시작했으면 가입 화면으로 보냅니다.
        //   - 이메일이 같은 기존 계정은 자동 연결하지 않고 LINK_PENDING(본인 확인 대기)으로 둡니다. 사용자 취소·토큰 교환 오류는 이와 구분합니다.
        //   - 302 Location 주소에 토큰·이메일·카카오 회원번호를 넣지 않습니다.
        throw ApiException.notImplemented();
    }

    public void completeKakaoLink(long memberId, UUID sessionId, String bindingCookie) {
        // TODO(김한욱, #180): 연결 대기 중인 카카오 계정을 로그인한 회원에게 연결합니다.
        //   - 조건: 최근 재인증(비밀번호 로그인 5분 이내 제안), 거래에 기록한 회원·브라우저 쿠키 일치, 만료 전.
        //   - 계정 연결과 거래 상태 기록을 한 트랜잭션에 저장합니다. 동시에 두 번 요청하면 하나만 성공하고 중복 연결은 409입니다.
        throw ApiException.notImplemented();
    }

    /**
     * 최근에 다시 로그인한 회원의 행을 삭제합니다. 프로필·알림·세션 등 소유 데이터는 FK CASCADE로 함께 지워집니다.
     * 로그인·비밀번호 재설정과 같이 회원 행을 먼저 잠가, 기다리는 사이 끊긴 세션으로는 탈퇴할 수 없게 합니다.
     */
    @Transactional
    public void withdraw(long memberId, UUID sessionId) {
        var account = accounts.findForUpdate(memberId).orElseThrow(ApiException::authenticationRequired);
        var now = sessions.databaseTime();
        var session = sessions.findByIdAndMemberId(sessionId, memberId)
                .filter(current -> current.revokedAt() == null && current.expiresAt().isAfter(now))
                .orElseThrow(ApiException::authenticationRequired);
        var requiredMethod = account.passwordHash() == null
                ? MemberSession.AuthMethod.KAKAO : MemberSession.AuthMethod.PASSWORD;
        // 재발급은 생성 시각을 바꾸지 않으므로 오래된 로그인이 최근 로그인으로 바뀌지 않습니다.
        if (session.authMethod() != requiredMethod
                || session.createdAt().plus(RECENT_LOGIN_LIFETIME).isBefore(now)) {
            throw ApiException.accessDenied();
        }
        // TODO(김한욱, #180): 카카오로 연결된 회원은 탈퇴를 커밋한 뒤 카카오 연결 해제를 요청합니다.
        //   - 회원번호는 회원 행을 지우기 전에 읽습니다. 외부 호출은 트랜잭션 밖에서 합니다.
        //   - 실패해도 탈퇴는 유지하고 1회 재시도한 뒤 회원번호 없이 지표와 경고 로그만 남깁니다.
        accounts.delete(account);
    }

    private static boolean isTokenFormat(String refresh) {
        return refresh != null && refresh.matches("[A-Za-z0-9_-]{43}");
    }

    private static byte[] tokenHash(String token) {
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
