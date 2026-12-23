package kr.co.mycheongyak.member.account.application;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** 계정 메일을 전용 스레드에서 보냅니다. 응답 시간이 발송 여부(가입 여부)에 따라 달라지지 않게 합니다. */
@Configuration(proxyBeanMethods = false)
class AccountMailConfig {

    @Bean("accountMailExecutor")
    ThreadPoolTaskExecutor accountMailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("account-mail-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }
}
