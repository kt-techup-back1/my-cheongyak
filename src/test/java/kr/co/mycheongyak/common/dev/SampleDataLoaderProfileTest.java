package kr.co.mycheongyak.common.dev;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    /** local로 켜면 표본 데이터 로더가 동작하는지 확인합니다. */
    @Test
    void isRegisteredForLocal() {
        runner.withPropertyValues("spring.profiles.active=local")
                .run(context -> assertThat(context).hasSingleBean(SampleDataLoader.class));
    }

    /** 공용 DB·운영·시연 환경에 표본 데이터가 들어가지 않는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "test", "development", "shared-dev", "demo", "local,shared-dev", "local,demo"})
    void isAbsentOutsideLocal(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SampleDataLoader.class));
    }

    /** local이라도 설정으로 표본 넣기를 끌 수 있는지 확인합니다. */
    @Test
    void canBeTurnedOff() {
        runner.withPropertyValues("spring.profiles.active=local", "my-cheongyak.sample-data.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SampleDataLoader.class));
    }

    /** 시연 표본은 demo에서 명시적으로 켤 때만 넣고, 운영·공용 DB에서는 켜는 값이 있어도 넣지 않는지 확인합니다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"demo|true|true", "demo|false|false", "demo||false", "''|true|false",
            "local|true|false", "test|true|false", "shared-dev|true|false", "demo,shared-dev|true|false"})
    void demoSampleNeedsTheDemoProfileAndAnExplicitSwitch(String profiles, String enabled, boolean registered) {
        new ApplicationContextRunner().withBean(DataSource.class, () -> mock(DataSource.class))
                .withUserConfiguration(DemoSampleDataLoader.class)
                .withPropertyValues("spring.profiles.active=" + profiles,
                        "my-cheongyak.demo-sample-data.enabled=" + (enabled == null ? "" : enabled))
                .run(context -> assertThat(context.getBeansOfType(DemoSampleDataLoader.class))
                        .hasSize(registered ? 1 : 0));
    }
}
