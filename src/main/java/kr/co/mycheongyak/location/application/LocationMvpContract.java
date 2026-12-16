package kr.co.mycheongyak.location.application;

import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;

import java.math.BigDecimal;
import java.util.List;

/** MVP OpenAPI에 정의된 요청·응답 계약입니다. */
public final class LocationMvpContract {
    private LocationMvpContract() {
    }

    public record FacilityList(
            FacilityListStatus status,
            List<NearbyFacility> items) {
    }

    public enum FacilityListStatus {
        AVAILABLE,
        NEEDS_REVIEW
    }

    public record NearbyFacility(
            String id,
            String name,
            FacilityCategory category,
            Point point,
            Integer straightMeters) {
    }

    public enum FacilityCategory {
        SUBWAY,
        BUS_STOP,
        CONVENIENCE_STORE,
        SUPERMARKET,
        HYPERMARKET,
        MEDICAL,
        CHILDCARE,
        ELEMENTARY_SCHOOL,
        GYM,
        PARK
    }

    public record Point(
            BigDecimal longitude,
            BigDecimal latitude) {
    }

    public record WalkingResult(
            WalkingResultStatus status,
            WalkingResultEvaluationState evaluationState,
            Integer distanceMeters,
            Integer durationSeconds,
            Boolean withinTenMinutes) {
    }

    /** 공급자 응답과 미평가 상태를 동일한 화면·추천 계약으로 변환합니다. */
    public static WalkingResult evaluateWalking(Result result) {
        return switch (result) {
            case Result.Route route -> {
                boolean within = route.durationSeconds() <= 600;
                yield new WalkingResult(WalkingResultStatus.AVAILABLE,
                        within ? WalkingResultEvaluationState.MET : WalkingResultEvaluationState.NOT_MET,
                        route.distanceMeters(), route.durationSeconds(), within);
            }
            case Result.Unavailable failure ->
                    unavailableWalking(switch (failure) {
                        case ROUTE_FAILED -> WalkingResultEvaluationState.ROUTE_FAILED;
                        case QUOTA_EXCEEDED -> WalkingResultEvaluationState.QUOTA_PARTIAL;
                    });
        };
    }

    public static WalkingResult unavailableWalking(WalkingResultEvaluationState state) {
        return switch (state) {
            case MET, NOT_MET -> throw new IllegalArgumentException("판정에 확인된 도보 경로가 필요합니다.");
            default -> new WalkingResult(WalkingResultStatus.NEEDS_REVIEW, state, null, null, null);
        };
    }

    public enum WalkingResultStatus {
        AVAILABLE,
        NEEDS_REVIEW
    }

    public enum WalkingResultEvaluationState {
        MET,
        NOT_MET,
        LOCATION_UNCONFIRMED,
        ROUTE_FAILED,
        QUOTA_PARTIAL,
        NOT_EVALUATED
    }
}
