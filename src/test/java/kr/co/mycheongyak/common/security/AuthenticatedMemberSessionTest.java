package kr.co.mycheongyak.common.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthenticatedMemberSessionTest {
    /** 검증된 토큰의 회원·세션 ID만 전달되고, 세션 ID 없는 로그인 객체는 만들 수 없는지 확인합니다. */
    @Test
    void propagatesOnlyVerifiedSessionIdentity() throws Exception {
        var now = Instant.parse("2026-12-16T00:00:00Z");
        byte[] key = new SecureRandom().generateSeed(32);
        UUID sessionId = UUID.randomUUID();
        var environment = new MockEnvironment().withProperty("my-cheongyak.jwt.issuer", "fixture-issuer")
                .withProperty("my-cheongyak.jwt.audience", "fixture-audience")
                .withProperty("my-cheongyak.jwt.secret-base64", Base64.getEncoder().encodeToString(key));
        var verifier = new MemberAccessTokenVerifier(new AccessTokenSettings(environment), (id, member) -> {
            assertThat(id).isEqualTo(sessionId);
            assertThat(member).isEqualTo(1);
            return Optional.of(AuthenticatedMember.MemberRole.USER);
        }, Clock.fixed(now, ZoneOffset.UTC));
        var claims = new JWTClaimsSet.Builder().issuer("fixture-issuer").audience("fixture-audience").subject("1")
                .issueTime(Date.from(now.minusSeconds(1))).expirationTime(Date.from(now.plusSeconds(60)))
                .claim("sid", sessionId.toString()).claim("role", "USER").build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new MACSigner(key));

        assertThat(verifier.verify(jwt.serialize()).sessionId()).isEqualTo(sessionId);
        assertThatThrownBy(() -> new AuthenticatedMember(1, AuthenticatedMember.MemberRole.USER, null))
                .isInstanceOf(NullPointerException.class);
    }
}
