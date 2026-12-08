package kr.co.mycheongyak.common.dev;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 표본 로더가 내 PC(local) 밖에서는 만들어지지 않는지 검증합니다. */
class SampleDataLoaderProfileTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(DataSource.class, () -> mock(DataSource.class))
            .withUserConfiguration(SampleDataLoader.class);

    @Test
    void isRegisteredForLocal() {
        runner.withPropertyValues("spring.profiles.active=local")
                .run(context -> assertThat(context).hasSingleBean(SampleDataLoader.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "test", "development", "shared-dev", "demo", "local,shared-dev", "local,demo"})
    void isAbsentOutsideLocal(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SampleDataLoader.class));
    }

    @Test
    void canBeTurnedOff() {
        runner.withPropertyValues("spring.profiles.active=local", "my-cheongyak.sample-data.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SampleDataLoader.class));
    }
}
