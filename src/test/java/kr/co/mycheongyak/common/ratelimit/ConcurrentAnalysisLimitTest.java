package kr.co.mycheongyak.common.ratelimit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 추천·자격 요약이 함께 쓰는 서버 전체 동시 처리 상한을 확인합니다(#387). */
class ConcurrentAnalysisLimitTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void requestBeyondTheCapIsRejectedWithoutRunningAndWithoutFreeingASlot() {
        var limiter = limiter(2);

        limiter.runAnalysis(() -> limiter.runAnalysis(() -> {
            // 두 번 연속 거절되어야, 거절된 요청이 남의 자리를 돌려주지 않았다고 볼 수 있습니다.
            for (int attempt = 0; attempt < 2; attempt++) {
                assertThatThrownBy(() -> limiter.runAnalysis(() -> {
                    throw new AssertionError("자리가 없는데 실행했습니다.");
                })).isInstanceOfSatisfying(RateLimitExceeded.class,
                        rejected -> assertThat(rejected.retryAfterSeconds()).isEqualTo(1));
            }
            return null;
        }));

        assertThat(meters.get("mycheongyak.rate_limit.rejected")
                .tags("policy", "concurrent-analysis", "kind", "service").counter().count()).isEqualTo(2);
        assertThat(limiter.runAnalysis(() -> "done")).isEqualTo("done");
    }

    @Test
    void failedWorkReturnsItsSlot() {
        var limiter = limiter(1);
        var failure = new IllegalStateException("판정 실패");

        assertThatThrownBy(() -> limiter.runAnalysis(() -> {
            throw failure;
        })).isSameAs(failure);
        assertThatThrownBy(() -> limiter.runAnalysis(() -> {
            throw new AssertionError("Error도 자리를 돌려줘야 합니다.");
        })).isInstanceOf(AssertionError.class);

        assertThat(limiter.runAnalysis(() -> "done")).isEqualTo("done");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void nonPositiveCapStopsStartup(int cap) {
        assertThatThrownBy(() -> settings(cap)).isInstanceOf(IllegalArgumentException.class);
    }

    private RequestRateLimiter limiter(int cap) {
        return new RequestRateLimiter(settings(cap), meters, Clock.systemUTC());
    }

    private static RateLimitSettings settings(int cap) {
        return new RateLimitSettings(10, Duration.ofHours(1), Map.of(), Map.of(), cap);
    }
}
