package kr.co.mycheongyak.location.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** 도보 경로 DB 캐시 설정입니다. */
@ConfigurationProperties("my-cheongyak.walking")
public record WalkingCacheSettings(boolean cacheEnabled, Duration cacheTtl) {
}
