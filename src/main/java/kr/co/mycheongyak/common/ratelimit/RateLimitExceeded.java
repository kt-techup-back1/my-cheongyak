package kr.co.mycheongyak.common.ratelimit;

import kr.co.mycheongyak.common.ApiException.ApiError;

/** 호출자가 재시도할 수 있는 시점입니다. 호출자 식별자는 포함하지 않습니다. */
public final class RateLimitExceeded extends RuntimeException {
    private final long retryAfterSeconds;

    RateLimitExceeded(long retryAfterSeconds) {
        super("요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public ApiError error() {
        return new ApiError("RATE_LIMITED", getMessage());
    }
}
