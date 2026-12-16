package kr.co.mycheongyak.member.account.application;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessToken;
import kr.co.mycheongyak.member.account.application.MemberAuthService.TokenType;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Access JWT를 서명합니다. 검증은 {@code common.security.MemberAccessTokenVerifier}가 같은 설정으로 합니다.
 * 설정값의 형식(Base64, 32바이트 이상)은 시작할 때 검증기가 확인합니다.
 */
@Component
class AccessTokenIssuer {
    private static final Duration LIFETIME = Duration.ofMinutes(15);

    private final Environment environment;
    private final Clock clock;

    AccessTokenIssuer(Environment environment, Clock clock) {
        this.environment = environment;
        this.clock = clock;
    }

    AccessToken issue(long memberId, String role, UUID sessionId) {
        String secret = environment.getProperty("my-cheongyak.jwt.secret-base64", "");
        if (secret.isBlank()) {
            throw new IllegalStateException("Access 토큰을 발급하려면 JWT 설정이 필요합니다.");
        }
        var key = new SecretKeySpec(Base64.getDecoder().decode(secret), "HmacSHA256");
        var issuedAt = clock.instant();
        var claims = JwtClaimsSet.builder()
                .issuer(environment.getRequiredProperty("my-cheongyak.jwt.issuer"))
                .audience(List.of(environment.getRequiredProperty("my-cheongyak.jwt.audience")))
                .subject(Long.toString(memberId))
                .claim("role", role)
                .claim("sid", sessionId.toString())
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(LIFETIME))
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        var jwt = new NimbusJwtEncoder(new ImmutableSecret<>(key))
                .encode(JwtEncoderParameters.from(header, claims));
        return new AccessToken(jwt.getTokenValue(), TokenType.BEARER, (int) LIFETIME.toSeconds());
    }
}
