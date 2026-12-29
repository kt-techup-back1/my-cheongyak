package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 새 demo DB에 문래 표본 공고를 넣는 절차를 배포와 같은 조건으로 확인합니다(#373).
 * <p>마이그레이션은 소유자 계정으로 적용하고, 앱은 {@code scripts/prod/01-grants.sql}의 최소 권한 계정으로 실행합니다.
 */
@Testcontainers
class DemoSampleDataIntegrationTest {
    private static final String APP_ROLE = "my_cheongyak_app";
    private static final String APP_PASSWORD = "container-only";
    private static final String ENABLE = "--DEMO_SAMPLE_DATA_ENABLED=true";
    private static final String INSERT_NOTICE = """
            insert into announcement (source, house_manage_no, notice_no, title, region, source_status,
                revision, notice_fingerprint, updated_at, last_seen_at)
            values ('CHEONGYAKHOME', ?, ?, '수집한 공고', 'SEOUL', 'ACTIVE', 1, 'collected', now(), now())""";

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17.12-alpine").withUsername("postgres");

    private JdbcTemplate owner;
    private JdbcTemplate app;

    @BeforeEach
    void deployEmptyDatabase() throws Exception {
        owner = jdbc(POSTGRES.getUsername(), POSTGRES.getPassword());
        app = jdbc(APP_ROLE, APP_PASSWORD);
        owner.execute("drop schema public cascade");
        owner.execute("create schema public");
        owner.execute("do $$ begin if not exists (select 1 from pg_roles where rolname = '" + APP_ROLE
                + "') then create role " + APP_ROLE + " login password '" + APP_PASSWORD + "'; end if; end $$");
        Flyway.configure().dataSource(owner.getDataSource()).load().migrate();
        POSTGRES.copyFileToContainer(MountableFile.forHostPath("scripts"), "/scripts");
        var grants = POSTGRES.execInContainer("psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "postgres",
                "-d", POSTGRES.getDatabaseName(), "-f", "/scripts/prod/01-grants.sql");
        assertThat(grants.getExitCode()).as(grants.getStderr()).isZero();
    }

    /** 표본 적재를 켜고 두 번 실행해도 문래 공고와 하위 자료가 한 번만 들어가고, 가상 표본은 섞이지 않는지 확인합니다. */
    @Test
    void enabledDemoLoadsMunraeOnceWithTheRestrictedAccount() throws Exception {
        for (int run = 0; run < 2; run++) {
            try (var demo = start("demo", ENABLE); var client = HttpClient.newHttpClient()) {
                long id = owner.queryForObject("select id from announcement", Long.class);
                var detail = get(client, demo, "/api/v1/announcements/" + id);
                assertThat(detail.statusCode()).isEqualTo(200);
                var body = new JsonMapper().readTree(detail.body());
                AnnouncementResponseContract.verify(body);
                assertThat(body.path("title").asString()).isEqualTo("해링턴 플레이스 문래");
                assertThat(get(client, demo, "/api/v1/announcements").body()).contains("해링턴 플레이스 문래");
            }
            assertThat(owner.queryForObject("""
                    select concat_ws(',', (select count(*) from announcement), (select count(*) from notice_complex),
                        (select count(*) from announcement_supply), (select count(*) from housing_model),
                        (select count(*) from housing_model_supply), (select count(*) from announcement_schedule))""",
                    String.class)).as("실행 %d회차", run + 1).isEqualTo("1,1,7,3,21,8");
        }
        // 연결 관계가 뒤바뀌지 않았는지 주택형·공급별 세대수와 일정의 공급 유형으로 확인합니다.
        assertThat(owner.queryForList("""
                select m.model_key || ':' || string_agg(s.type || '=' || ms.household_count, ',' order by s.type)
                from housing_model_supply ms join housing_model m on m.id = ms.housing_model_id
                    join announcement_supply s on s.id = ms.supply_id
                group by m.model_key order by m.model_key""", String.class)).containsExactly(
                "01:ELDERLY_PARENT_SUPPORT=3,FIRST_TIME_BUYER=7,GENERAL=51,INSTITUTION_RECOMMENDATION=11,"
                        + "MULTI_CHILD=11,NEWBORN=11,NEWLYWED=16",
                "02:ELDERLY_PARENT_SUPPORT=2,FIRST_TIME_BUYER=4,GENERAL=25,INSTITUTION_RECOMMENDATION=5,"
                        + "MULTI_CHILD=5,NEWBORN=5,NEWLYWED=8",
                "03:ELDERLY_PARENT_SUPPORT=2,FIRST_TIME_BUYER=4,GENERAL=25,INSTITUTION_RECOMMENDATION=5,"
                        + "MULTI_CHILD=5,NEWBORN=5,NEWLYWED=8");
        assertThat(owner.queryForObject("""
                select count(*) from announcement_schedule d join announcement_supply s on s.id = d.supply_id
                where d.type like 'PRIORITY%' and s.type = 'GENERAL'""", Integer.class)).isEqualTo(4);
    }

    /** 켜지 않은 demo와, 켜는 값이 잘못 들어간 운영(프로필 없음)에서는 표본을 넣지 않는지 확인합니다. */
    @Test
    void neverLoadsByDefaultOrInProduction() {
        start("demo").close();
        assertThat(owner.queryForObject("select count(*) from announcement", Integer.class)).isZero();
        start("", ENABLE).close();
        assertThat(owner.queryForObject("select count(*) from announcement", Integer.class)).isZero();
    }

    /** 표본을 넣은 뒤 수집한 공고가 자동 번호로 계속 저장되고, 표본은 지문으로 구분되는지 확인합니다. */
    @Test
    void collectedNoticesDoNotCollideWithTheSample() {
        start("demo", ENABLE).close();

        // 고정 번호 1024를 썼다면 자동 번호가 1024에 닿을 때 기본 키가 충돌합니다.
        for (int i = 0; i < 1100; i++) {
            app.update(INSERT_NOTICE, "C" + i, "C" + i);
        }

        assertThat(owner.queryForObject("select count(*) from announcement", Integer.class)).isEqualTo(1101);
        assertThat(owner.queryForList("select notice_no from announcement where notice_fingerprint like 'fixture:%'",
                String.class)).containsExactly("2026000560");
    }

    /** 같은 문래 공고를 먼저 수집한 DB에서는 수집한 공고를 그대로 두고 표본을 넣지 않는지 확인합니다. */
    @Test
    void keepsTheCollectedNoticeWhenItAlreadyExists() {
        app.update(INSERT_NOTICE, "2026000560", "2026000560");

        start("demo", ENABLE).close();

        assertThat(owner.queryForList("select title from announcement", String.class)).containsExactly("수집한 공고");
    }

    private static ConfigurableApplicationContext start(String profiles, String... extra) {
        var arguments = new ArrayList<>(List.of("--spring.profiles.active=" + profiles, "--server.port=0",
                "--my-cheongyak.jwt.issuer=test", "--my-cheongyak.jwt.audience=test",
                "--my-cheongyak.jwt.secret-base64=" + TestJwtKey.BASE64,
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + APP_ROLE, "--spring.datasource.password=" + APP_PASSWORD,
                "--my-cheongyak.origin=http://localhost:8080"));
        arguments.addAll(List.of(extra));
        return new SpringApplicationBuilder(MyCheongyakApplication.class).run(arguments.toArray(String[]::new));
    }

    private static JdbcTemplate jdbc(String username, String password) {
        return new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), username, password));
    }

    private static HttpResponse<String> get(HttpClient client, ConfigurableApplicationContext app, String path)
            throws Exception {
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
