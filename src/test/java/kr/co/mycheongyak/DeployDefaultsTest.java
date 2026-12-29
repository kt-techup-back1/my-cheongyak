package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공개 배포 기본값({@code deploy/app-defaults.env})의 환경변수 이름이 실제 설정에 적용되는지 확인합니다(#374).
 * 설정 키의 이름을 바꾸고 이 파일을 빠뜨리면, 배포에서만 조용히 기본값으로 돌아가므로 여기서 막습니다.
 */
class DeployDefaultsTest {
    @Test
    void publicDeploymentDefaultsOverrideTheDemoProfile() throws IOException {
        var deployed = environment(defaults());

        assertThat(deployed.getActiveProfiles()).containsExactly("demo");
        assertThat(deployed.getProperty("my-cheongyak.walking.cache-enabled", Boolean.class)).isFalse();
        assertThat(deployed.getProperty("my-cheongyak.privacy.family-profile-collection-enabled", Boolean.class)).isTrue();
        assertThat(deployed.getProperty("my-cheongyak.privacy.sensitive-profile-collection-enabled", Boolean.class, false)).isFalse();
        assertThat(deployed.getProperty("my-cheongyak.purge.enabled", Boolean.class)).isTrue();
        assertThat(deployed.getProperty("server.forward-headers-strategy")).isEqualTo("native");
        assertThat(deployed.getProperty("my-cheongyak.auth.sign-in-enabled", Boolean.class)).isFalse();
        assertThat(deployed.getProperty("my-cheongyak.demo-sample-data.enabled", Boolean.class)).isTrue();
    }

    /** 위 값이 파일 없이도 같다면 검증이 의미가 없으므로, demo 프로필만으로는 반대임을 확인합니다. */
    @Test
    void demoProfileAloneHasTheOppositeValues() {
        var demo = environment(Map.of("SPRING_PROFILES_ACTIVE", "demo"));

        assertThat(demo.getProperty("my-cheongyak.walking.cache-enabled", Boolean.class)).isTrue();
        assertThat(demo.getProperty("my-cheongyak.purge.enabled", Boolean.class)).isFalse();
        assertThat(demo.getProperty("server.forward-headers-strategy")).isEqualTo("none");
        assertThat(demo.getProperty("my-cheongyak.auth.sign-in-enabled", Boolean.class)).isTrue();
        assertThat(demo.getProperty("my-cheongyak.demo-sample-data.enabled", Boolean.class)).isFalse();
    }

    /** 예시 파일이 안내하는 기본값이 실제 기본값과 달라지지 않게 합니다. */
    @Test
    void exampleListsEveryDefaultWithTheSameValue() throws IOException {
        var example = Files.readAllLines(Path.of("deploy/app.env.example"));
        defaults().forEach((name, value) -> {
            if (!name.equals("SPRING_PROFILES_ACTIVE")) {
                assertThat(example).contains("#" + name + "=" + value);
            }
        });
    }

    /** 문제가 생겼을 때 app.env에 적는 이름으로 가족 정보 수집이 실제로 꺼지는지 확인합니다(docs/DEPLOYMENT.md). */
    @Test
    void familyCollectionCanBeTurnedOff() throws IOException {
        var values = defaults();
        assertThat(values).containsKey("MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED");
        values.put("MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED", "false");

        assertThat(environment(values).getProperty("my-cheongyak.privacy.family-profile-collection-enabled", Boolean.class)).isFalse();
    }

    /** 회원 탈퇴를 연 뒤 app.env에 적는 이름으로 가입·로그인이 실제로 열리는지 확인합니다(docs/DEPLOYMENT.md). */
    @Test
    void signInCanBeTurnedOnAfterWithdrawalOpens() throws IOException {
        var values = defaults();
        values.put("SIGN_IN_ENABLED", "true");

        assertThat(environment(values).getProperty("my-cheongyak.auth.sign-in-enabled", Boolean.class)).isTrue();
    }

    /** 태아 수는 동의 화면이 든 이미지(#376)에서만 켜야 하므로 예시 값은 꺼짐이고, 같은 이름으로 켤 수 있어야 합니다. */
    @Test
    void sensitiveCollectionStaysOffUntilTurnedOnByName() throws IOException {
        var name = "MYCHEONGYAK_PRIVACY_SENSITIVEPROFILECOLLECTIONENABLED";
        var key = "my-cheongyak.privacy.sensitive-profile-collection-enabled";
        assertThat(defaults()).doesNotContainKey(name);
        assertThat(read("deploy/app.env.example")).containsEntry(name, "false");

        var values = defaults();
        values.put(name, "false");
        assertThat(environment(values).getProperty(key, Boolean.class)).isFalse();
        values.put(name, "true");
        assertThat(environment(values).getProperty(key, Boolean.class)).isTrue();
    }

    private static Map<String, Object> defaults() throws IOException {
        return read("deploy/app-defaults.env");
    }

    private static Map<String, Object> read(String file) throws IOException {
        var values = new LinkedHashMap<String, Object>();
        for (String line : Files.readAllLines(Path.of(file))) {
            if (!line.isBlank() && !line.startsWith("#")) {
                var parts = line.split("=", 2);
                values.put(parts[0], parts[1]);
            }
        }
        return values;
    }

    /** 이 PC의 환경변수 대신 주어진 값만 두고 application.yml을 실제 시작과 같은 순서로 읽습니다. Bean은 만들지 않습니다. */
    private static ConfigurableEnvironment environment(Map<String, Object> variables) {
        var environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        var application = new SpringApplication(Empty.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setEnvironment(environment);
        application.setLogStartupInfo(false);
        application.setBannerMode(Banner.Mode.OFF);
        try (var context = application.run()) {
            return context.getEnvironment();
        }
    }

    static class Empty {
    }
}
