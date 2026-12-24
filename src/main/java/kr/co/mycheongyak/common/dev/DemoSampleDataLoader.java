package kr.co.mycheongyak.common.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/**
 * 새 시연(demo) DB에 문래 표본 공고 1건을 넣습니다. {@code DEMO_SAMPLE_DATA_ENABLED=true}일 때만 동작합니다.
 *
 * <p>프로필 없는 운영에서는 값이 켜져 있어도 만들지 않습니다. 가상 공고({@code [샘플]})는 수집한 실제 공고와 섞이지 않게
 * 넣지 않습니다. 배포 앱의 최소 권한 계정으로 실행하므로 공고 ID는 1024가 아니라 자동 번호입니다({@code fixtures/munrae.sql} 참고).
 * 표본은 {@code notice_fingerprint = 'fixture:2026000560'}으로 구분합니다.
 */
@Component
@Profile("demo & !shared-dev")
@ConditionalOnProperty(name = "my-cheongyak.demo-sample-data.enabled", havingValue = "true")
class DemoSampleDataLoader implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(DemoSampleDataLoader.class);
    private final DataSource dataSource;

    DemoSampleDataLoader(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        SampleDataLoader.execute(dataSource, SampleDataLoader.MUNRAE);
        LOG.info("demo 문래 표본 공고를 확인했습니다. 이미 있으면 그대로 둡니다.");
    }
}
