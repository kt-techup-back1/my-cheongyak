package kr.co.mycheongyak.common.config;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 긴 공고 수집이 알림·메일 작업을 막지 않도록 예약 작업의 스레드를 나눕니다.
 *
 * <p>{@code @Scheduled}에 {@code scheduler}를 적지 않으면 스레드 1개짜리 {@code taskScheduler}를 씁니다.
 * 같은 수집 Job의 최근·전체 수집은 동시에 실행하면 한쪽이 건너뛰어지므로 한 줄로 실행해야 합니다.
 * 알림·메일 작업은 {@code @Scheduled(scheduler = SchedulingConfig.NOTIFICATION_SCHEDULER)}로 지정합니다.
 * 만료 데이터 파기처럼 짧게 끝나고 수집에 막히면 안 되는 작업도 같은 스케줄러를 씁니다.
 * 스레드 수는 {@code spring.task.scheduling.pool.size}로 바꿀 수 없고, 종료 설정은 Boot 속성을 그대로 따릅니다.
 */
@Configuration(proxyBeanMethods = false)
public class SchedulingConfig {
    public static final String NOTIFICATION_SCHEDULER = "notificationScheduler";

    /** 이름을 바꾸면 안 됩니다. 스케줄러가 둘 이상이면 Spring은 이 이름의 빈을 기본으로 씁니다. */
    @Bean
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(1).build();
    }

    @Bean(NOTIFICATION_SCHEDULER)
    ThreadPoolTaskScheduler notificationScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(4).threadNamePrefix("notification-").build();
    }
}
