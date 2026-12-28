package kr.co.mycheongyak.integration.mail;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
        return new MockEnvironment().withProperty("my-cheongyak.resend.api-key", "re_stub")
                .withProperty("my-cheongyak.resend.from", "origin@example.invalid");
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
        assertBlocked(sender(new MockEnvironment().withProperty("my-cheongyak.resend.from", "origin@example.invalid")));
        assertBlocked(sender(new MockEnvironment().withProperty("my-cheongyak.resend.api-key", "re_stub")));
        assertBlocked(sender(configured().withProperty("my-cheongyak.resend.api-key", " ")));
    }

    @Test
    void bootRunDefaultLocalUsesFakeEvenWithCredentials() {
        var environment = configured();
        environment.setDefaultProfiles("local");
        var fake = assertInstanceOf(MailConfiguration.FakeMailSender.class, sender(environment));
        assertInstanceOf(TransactionalMailSender.Accepted.class, fake.send("key", "target", "title", "content"));
        assertBlocked(sender(environment, "demo"));
    }

    @Test
    void mixedDefaultsAreBlockedAndExplicitProfilesTakePrecedence() {
        var environment = configured();
        environment.setDefaultProfiles("default", "local");
        assertBlocked(sender(environment));
        environment.setDefaultProfiles("other");
        assertBlocked(sender(environment));
        assertInstanceOf(MailConfiguration.FakeMailSender.class, sender(environment, "test"));
    }

    @Test
    void requestFactoryUsesAgreedTimeouts() {
        var factory = MailConfiguration.requestFactory();
        var http = (HttpClient) ReflectionTestUtils.getField(factory, "httpClient");
        assertEquals(Duration.ofSeconds(3), http.connectTimeout().orElseThrow());
        assertEquals(Duration.ofSeconds(5), ReflectionTestUtils.getField(factory, "readTimeout"));
    }

    @Test
    void applicationYamlResolvesBothEnvironmentVariables() throws IOException {
        var environment = new MockEnvironment().withProperty("RESEND_API_KEY", " re_stub ")
                .withProperty("RESEND_FROM", " origin@example.invalid ");
        var yaml = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        environment.getPropertySources().addLast(yaml.getFirst());
        var adapter = assertInstanceOf(ResendMailSender.class, sender(environment));
        assertTrue("re_stub".equals(ReflectionTestUtils.getField(adapter, "apiKey")));
        assertTrue("origin@example.invalid".equals(ReflectionTestUtils.getField(adapter, "from")));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void warnsOnlyOnceAtStartupAndNeverPrintsValues(CapturedOutput output) {
        var noKey = sender(configured().withProperty("my-cheongyak.resend.api-key", " "));
        assertBlocked(noKey);
        assertBlocked(noKey);
        assertEquals(1L, output.getAll().lines().filter(line -> line.contains("RESEND_API_KEY")).count());
        assertFalse(output.getAll().contains("RESEND_FROM"));
        var noFrom = sender(configured().withProperty("my-cheongyak.resend.from", ""));
        assertBlocked(noFrom);
        assertEquals(1L, output.getAll().lines().filter(line -> line.contains("RESEND_FROM")).count());
        assertFalse(output.getAll().contains("re_stub") || output.getAll().contains("origin@example.invalid"));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void bothMissingNamesShareOneWarning(CapturedOutput output) {
        assertBlocked(sender(new MockEnvironment()));
        assertEquals(1L, output.getAll().lines().filter(line -> line.contains("메일 발송 설정 누락")).count());
        assertTrue(output.getAll().contains("RESEND_API_KEY, RESEND_FROM"));
    }

    @Test
    void demoOnlyDelegatesExactAllowlistedRecipientAndFailsClosedWithoutAList() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var config = new MailConfiguration() {
            @Override
            TransactionalMailSender resend(org.springframework.core.env.Environment environment) {
                return (key, recipient, subject, message) -> {
                    calls.incrementAndGet();
                    return new TransactionalMailSender.Accepted("fixture");
                };
            }
        };
        var env = new MockEnvironment();
        env.setActiveProfiles("demo");
        String inbox = java.util.UUID.randomUUID() + "@example.invalid";
        for (String empty : java.util.List.of("", "   ", ", ,")) {
            env.setProperty("my-cheongyak.notifications.mail.recipients", empty);
            assertEquals(TransactionalMailSender.Failure.PERMANENT_FAILURE,
                    config.transactionalMailSender(env).send("key", inbox, "title", "content"));
        }
        env.setProperty("my-cheongyak.notifications.mail.recipients", "  " + inbox + " , " + inbox);
        var guarded = config.transactionalMailSender(env);
        for (String other : java.util.List.of("x" + inbox, inbox + ".invalid", inbox + "," + inbox, "")) {
            assertEquals(TransactionalMailSender.Failure.PERMANENT_FAILURE, guarded.send("key", other, "title", "content"));
        }
        assertEquals(0, calls.get());
        assertInstanceOf(TransactionalMailSender.Accepted.class, guarded.send("key", inbox, "title", "content"));
        assertEquals(1, calls.get());
    }

    private void assertBlocked(TransactionalMailSender sender) {
        assertEquals(TransactionalMailSender.Failure.PERMANENT_FAILURE,
                sender.send("key", "target", "title", "content"));
    }
}
