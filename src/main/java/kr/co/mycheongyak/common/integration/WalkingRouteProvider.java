package kr.co.mycheongyak.common.integration;

import java.math.BigDecimal;

/** 도보 외부 호출의 결과를 생활환경 평가에서 구분할 수 있는 계약입니다. */
public interface WalkingRouteProvider {
    Result findRoute(Point origin, Point destination);

    record Point(BigDecimal latitude, BigDecimal longitude) { }

    sealed interface Result {
        record Route(int distanceMeters, int durationSeconds) implements Result {
            public Route {
                if (distanceMeters <= 0 || durationSeconds <= 0) {
                    throw new IllegalArgumentException("외부 도보 경로의 거리와 소요 시간은 양수여야 합니다.");
                }
            }
        }

        enum Unavailable implements Result { ROUTE_FAILED, QUOTA_EXCEEDED }
    }
}
