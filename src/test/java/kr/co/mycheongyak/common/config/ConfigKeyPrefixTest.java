package kr.co.mycheongyak.common.config;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ratelimit.RateLimitSettings;
import kr.co.mycheongyak.common.ratelimit.RateLimitSettings.Limit;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 설정 키 접두사는 my-cheongyak입니다(#363). Spring Boot는 이름의 하이픈을 무시해 옛 접두사도 같은 키로 읽으므로,
 * 옛 표기의 재유입은 파일 검색으로만 잡힙니다. 바인딩 테스트는 게이트와 요청 제한 값이 그대로인지 확인합니다.
 */
class ConfigKeyPrefixTest {
    // 메트릭 이름(rate_limit, purge)과 패키지 이름은 설정 키가 아니므로 걸리지 않습니다.
    private static final Pattern OLD_KEY = Pattern.compile(
            "\\$\\{mycheongyak\\.|ConfigurationProperties\\(\"mycheongyak"
                    + "|(?<![./])mycheongyak\\.(rate-limit|privacy|security|walking)|^mycheongyak:");
    private static final String FAMILY_ENV = "MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED";

    @Test
    void oldPrefixConfigKeysDoNotComeBack() throws IOException {
        var found = new ArrayList<String>();
        for (String root : List.of("src", ".github/workflows", "docs", "산출물/02_설계문서",
                "frontend/README.md", ".env.example", "compose.yaml")) {
            try (Stream<Path> files = Files.walk(Path.of(root))) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(path -> path.toString().matches(".*\\.(java|ya?ml|properties|md|example)")).toList()) {
                    var lines = Files.readAllLines(file);
                    for (int i = 0; i < lines.size(); i++) {
                        if (OLD_KEY.matcher(lines.get(i)).find()) {
                            found.add(file + ":" + (i + 1));
                        }
                    }
                }
            }
        }

        assertThat(found).isEmpty();
    }

    @Test
    void personalInformationGatesAreOffByDefault() {
        try (var context = policyContext(Map.of())) {
            var policy = context.getBean(ProfileCollectionPolicy.class);

            assertThat(policy.familyEnabled()).isFalse();
            var unbornAnswers = JsonMapper.builder().build().readTree("{\"unbornChildCount\":1}");
            assertThatThrownBy(() -> policy.requireAllowed(unbornAnswers)).isInstanceOf(ApiException.class);
        }
    }

    @Test
    void demoFamilyGateCanBeTurnedOffByEnvironmentVariable() {
        try (var demo = policyContext(Map.of(), "demo");
             var closed = policyContext(Map.of(FAMILY_ENV, "false"), "demo")) {
            assertThat(demo.getBean(ProfileCollectionPolicy.class).familyEnabled()).isTrue();
            assertThat(closed.getBean(ProfileCollectionPolicy.class).familyEnabled()).isFalse();
        }
    }

    @Test
    void rateLimitValuesBindFromApplicationYaml() {
        var settings = Binder.get(environment(Map.of()))
                .bind("my-cheongyak.rate-limit", RateLimitSettings.class).get();

        assertThat(settings).isEqualTo(new RateLimitSettings(10_000, Duration.ofHours(2), Map.ofEntries(
                limit("global", 300, Duration.ofMinutes(1)),
                limit("read", 120, Duration.ofMinutes(1)),
                limit("write", 30, Duration.ofMinutes(1)),
                limit("auth", 10, Duration.ofMinutes(1)),
                limit("reissue", 30, Duration.ofMinutes(1)),
                limit("account", 5, Duration.ofMinutes(15)),
                limit("signup", 5, Duration.ofMinutes(10)),
                limit("email", 10, Duration.ofHours(1)),
                limit("email-target", 3, Duration.ofHours(1)),
                limit("token", 10, Duration.ofMinutes(10)),
                limit("compute", 60, Duration.ofMinutes(1)),
                limit("external", 20, Duration.ofMinutes(1)),
                limit("walking-service", 1000, Duration.ofDays(1)),
                limit("kakao-service", 120, Duration.ofMinutes(1)),
                limit("admin-service", 1, Duration.ofMinutes(5)),
                limit("recommendation", 20, Duration.ofMinutes(1))),
                Map.of("reissue", "reissue"), 3));
    }

    private static Map.Entry<String, Limit> limit(String name, long requests, Duration period) {
        return Map.entry(name, new Limit(requests, period));
    }

    private static AnnotationConfigApplicationContext policyContext(Map<String, Object> variables,
                                                                    String... profiles) {
        var context = new AnnotationConfigApplicationContext();
        context.setEnvironment(environment(variables, profiles));
        context.register(ProfileCollectionPolicy.class);
        context.refresh();
        return context;
    }

    /** 실행한 PC의 환경 변수는 빼고, 실제 application.yml을 주어진 환경 변수·프로필로 읽습니다. */
    private static StandardEnvironment environment(Map<String, Object> variables, String... profiles) {
        var environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null, profiles);
        ConfigurationPropertySources.attach(environment);
        return environment;
    }
}
