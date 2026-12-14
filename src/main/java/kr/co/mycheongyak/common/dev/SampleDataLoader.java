package kr.co.mycheongyak.common.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;

/**
 * 내 PC(local)에서 서버를 켜면 표본 공고를 자동으로 넣습니다. 끄려면
 * {@code --my-cheongyak.sample-data.enabled=false}를 줍니다.
 *
 * <p>공용 DB에 넣지 않도록 {@code shared-dev}·{@code demo}가 함께 켜지면 만들지 않으며, local 프로필의 접속 주소는
 * {@code DatabaseSettingsCheck}가 내 PC로 제한합니다. Flyway는 스키마만 담당하므로 마이그레이션에 넣지 않습니다.
 * 매번 시작할 때 실행되므로 이미 있는 공고는 건너뜁니다.
 */
@Component
@Profile("local & !shared-dev & !demo")
@ConditionalOnProperty(name = "my-cheongyak.sample-data.enabled", matchIfMissing = true)
public class SampleDataLoader implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(SampleDataLoader.class);
    private final DataSource dataSource;

    public SampleDataLoader(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 문래 SQL의 중복 검사는 ID와 지문을 함께 봅니다. 수집이 같은 공고를 저장·갱신한 DB에서는 키 중복으로
        // 시작이 실패하므로, ID나 원천 키 중 하나라도 있으면 실행하지 않습니다.
        Integer munrae = new JdbcTemplate(dataSource).queryForObject("""
                select count(*) from announcement
                where id = 1024
                    or (source = 'CHEONGYAKHOME' and house_manage_no = '2026000560' and notice_no = '2026000560')""",
                Integer.class);
        if (munrae != null && munrae == 0) {
            execute("sample/munrae.sql");
        }
        execute("sample/local-samples.sql");
        LOG.info("local 표본 데이터를 확인했습니다. 문래 공고 ID 1024, 가상 공고 ID 9001~9059");
    }

    private void execute(String path) {
        var script = new ResourceDatabasePopulator(new ClassPathResource(path));
        script.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        // DO 블록 안의 세미콜론에서 잘리지 않도록 파일 전체를 한 문장으로 보냅니다.
        script.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        script.execute(dataSource);
    }
}
