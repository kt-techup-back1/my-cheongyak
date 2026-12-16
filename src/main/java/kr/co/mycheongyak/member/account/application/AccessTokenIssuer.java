package kr.co.mycheongyak.member.account.application;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import kr.co.mycheongyak.common.security.AccessTokenSettings;
import kr.co.mycheongyak.member.account.application.MemberAuthService.AccessToken;
import kr.co.mycheongyak.member.account.application.MemberAuthService.TokenType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Access JWT를 서명합니다. 검증은 {@code common.security}가 같은 {@link AccessTokenSettings}로 합니다. */
@Component
class AccessTokenIssuer {
    private static final Duration LIFETIME = Duration.ofMinutes(15);

    private final AccessTokenSettings settings;
    private final Clock clock;

    AccessTokenIssuer(AccessTokenSettings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    AccessToken issue(long memberId, String role, UUID sessionId) {
        var values = settings.required();
        var issuedAt = clock.instant();
        var claims = JwtClaimsSet.builder()
                .issuer(values.issuer())
                .audience(List.of(values.audience()))
                .subject(Long.toString(memberId))
                .claim("role", role)
                .claim("sid", sessionId.toString())
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(LIFETIME))
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        var jwt = new NimbusJwtEncoder(new ImmutableSecret<>(values.key()))
                .encode(JwtEncoderParameters.from(header, claims));
        return new AccessToken(jwt.getTokenValue(), TokenType.BEARER, (int) LIFETIME.toSeconds());
    }
}
