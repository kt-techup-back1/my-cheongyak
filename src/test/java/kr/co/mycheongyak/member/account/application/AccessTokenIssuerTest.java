package kr.co.mycheongyak.member.account.application;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenIssuerTest {
    @Test
    void refusesToIssueWithoutSigningConfiguration() {
        var issuer = new AccessTokenIssuer(new MockEnvironment(), Clock.systemUTC());

        assertThatThrownBy(() -> issuer.issue(1, "USER", UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
    }
}
