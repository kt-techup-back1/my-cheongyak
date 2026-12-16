package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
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

    MemberAccessTokenVerifier(AccessTokenSettings settings, ActiveMemberSession sessions, Clock clock) {
        var values = settings.find();
        issuer = values.map(AccessTokenSettings.Values::issuer).orElse("");
        audience = values.map(AccessTokenSettings.Values::audience).orElse("");
        this.sessions = sessions;
        this.clock = clock;
        decoder = values.map(value -> configureDecoder(value.key())).orElse(null);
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
        return sessions.findRole(claims.sessionId(), claims.memberId())
                .filter(role -> role == claims.role())
                .map(role -> new AuthenticatedMember(claims.memberId(), role, claims.sessionId()))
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

    private JwtDecoder configureDecoder(SecretKey key) {
        var jwtDecoder = NimbusJwtDecoder.withSecretKey(key).build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        jwtDecoder.setJwtValidator(timestamps);
        return jwtDecoder;
    }

    private record TokenClaims(long memberId, UUID sessionId, AuthenticatedMember.MemberRole role) {
    }
}
