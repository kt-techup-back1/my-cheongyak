package kr.co.mycheongyak.integration.mail;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class MailConfigurationTest {
    private TransactionalMailSender sender(MockEnvironment environment, String... profiles) {
        environment.setActiveProfiles(profiles);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(environment);
            context.register(MailConfiguration.class);
            context.refresh();
            return context.getBean(TransactionalMailSender.class);
        }
    }

    private MockEnvironment configured() {
        return new MockEnvironment().withProperty("my-cheongyak.resend.api-key", "stub")
                .withProperty("my-cheongyak.resend.from", "origin");
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "shared-dev", "development", "test"})
    void developmentNeverUsesNetwork(String profile) {
        var fake = assertInstanceOf(MailConfiguration.FakeMailSender.class, sender(configured(), profile));
        assertInstanceOf(TransactionalMailSender.Accepted.class, fake.send("key", "target", "title", "content"));
        assertInstanceOf(MailConfiguration.FakeMailSender.class, sender(new MockEnvironment(), "local", profile));
    }

    @ParameterizedTest
    @ValueSource(strings = {"demo", "prod", "default", "other"})
    void nonDevelopmentProfilesBlockEvenWithCredentials(String profile) {
        assertBlocked(sender(configured(), profile));
        assertBlocked(sender(configured(), "test", profile));
    }

    @Test
    void noActiveProfileSelectsResend() {
        assertInstanceOf(ResendMailSender.class, sender(configured()));
    }

    @Test
    void missingSettingsAllowStartupButNeverReportAcceptance() {
        assertBlocked(sender(new MockEnvironment()));
        assertBlocked(sender(new MockEnvironment().withProperty("my-cheongyak.resend.from", "origin")));
        assertBlocked(sender(new MockEnvironment().withProperty("my-cheongyak.resend.api-key", "stub")));
        assertBlocked(sender(configured().withProperty("my-cheongyak.resend.api-key", " ")));
    }

    private void assertBlocked(TransactionalMailSender sender) {
        assertEquals(TransactionalMailSender.Failure.PERMANENT_FAILURE,
                sender.send("key", "target", "title", "content"));
    }
}
