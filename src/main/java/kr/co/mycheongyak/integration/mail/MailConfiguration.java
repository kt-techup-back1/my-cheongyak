package kr.co.mycheongyak.integration.mail;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

import kr.co.mycheongyak.common.integration.DemoMailProfile;
import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class MailConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(MailConfiguration.class);
    private static final Set<String> FAKE_PROFILES = Set.of("local", "shared-dev", "development", "test");

    @Bean
    TransactionalMailSender transactionalMailSender(Environment environment) {
        String[] active = environment.getActiveProfiles();
        String[] profiles = active.length == 0 ? environment.getDefaultProfiles() : active;
        // bootRun은 활성 프로필을 지정하지 않고 기본 프로필만 local로 설정한다.
        if (profiles.length > 0 && FAKE_PROFILES.containsAll(Arrays.asList(profiles))) {
            return new FakeMailSender();
        }
        if (DemoMailProfile.isActive(environment)) {
            return demoSender(environment.getProperty("my-cheongyak.notifications.mail.recipients", ""), resend(environment));
        }
        if (active.length != 0 || profiles.length != 1 || !"default".equals(profiles[0])) {
            return (key, recipient, subject, message) -> TransactionalMailSender.Failure.PERMANENT_FAILURE;
        }

        return resend(environment);
    }

    /** demo에서는 수신자 전체 문자열이 허용된 단일 주소와 일치할 때만 공급자를 호출한다. */
    static TransactionalMailSender demoSender(String configured, TransactionalMailSender delegate) {
        var allowed = Arrays.stream(configured.split(",")).map(String::strip)
                .filter(address -> address.matches("[^\\s@,;<>\\p{Cntrl}]+@[^\\s@,;<>\\p{Cntrl}]+"))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return (key, recipient, subject, message) -> recipient != null && allowed.contains(recipient)
                ? delegate.send(key, recipient, subject, message)
                : TransactionalMailSender.Failure.PERMANENT_FAILURE;
    }

    TransactionalMailSender resend(Environment environment) {
        String key = environment.getProperty("my-cheongyak.resend.api-key", "");
        String from = environment.getProperty("my-cheongyak.resend.from", "");
        var missing = new ArrayList<String>();
        if (key.isBlank()) {
            missing.add("RESEND_API_KEY");
        }
        if (from.isBlank()) {
            missing.add("RESEND_FROM");
        }
        if (!missing.isEmpty()) {
            LOG.warn("메일 발송 설정 누락: {}", String.join(", ", missing));
        }
        return new ResendMailSender(RestClient.builder().requestFactory(requestFactory()).build(), key, from);
    }

    static JdkClientHttpRequestFactory requestFactory() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return factory;
    }

    static final class FakeMailSender implements TransactionalMailSender {
        @Override
        public Result send(String idempotencyKey, String recipient, String subject, String message) {
            return new Accepted("fake-" + UUID.randomUUID());
        }
    }
}
