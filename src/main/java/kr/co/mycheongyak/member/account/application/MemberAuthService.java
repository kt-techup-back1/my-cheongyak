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
            // TODO(김한욱, #82): 재발급에 성공하면 새 Access와 새 Refresh를 돌려줍니다. 잠금·교체·재사용 탐지는 이미 구현돼 있어 이 발급 부분만 채웁니다.
            //   - 값: 세션 ID와 만료 시각은 rotation의 것을 그대로 씁니다. refreshLifetime은 만료 시각에서 DB 현재 시각을 뺀 남은 시간이며 14일로 다시 늘리지 않습니다(Rotation에는 현재 시각이 없습니다).
            //   - 토큰: Rotation에는 권한(role)이 없으므로 회원을 조회한 뒤 accessTokens.issue(회원 ID, 권한, 세션 ID)를 호출합니다.
            //   - 노출: reissue·logout은 아직 개발 프로필 전용입니다. MemberSignInController처럼 운영에도 여는 것까지가 작업 범위입니다.
            //   - 확인: 같은 Refresh로 20개를 동시에 보내면 200은 1번, 나머지는 401입니다. 발급이 실패하면 토큰 교체도 되돌아갑니다.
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
        // TODO(김한욱, #82): 로그아웃한 브라우저의 로그인 세션을 폐기합니다.
        //   - 대상: 받은 Refresh가 현재 값이거나 직전 값인 세션만 폐기합니다. 같은 회원의 다른 기기 세션은 남깁니다.
        //   - 결과: 폐기한 세션의 Access·Refresh는 401이고, Refresh 쿠키는 만료시킵니다.
        //   - 주의: application은 common.web을 쓸 수 없습니다. 반환 타입을 바꾸고 Controller에서 AuthHttp.refreshCookie("", Duration.ZERO)로 쿠키를 만료시킵니다.
        throw ApiException.notImplemented();
    }

    public void requestPasswordReset(String normalizedEmail) {
        // TODO(김한욱, #181): 비밀번호 재설정 메일을 요청받습니다.
        //   - 가입한 이메일이든 아니든 응답이 같아야 합니다. 다르면 남의 가입 여부를 알아낼 수 있습니다.
        //   - 일회성 토큰은 해시만 저장하고, DB 커밋이 끝난 뒤에 메일을 보냅니다. 메일 실패를 성공으로 기록하지 않습니다.
        //   - 메일 발송은 TransactionalMailSender를 씁니다. 실제 구현체와 테스트용 대역은 #187 담당입니다.
        throw ApiException.notImplemented();
    }

    public void confirmPasswordReset(String token, String password) {
        // TODO(김한욱, #181): 메일로 받은 토큰으로 비밀번호를 바꿉니다.
        //   - 토큰은 한 번만 성공합니다. 다시 쓰거나, 만료됐거나, 새 토큰으로 교체된 이전 토큰이면 실패합니다.
        //   - 비밀번호 변경과 모든 로그인 세션 폐기를 한 트랜잭션에 묶습니다. 하나가 실패하면 둘 다 되돌립니다.
        //   - 순서: 해시 계산은 트랜잭션 밖에서 하고, 안에서는 회원 행을 먼저 잠급니다. 그래야 옛 비밀번호로 만든 세션이 남지 않습니다.
        //   - 새 비밀번호도 normalizePassword(NFC)를 거쳐 같은 PasswordEncoder로 저장합니다.
        throw ApiException.notImplemented();
    }

    public void requestEmailVerification(long memberId) {
        // TODO(김한욱, #181): 로그인한 회원의 가입 이메일로 소유 확인 메일을 보냅니다.
        //   - 기존 확인 토큰은 새 것으로 교체해 이전 링크를 못 쓰게 합니다.
        //   - DB 커밋이 끝난 뒤에 발송합니다.
        throw ApiException.notImplemented();
    }

    public void confirmEmailVerification(String token) {
        // TODO(김한욱, #181): 메일로 받은 토큰이 유효하면 그 회원의 이메일 소유 확인 시각을 기록합니다.
        //   - 토큰은 한 번만 쓸 수 있습니다. 확인 시각이 있는 회원에게만 알림 메일을 보냅니다(#187).
        throw ApiException.notImplemented();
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

    public String withdraw(long memberId, UUID sessionId) {
        // TODO(김한욱, #182): 회원 탈퇴를 처리합니다.
        //   - 착수 전: 법적 보존 의무를 확인해 #182 코멘트와 ERD 6절에 먼저 기록합니다.
        //   - 최근 재인증(5분 제안)이 아니면 거절하고 아무것도 지우지 않습니다.
        //   - 회원 행을 실제로 삭제하면 프로필·알림·세션 등은 FK CASCADE로 함께 지워집니다. 공고 같은 공공 데이터는 남습니다.
        //   - 카카오 연결 해제는 커밋 뒤에 요청합니다. 실패해도 탈퇴는 유지하고 1회 재시도한 뒤 회원번호 없이 로그만 남깁니다.
        //   - 주의: 쿠키 만료는 logout처럼 Controller에서 처리합니다.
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
