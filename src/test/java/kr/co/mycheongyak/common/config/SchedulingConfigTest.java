package kr.co.mycheongyak.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** 수집은 한 줄로 순서대로, 알림·메일은 별도 스레드에서 실행되는지 확인합니다. */
class SchedulingConfigTest {
    /** Spring Boot 자동 구성만 쓰던 기존 상태입니다. */
    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    TaskExecutionAutoConfiguration.class, TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(Scheduling.class);
    private final ApplicationContextRunner configured = boot.withUserConfiguration(SchedulingConfig.class);

    @Test
    void unnamedTasksShareOneThreadAndNamedTasksUseTheNotificationPool() {
        configured.withBean(Probe.class).run(context -> {
            Probe probe = context.getBean(Probe.class);
            // 기본 작업 하나가 스레드를 붙잡고 있어도 알림 작업 4개는 동시에 실행됩니다.
            assertThat(probe.notificationsRunning.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(probe.defaultStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(probe.bothDefaultsStarted.await(300, TimeUnit.MILLISECONDS)).isFalse();
            probe.release.countDown();
            assertThat(probe.bothDefaultsStarted.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(probe.defaultThreads).hasSize(2).containsOnly("scheduling-1");
            assertThat(probe.notificationThreads).hasSize(4).doesNotHaveDuplicates()
                    .allMatch(name -> name.startsWith("notification-"));
        });
    }

    @Test
    void poolSizesStayFixedEvenWhenBootPropertyIsSet() {
        configured.withPropertyValues("spring.task.scheduling.pool.size=8").run(context -> {
            assertThat(context.getBeansOfType(ThreadPoolTaskScheduler.class))
                    .containsOnlyKeys("taskScheduler", "notificationScheduler");
            assertThat(poolSize(context.getBean("taskScheduler", ThreadPoolTaskScheduler.class))).isEqualTo(1);
            assertThat(poolSize(context.getBean("notificationScheduler", ThreadPoolTaskScheduler.class))).isEqualTo(4);
        });
    }

    @Test
    void existingExecutorBeansAreLeftAlone() {
        configured.withBean("accountMailExecutor", ThreadPoolTaskExecutor.class)
                .withBean("announcementSyncExecutor", ThreadPoolTaskExecutor.class)
                .run(context -> assertThat(context.getBeansOfType(ThreadPoolTaskExecutor.class))
                        .containsOnlyKeys("accountMailExecutor", "announcementSyncExecutor"));
    }

    /** 종료할 때 실행 중인 작업이 끝나기를 기다리는 기존 동작이 유지돼야 합니다(Lifecycle 단계, 기본 최대 10초). */
    @Test
    void shutdownWaitsForRunningTasksLikeBootDefault() {
        assertThat(outcomeOnClose(boot, "taskScheduler")).isEqualTo("completed");
        assertThat(outcomeOnClose(configured, "taskScheduler")).isEqualTo("completed");
        assertThat(outcomeOnClose(configured, "notificationScheduler")).isEqualTo("completed");
    }

    /** context가 닫힌 직후 실행 중이던 작업의 상태를 돌려줍니다. */
    private static String outcomeOnClose(ApplicationContextRunner runner, String schedulerName) {
        var started = new CountDownLatch(1);
        var outcome = new AtomicReference<>("running");
        runner.run(context -> {
            context.getBean(schedulerName, ThreadPoolTaskScheduler.class).execute(() -> {
                started.countDown();
                try {
                    Thread.sleep(500);
                    outcome.set("completed");
                } catch (InterruptedException e) {
                    outcome.set("interrupted");
                }
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        });
        return outcome.get();
    }

    private static int poolSize(ThreadPoolTaskScheduler scheduler) {
        return scheduler.getScheduledThreadPoolExecutor().getCorePoolSize();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class Scheduling {
    }

    static class Probe {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch defaultStarted = new CountDownLatch(1);
        final CountDownLatch bothDefaultsStarted = new CountDownLatch(2);
        final CountDownLatch notificationsRunning = new CountDownLatch(4);
        final List<String> defaultThreads = new CopyOnWriteArrayList<>();
        final List<String> notificationThreads = new CopyOnWriteArrayList<>();

        @Scheduled(fixedDelay = 3_600_000)
        void firstSync() {
            holdDefaultThread();
        }

        @Scheduled(fixedDelay = 3_600_000)
        void secondSync() {
            holdDefaultThread();
        }

        @Scheduled(fixedDelay = 3_600_000, scheduler = "notificationScheduler")
        void first() {
            holdNotificationThread();
        }

        @Scheduled(fixedDelay = 3_600_000, scheduler = "notificationScheduler")
        void second() {
            holdNotificationThread();
        }

        @Scheduled(fixedDelay = 3_600_000, scheduler = "notificationScheduler")
        void third() {
            holdNotificationThread();
        }

        @Scheduled(fixedDelay = 3_600_000, scheduler = "notificationScheduler")
        void fourth() {
            holdNotificationThread();
        }

        private void holdDefaultThread() {
            defaultThreads.add(Thread.currentThread().getName());
            defaultStarted.countDown();
            bothDefaultsStarted.countDown();
            await();
        }

        private void holdNotificationThread() {
            notificationThreads.add(Thread.currentThread().getName());
            notificationsRunning.countDown();
            await();
        }

        private void await() {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
