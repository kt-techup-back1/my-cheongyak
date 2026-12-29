package kr.co.mycheongyak.common.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;

/**
 * 내 PC(local)에서 서버를 켜면 표본 공고를 자동으로 넣습니다. 끄려면
 * {@code --my-cheongyak.sample-data.enabled=false}를 줍니다.
 *
 * <p>demo는 {@link DemoSampleDataLoader}가 따로 맡습니다. 공용 DB에 넣지 않도록 {@code shared-dev}·{@code demo}가 함께 켜지면 만들지 않으며, local 프로필의 접속 주소는
 * {@code DatabaseSettingsCheck}가 내 PC로 제한합니다. Flyway는 스키마만 담당하므로 마이그레이션에 넣지 않습니다.
 * 매번 시작할 때 실행되므로 이미 있는 공고는 건너뜁니다.
 */
@Component
@Profile("local & !shared-dev & !demo")
@ConditionalOnProperty(name = "my-cheongyak.sample-data.enabled", matchIfMissing = true)
public class SampleDataLoader implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(SampleDataLoader.class);
    /** 문래 표본. 같은 공고가 이미 있으면 SQL이 스스로 건너뜁니다. */
    static final String MUNRAE = "sample/munrae.sql";
    private final DataSource dataSource;

    public SampleDataLoader(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        execute(dataSource, MUNRAE);
        execute(dataSource, "sample/local-samples.sql");
        LOG.info("local 표본 데이터를 확인했습니다. 문래 공고 ID 1024, 가상 공고 ID 9001~9059");
    }

    static void execute(DataSource dataSource, String path) {
        var script = new ResourceDatabasePopulator(new ClassPathResource(path));
        script.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        // DO 블록 안의 세미콜론에서 잘리지 않도록 파일 전체를 한 문장으로 보냅니다.
        script.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        script.execute(dataSource);
    }
}
