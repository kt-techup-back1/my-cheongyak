package kr.co.mycheongyak.common.ratelimit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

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

    @Test
    void waiterRunsWhenASlotFreesWithinTheWait() throws Exception {
        var limiter = limiter(1);
        var release = new CountDownLatch(1);
        var holder = occupy(limiter, release);
        var waiter = new FutureTask<>(() -> limiter.runAnalysis(() -> "done"));
        var waiting = new Thread(waiter);
        waiting.start();
        awaitTimedWaiting(waiting);

        release.countDown();

        assertThat(waiter.get(10, TimeUnit.SECONDS)).isEqualTo("done");
        holder.join();
    }

    @Test
    void waiterIsRejectedWhenNoSlotFreesWithinTheWait() throws Exception {
        var limiter = limiter(1);
        var release = new CountDownLatch(1);
        var holder = occupy(limiter, release);
        long start = System.nanoTime();

        assertThatThrownBy(() -> limiter.runAnalysis(() -> "실행되면 안 됩니다."))
                .isInstanceOf(RateLimitExceeded.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofSeconds(1));
        release.countDown();
        holder.join();
    }

    @Test
    void interruptedWaiterIsRejectedWithoutTakingASlot() throws Exception {
        var limiter = limiter(1);
        var release = new CountDownLatch(1);
        var holder = occupy(limiter, release);
        var waiter = new FutureTask<>(() -> {
            assertThatThrownBy(() -> limiter.runAnalysis(() -> "실행되면 안 됩니다."))
                    .isInstanceOf(RateLimitExceeded.class);
            return Thread.currentThread().isInterrupted();
        });
        var waiting = new Thread(waiter);
        waiting.start();
        awaitTimedWaiting(waiting);

        waiting.interrupt();

        assertThat(waiter.get(10, TimeUnit.SECONDS)).as("인터럽트 상태 복원").isTrue();
        release.countDown();
        holder.join();
        assertThat(limiter.runAnalysis(() -> "done")).isEqualTo("done");
    }

    /** 다른 스레드가 자리 하나를 잡은 것을 확인한 뒤 돌려줍니다. release를 열면 자리를 반환합니다. */
    private static Thread occupy(RequestRateLimiter limiter, CountDownLatch release) throws InterruptedException {
        var entered = new CountDownLatch(1);
        var holder = new Thread(() -> limiter.runAnalysis(() -> {
            entered.countDown();
            try {
                return release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
        }));
        holder.start();
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        return holder;
    }

    private static void awaitTimedWaiting(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != Thread.State.TIMED_WAITING) {
            assertThat(thread.isAlive() && System.nanoTime() < deadline).as("자리를 기다리지 않습니다.").isTrue();
            Thread.onSpinWait();
        }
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
