package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.UUID;
import java.util.function.Function;

/** 회원 인증의 후속 구현 시작점입니다. 검증된 요청과 쿠키 결속값을 받고 실제 외부 호출은 하지 않습니다. */
@Service
public class MemberAuthService {
    public static final String REFRESH_COOKIE = "mycheongyak_refresh";
    public static final String KAKAO_TRANSACTION_COOKIE = "mycheongyak_kakao_tx";

    private final MemberSessionRepository sessions;
    private final SecureRandom refreshRandom = new SecureRandom();

    private final long reuseGraceSeconds;

    MemberAuthService(MemberSessionRepository sessions,
                      @Value("${mycheongyak.security.refresh-reuse-grace-seconds:10}") long reuseGraceSeconds) {
        this.sessions = sessions;
        this.reuseGraceSeconds = reuseGraceSeconds;
    }

    public void signUp(String normalizedEmail, String password, boolean inApp, boolean email) {
        // TODO(김한욱, #81): 비밀번호 해시와 계정, 명시적으로 선택한 수신 설정 12행을 같은 트랜잭션에서 저장합니다.
        throw ApiException.notImplemented();
    }

    public AccessSession login(String normalizedEmail, String password) {
        // TODO(김한욱, #81): 존재하지 않는 계정과 잘못된 비밀번호를 같은 실패로 처리한 뒤 유효한 로그인에서만 세션을 발급합니다.
        throw ApiException.notImplemented();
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
            var bytes = new byte[32];
            refreshRandom.nextBytes(bytes);
            String next = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (sessions.rotate(session.id(), hash, refreshHash(next), now) != 1) {
                return ReissueResult.Rejected.KEEP_COOKIE;
            }
            return java.util.Objects.requireNonNull(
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
    public record AccessSession(AccessToken token, String setCookieHeader) implements ReissueResult {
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
