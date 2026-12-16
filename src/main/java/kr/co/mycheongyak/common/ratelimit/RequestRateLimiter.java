package kr.co.mycheongyak.common.ratelimit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** 호출자별 용량 제한과 별도의 서비스 전체 버킷을 적용합니다. */
@Component
public class RequestRateLimiter {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final RateLimitSettings settings;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Cache<Key, Bucket> callers;
    private final Map<String, Bucket> services = new ConcurrentHashMap<>();

    public RequestRateLimiter(RateLimitSettings settings, MeterRegistry meters, Clock clock) {
        this.settings = settings;
        this.meters = meters;
        this.clock = clock;
        settings.policies().forEach((name, limit) -> {
            if (!name.endsWith("-service") && settings.bucketExpiry().compareTo(limit.period()) < 0) {
                throw new IllegalArgumentException("호출자 버킷 만료는 정책 충전 주기보다 짧을 수 없습니다.");
            }
        });
        callers = Caffeine.newBuilder().maximumSize(settings.maximumBuckets())
                .expireAfterAccess(settings.bucketExpiry()).build();
    }

    public void requireIp(String operation, String policy, String ip) {
        require(policyFor(operation, policy), "ip", ip);
    }

    public void requireIdentity(String policy, long memberId) {
        require(policy, "member", Long.toString(memberId));
    }

    public void requireEmail(String policy, String normalizedEmail) {
        require(policy, "email", digest(normalizedEmail));
    }

    public void requireService(String policy) {
        check(services.computeIfAbsent(policy, this::bucket), policy, "service");
    }

    private void require(String policy, String kind, String identifier) {
        var key = new Key(policy, kind, identifier);
        check(callers.get(key, ignored -> bucket(policy)), policy, kind);
    }

    private String policyFor(String operation, String fallback) {
        return settings.overrides().getOrDefault(operation, fallback);
    }

    private Bucket bucket(String name) {
        var limit = settings.policies().get(name);
        if (limit == null) {
            throw new IllegalStateException("요청량 정책이 설정되지 않았습니다: " + name);
        }
        if ("walking-service".equals(name)) {
            var firstReset = LocalDate.now(clock.withZone(SEOUL)).plusDays(1).atStartOfDay(SEOUL).toInstant();
            return Bucket.builder().addLimit(builder -> builder.capacity(limit.requests())
                    .refillIntervallyAligned(limit.requests(), limit.period(), firstReset)).build();
        }
        return Bucket.builder().addLimit(builder -> builder.capacity(limit.requests())
                .refillGreedy(limit.requests(), limit.period())).build();
    }

    private void check(Bucket bucket, String policy, String kind) {
        var probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            meters.counter("mycheongyak.rate_limit.rejected", "policy", policy, "kind", kind).increment();
            long nanos = probe.getNanosToWaitForRefill();
            long seconds = TimeUnit.NANOSECONDS.toSeconds(nanos);
            long roundedSeconds = nanos > TimeUnit.SECONDS.toNanos(seconds) ? seconds + 1 : seconds;
            throw new RateLimitExceeded(Math.max(1, roundedSeconds));
        }
    }

    private static String digest(String normalizedEmail) {
        try {
            var bytes = MessageDigest.getInstance("SHA-256").digest(normalizedEmail.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", ex);
        }
    }

    private record Key(String policy, String kind, String identifier) {
    }
}
