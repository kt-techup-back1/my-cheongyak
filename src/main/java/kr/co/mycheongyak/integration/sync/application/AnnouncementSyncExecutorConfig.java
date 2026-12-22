package kr.co.mycheongyak.integration.sync.application;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 관리자 수동 수집을 전용 스레드에서 실행해 접수 응답이 수집 완료까지 기다리지 않게 합니다.
 */
@Configuration(proxyBeanMethods = false)
class AnnouncementSyncExecutorConfig {

    @Bean("announcementSyncExecutor")
    ThreadPoolTaskExecutor announcementSyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("announcement-sync-");
        executor.initialize();
        return executor;
    }
}
