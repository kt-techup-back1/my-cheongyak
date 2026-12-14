package kr.co.mycheongyak.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 현재 시각을 Bean으로 제공합니다. 만료처럼 "지금"에 의존하는 규칙은 이 {@code Clock}을 주입받아야
 * 테스트에서 시각을 고정해 경계(만료 1초 전·정각)를 재현할 수 있습니다.
 */
@Configuration(proxyBeanMethods = false)
class ClockConfig {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
