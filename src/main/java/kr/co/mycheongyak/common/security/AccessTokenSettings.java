package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/**
 * Access JWT의 발급과 검증이 함께 쓰는 설정입니다.
 *
 * <ul>
 *   <li>세 값을 모두 비운 개발 프로필: 실행마다 임의 키를 만듭니다. 저장소에 개발용 키가 없어 운영에서 쓸 수 없습니다.</li>
 *   <li>세 값을 모두 비운 demo: 로그인을 켜면 임의 키를 만들고, 끄면 토큰을 쓰지 않습니다.</li>
 *   <li>그 밖(프로필 없음 = 운영): 설정이 없거나 잘못되면 시작에 실패합니다.</li>
 * </ul>
 */
@Component
public final class AccessTokenSettings {
    private static final SecureRandom KEY_RANDOM = new SecureRandom();

    private final Values values;

    AccessTokenSettings(Environment environment) {
        String issuer = environment.getProperty("my-cheongyak.jwt.issuer", "");
        String audience = environment.getProperty("my-cheongyak.jwt.audience", "");
        String secret = environment.getProperty("my-cheongyak.jwt.secret-base64", "");
        if (!issuer.isBlank() || !audience.isBlank() || !secret.isBlank()) {
            values = configured(issuer, audience, secret);
        } else if (environment.matchesProfiles(ScaffoldingProfiles.DEVELOPMENT) || environment.matchesProfiles("demo")
                && environment.getProperty("my-cheongyak.auth.sign-in-enabled", Boolean.class, false)) {
            values = generated();
        } else if (environment.matchesProfiles("demo")) {
            values = null;
        } else {
            throw new IllegalStateException(
                    "ACCESS_JWT_ISSUER, ACCESS_JWT_AUDIENCE, ACCESS_JWT_SECRET_BASE64를 설정하세요.");
        }
    }

    public Values required() {
        return find().orElseThrow(() -> new IllegalStateException("이 환경은 Access 토큰을 사용하지 않습니다."));
    }

    Optional<Values> find() {
        return Optional.ofNullable(values);
    }

    private static Values configured(String issuer, String audience, String secret) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("ACCESS_JWT_SECRET_BASE64의 Base64 형식을 확인하세요.");
        }
        if (key.length < 32 || issuer.isBlank() || audience.isBlank()) {
            throw new IllegalStateException(
                    "ACCESS_JWT_ISSUER, ACCESS_JWT_AUDIENCE와 32바이트 이상의 ACCESS_JWT_SECRET_BASE64가 모두 필요합니다.");
        }
        return new Values(issuer, audience, new SecretKeySpec(key, "HmacSHA256"));
    }

    private static Values generated() {
        var key = new byte[32];
        KEY_RANDOM.nextBytes(key);
        LoggerFactory.getLogger(AccessTokenSettings.class)
                .info("JWT 설정이 없어 이번 실행에만 쓰는 개발용 키를 만들었습니다. 재시작하면 이전 Access 토큰은 401입니다.");
        return new Values("mycheongyak-development", "mycheongyak-development", new SecretKeySpec(key, "HmacSHA256"));
    }

    @Override
    public String toString() {
        return "AccessTokenSettings";
    }

    public record Values(String issuer, String audience, SecretKey key) {
        @Override
        public String toString() {
            return "AccessTokenSettings.Values";
        }
    }
}
