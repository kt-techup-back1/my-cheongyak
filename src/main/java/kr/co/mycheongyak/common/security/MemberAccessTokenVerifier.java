package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Access JWT의 서명, 클레임, 활성 세션을 모두 검증합니다. 발급은 회원 인증 서비스의 책임입니다. */
@Component
final class MemberAccessTokenVerifier {
    private final JwtDecoder decoder;
    private final String issuer;
    private final String audience;
    private final ActiveMemberSession sessions;
    private final Clock clock;

    MemberAccessTokenVerifier(Environment environment, ActiveMemberSession sessions, Clock clock) {
        issuer = environment.getProperty("my-cheongyak.jwt.issuer", "");
        audience = environment.getProperty("my-cheongyak.jwt.audience", "");
        String secret = environment.getProperty("my-cheongyak.jwt.secret-base64", "");
        this.sessions = sessions;
        this.clock = clock;
        decoder = configureDecoder(secret);
    }

    AuthenticatedMember verify(String token) {
        if (decoder == null) {
            throw ApiException.authenticationRequired();
        }
        TokenClaims claims;
        try {
            Jwt jwt = decoder.decode(token);
            claims = claims(jwt);
        } catch (JwtException | IllegalArgumentException ex) {
            throw ApiException.authenticationRequired();
        }
        return sessions.findRole(claims.sessionId(), claims.memberId(), OffsetDateTime.now(clock))
                .filter(role -> role == claims.role())
                .map(role -> new AuthenticatedMember(claims.memberId(), role))
                .orElseThrow(ApiException::authenticationRequired);
    }

    private TokenClaims claims(Jwt jwt) {
        var now = clock.instant();
        var issuedAt = jwt.getIssuedAt();
        var expiresAt = jwt.getExpiresAt();
        if (!issuer.equals(jwt.getClaimAsString("iss")) || !List.of(audience).equals(jwt.getAudience())
                || issuedAt == null || expiresAt == null || issuedAt.isAfter(now) || !expiresAt.isAfter(now)
                || !expiresAt.isAfter(issuedAt)) {
            throw ApiException.authenticationRequired();
        }
        String subject = jwt.getSubject();
        Object sid = jwt.getClaims().get("sid");
        Object role = jwt.getClaims().get("role");
        if (subject == null || !subject.matches("[1-9][0-9]{0,18}")
                || !(sid instanceof String sessionId) || !(role instanceof String roleName)) {
            throw ApiException.authenticationRequired();
        }
        UUID id = UUID.fromString(sessionId);
        if (!id.toString().equals(sessionId)) {
            throw ApiException.authenticationRequired();
        }
        return new TokenClaims(Long.parseLong(subject), id, AuthenticatedMember.MemberRole.valueOf(roleName));
    }

    private JwtDecoder configureDecoder(String secret) {
        if (secret.isBlank() && issuer.isBlank() && audience.isBlank()) {
            return null;
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("JWT 검증 키의 Base64 형식을 확인하세요.");
        }
        if (key.length < 32 || issuer.isBlank() || audience.isBlank()) {
            throw new IllegalStateException("JWT 검증에는 발급자, 대상, 32바이트 이상의 키가 필요합니다.");
        }
        var jwtDecoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256")).build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        jwtDecoder.setJwtValidator(timestamps);
        return jwtDecoder;
    }

    private record TokenClaims(long memberId, UUID sessionId, AuthenticatedMember.MemberRole role) {
    }
}
