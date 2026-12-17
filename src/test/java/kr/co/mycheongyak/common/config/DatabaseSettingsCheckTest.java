package kr.co.mycheongyak.common.config;

import kr.co.mycheongyak.MyCheongyakApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DB 접속 설정 실수를 DB에 연결하기 전에 잡아내는지 검사합니다(Docker 불필요).
 * 설정값에는 비밀번호가 섞일 수 있으므로, 안내 문구에 값이 그대로 나오지 않는지도 함께 확인합니다.
 */
@ExtendWith(OutputCaptureExtension.class)
class DatabaseSettingsCheckTest {
    private static final String LOCAL_URL = "jdbc:postgresql://127.0.0.1:15432/mycheongyak";
    private static final String SESSION_POOLER =
            "jdbc:postgresql://aws-0-ap-northeast-2.pooler.supabase.com:5432/postgres?sslmode=require";

    /** DB 설정 실수는 무엇이 틀렸는지 알려주되, 안내 문구에 비밀번호가 찍히지 않는지 확인합니다. */
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "${DATABASE_URL}; app; pw; DATABASE_URL 값이 없습니다",
        "''; app; pw; DATABASE_URL 값이 없습니다",
        "jdbc:postgresql://127.0.0.1:15432/db; ${DATABASE_USERNAME}; pw; DATABASE_USERNAME 값이 없습니다",
        "jdbc:postgresql://127.0.0.1:15432/db; app; ${DATABASE_PASSWORD}; DATABASE_PASSWORD 값이 없습니다",
        "postgresql://app:s3cret@db.example.com:5432/postgres; app; pw; jdbc:postgresql://",
        "postgres://app:s3cret@db.example.com:5432/postgres; app; pw; jdbc:postgresql://",
        "127.0.0.1:5432/postgres; app; pw; jdbc:postgresql://",
        "jdbc:postgresql://app:s3cret@db.example.com:5432/postgres; app; pw; 주소 안의 계정",
        "\"jdbc:postgresql://127.0.0.1:15432/db\"; app; pw; DATABASE_URL 값을 감싼 따옴표",
        "jdbc:postgresql://127.0.0.1:15432/db; app; \"s3cret\"; DATABASE_PASSWORD 값을 감싼 따옴표",
        "jdbc:postgresql://127.0.0.1:15432/db; app; 's3cret '; DATABASE_PASSWORD 값의 앞뒤 공백",
        "jdbc:postgresql://127.0.0.1:15432/db; app; [YOUR-PASSWORD]; 자리표시자",
        "jdbc:postgresql://[POOLER-HOST]:5432/postgres; app; pw; 자리표시자",
        "jdbc:postgresql://x.pooler.supabase.com:6543/postgres; app.ref; pw; Session pooler",
        "jdbc:postgresql://x.pooler.supabase.com:5432/postgres; app; pw; PROJECT-REF"
    })
    void explainsWhatIsWrongWithoutEchoingValues(String url, String username, String password, String hint) {
        var problems = DatabaseSettingsCheck.problems(environment(url, username, password));

        assertThat(String.join("\n", problems)).contains(hint).doesNotContain("s3cret");
    }

    /** 지원하는 접속 주소(Supabase 등)를 잘못된 설정으로 거절하지 않는지 확인합니다. */
    @ParameterizedTest
    @CsvSource({
        LOCAL_URL + ", mycheongyak",
        SESSION_POOLER + ", app.abcdefgh",
        "jdbc:postgresql://db.abcdefgh.supabase.co:5432/postgres?sslmode=require, app",
        "jdbc:postgresql://x.pooler.supabase.com:6543/postgres?prepareThreshold=0, app.abcdefgh",
        "jdbc:postgresql://[::1]:5432/mycheongyak, mycheongyak"
    })
    void acceptsSupportedConnectionSettings(String url, String username) {
        assertThat(DatabaseSettingsCheck.problems(environment(url, username, "p@ss/w?rd"))).isEmpty();
    }

    /** local로 켰는데 원격 DB 주소면 막는지 확인합니다. local은 마이그레이션을 자동 실행해 공용 DB를 바꿀 수 있습니다. */
    @ParameterizedTest
    @ValueSource(strings = {
        SESSION_POOLER,
        "jdbc:postgresql://db.abcdefgh.supabase.co:5432/postgres",
        "jdbc:postgresql://db.example.test:5432/postgres"
    })
    void refusesToRunTheLocalProfileAgainstARemoteDatabase(String url) {
        var environment = environment(url, "app.abcdefgh", "pw");
        environment.setActiveProfiles("local");

        assertThat(String.join("\n", DatabaseSettingsCheck.problems(environment))).contains("local 프로필");
    }

    /** 기본 주소는 내 PC여도 다른 설정 키로 원격 주소를 덮어쓰면 막는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"spring.flyway.url", "spring.datasource.hikari.jdbc-url"})
    void refusesARemoteOverrideEvenWhenTheDatasourceIsLocal(String property) {
        var environment = environment(LOCAL_URL, "mycheongyak", "pw")
                .withProperty(property, SESSION_POOLER);
        environment.setActiveProfiles("local");

        assertThat(String.join("\n", DatabaseSettingsCheck.problems(environment)))
                .contains(property).doesNotContain(SESSION_POOLER);
    }

    /** local에서 localhost·127.0.0.1·[::1]은 허용하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {LOCAL_URL, "jdbc:postgresql://localhost/db", "jdbc:postgresql://[::1]:5432/db"})
    void acceptsLoopbackConnectionsInLocalProfile(String url) {
        var environment = environment(url, "mycheongyak", "pw");
        environment.setActiveProfiles("local");

        assertThat(DatabaseSettingsCheck.problems(environment)).isEmpty();
    }

    /** 설정이 틀리면 DB에 접속하기 전에 읽을 수 있는 안내와 함께 서버가 멈추는지 확인합니다. */
    @Test
    void stopsTheApplicationWithAReadableReportBeforeConnecting(CapturedOutput output) {
        var application = new SpringApplicationBuilder(MyCheongyakApplication.class);

        assertThatThrownBy(() -> application.run("--spring.profiles.active=shared-dev", "--server.port=0",
                "--spring.datasource.url=postgresql://app:s3cret@db.example.com:5432/postgres",
                "--spring.datasource.username=app", "--spring.datasource.password=pw"))
                .isInstanceOf(DatabaseSettingsException.class);

        assertThat(output).contains("APPLICATION FAILED TO START", "jdbc:postgresql://", "docs/LOCAL_SETUP.md")
                .doesNotContain("s3cret", "HikariPool");
    }

    /** Flyway 주소만 원격으로 덮어쓴 경우에도 마이그레이션 실행 전에 멈추는지 확인합니다. */
    @Test
    void stopsLocalStartupBeforeFlywayCanConnectToAnOverride(CapturedOutput output) {
        var application = new SpringApplicationBuilder(MyCheongyakApplication.class);

        assertThatThrownBy(() -> application.run("--spring.profiles.active=local", "--server.port=0",
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/review",
                "--spring.flyway.url=jdbc:postgresql://db.example.test:5432/review"))
                .isInstanceOf(DatabaseSettingsException.class);

        assertThat(output).contains("APPLICATION FAILED TO START", "spring.flyway.url")
                .doesNotContain("db.example.test", "HikariPool");
    }

    private static MockEnvironment environment(String url, String username, String password) {
        return new MockEnvironment()
                .withProperty("spring.datasource.url", url)
                .withProperty("spring.datasource.username", username)
                .withProperty("spring.datasource.password", password);
    }
}
