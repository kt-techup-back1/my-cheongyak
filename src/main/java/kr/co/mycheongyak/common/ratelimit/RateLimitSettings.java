package kr.co.mycheongyak.common.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Map;

/** 요청 수, 충전 주기와 API별 예외를 환경 설정에서 관리합니다. */
@ConfigurationProperties("my-cheongyak.rate-limit")
public record RateLimitSettings(long maximumBuckets, Duration bucketExpiry, Map<String, Limit> policies,
                                Map<String, String> overrides, int maxConcurrentAnalyses) {
    public RateLimitSettings {
        policies = Map.copyOf(policies);
        overrides = Map.copyOf(overrides);
        if (maximumBuckets <= 0 || bucketExpiry.isNegative() || bucketExpiry.isZero()) {
            throw new IllegalArgumentException("호출자 버킷 상한·만료 설정을 확인하세요.");
        }
        if (maxConcurrentAnalyses <= 0) {
            throw new IllegalArgumentException("추천·자격 요약의 동시 처리 상한은 양수여야 합니다.");
        }
        for (var policy : overrides.values()) {
            if (!policies.containsKey(policy)) {
                throw new IllegalArgumentException("요청량 예외에 등록되지 않은 정책이 있습니다.");
            }
        }
    }

    public record Limit(long requests, Duration period) {
        public Limit {
            if (requests <= 0 || period.isNegative() || period.isZero()) {
                throw new IllegalArgumentException("요청량 정책의 요청 수와 주기는 양수여야 합니다.");
            }
        }
    }
}
