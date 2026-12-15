package kr.co.mycheongyak.location.application;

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
