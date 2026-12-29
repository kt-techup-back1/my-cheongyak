package kr.co.mycheongyak.member.purge.application;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import kr.co.mycheongyak.common.config.SchedulingConfig;
import kr.co.mycheongyak.member.account.application.ExpiredCredentialService;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 만료 데이터 파기 작업의 실패 격리·기록과 켜고 끄는 설정을 확인합니다. 삭제 조건은 통합 테스트가 확인합니다. */
@ExtendWith(OutputCaptureExtension.class)
class ExpiredDataPurgeJobTest {
    private final GuestDraftService drafts = mock(GuestDraftService.class);
    private final ExpiredCredentialService credentials = mock(ExpiredCredentialService.class);
    private final MeterRegistry meters = new SimpleMeterRegistry();
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withBean(GuestDraftService.class, () -> drafts)
            .withBean(ExpiredCredentialService.class, () -> credentials)
            .withBean(MeterRegistry.class, () -> meters)
            .withUserConfiguration(Scheduling.class);

    @Test
    void oneFailureDoesNotStopTheRestAndLeavesOnlyCountsAndErrorType(CapturedOutput output) {
        when(drafts.purgeExpired()).thenThrow(new QueryTimeoutException("secret-row-value",
                new SQLException("secret-row-value", "57014")));
        when(credentials.purgeOneTimeTokens()).thenReturn(2);
        when(credentials.purgeKakaoTransactions()).thenReturn(3);

        new ExpiredDataPurgeJob(drafts, credentials, meters).purge();

        assertThat(deleted("one_time_token")).isEqualTo(2);
        assertThat(deleted("kakao_transaction")).isEqualTo(3);
        assertThat(meters.find("mycheongyak.purge.deleted").tag("target", "guest_draft").counter()).isNull();
        assertThat(meters.counter("mycheongyak.purge.failed", "target", "guest_draft").count()).isEqualTo(1);
        assertThat(output).contains("guest_draft", "57014").doesNotContain("secret-row-value");
    }

    @Test
    void laterRunsAddToTheCounters() {
        when(drafts.purgeExpired()).thenReturn(4, 0, 1);
        var job = new ExpiredDataPurgeJob(drafts, credentials, meters);

        job.purge();
        job.purge();
        job.purge();

        assertThat(deleted("guest_draft")).isEqualTo(5);
    }

    /** 로컬·공용 개발 DB에서 저절로 지우지 않도록 명시적으로 켠 환경에서만 동작합니다. */
    @Test
    void staysOffUnlessExplicitlyEnabled() {
        context.run(it -> assertThat(it).doesNotHaveBean(ExpiredDataPurgeJob.class));
        context.withPropertyValues("my-cheongyak.purge.enabled=")
                .run(it -> assertThat(it).hasNotFailed().doesNotHaveBean(ExpiredDataPurgeJob.class));
    }

    /** 스레드가 하나뿐인 수집용 스케줄러에서 실행되면 긴 수집에 막히므로 스레드 이름으로 확인합니다. */
    @Test
    void enabledJobRunsOutsideTheCollectionScheduler() {
        var thread = new CompletableFuture<String>();
        when(drafts.purgeExpired()).thenAnswer(call -> {
            thread.complete(Thread.currentThread().getName());
            return 0;
        });

        context.withPropertyValues("my-cheongyak.purge.enabled=true")
                .run(it -> assertThat(thread.get(5, TimeUnit.SECONDS)).startsWith("notification-"));
    }

    private double deleted(String target) {
        return meters.counter("mycheongyak.purge.deleted", "target", target).count();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import({SchedulingConfig.class, ExpiredDataPurgeJob.class})
    static class Scheduling {
    }
}
