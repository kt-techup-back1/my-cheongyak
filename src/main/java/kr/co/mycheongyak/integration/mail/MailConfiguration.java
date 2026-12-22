package kr.co.mycheongyak.integration.mail;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class MailConfiguration {
    private static final Set<String> FAKE_PROFILES = Set.of("local", "shared-dev", "development", "test");

    @Bean
    TransactionalMailSender transactionalMailSender(Environment environment) {
        String[] profiles = environment.getActiveProfiles();
        if (profiles.length > 0) {
            // demo 또는 미등록 프로필이 섞이면 모의 접수도 허용하지 않는다.
            if (FAKE_PROFILES.containsAll(Arrays.asList(profiles))) {
                return new FakeMailSender();
            }
            return (key, recipient, subject, message) -> TransactionalMailSender.Failure.PERMANENT_FAILURE;
        }
        String key = environment.getProperty("my-cheongyak.resend.api-key", "");
        String from = environment.getProperty("my-cheongyak.resend.from", "");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return new ResendMailSender(RestClient.builder().requestFactory(factory).build(), key, from);
    }

    static final class FakeMailSender implements TransactionalMailSender {
        @Override
        public Result send(String idempotencyKey, String recipient, String subject, String message) {
            return new Accepted("fake-" + UUID.randomUUID());
        }
    }
}
