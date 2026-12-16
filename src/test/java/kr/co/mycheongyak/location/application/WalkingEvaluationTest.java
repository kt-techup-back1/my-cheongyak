package kr.co.mycheongyak.location.application;

import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResultEvaluationState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WalkingEvaluationTest {
    @Test
    void onlyConfirmedRoutesDecideWhetherTheTenMinuteConditionIsMet() {
        assertThat(LocationMvpContract.evaluateWalking(new Result.Route(500, 600)).evaluationState())
                .isEqualTo(WalkingResultEvaluationState.MET);
        assertThat(LocationMvpContract.evaluateWalking(new Result.Route(500, 601)).evaluationState())
                .isEqualTo(WalkingResultEvaluationState.NOT_MET);

        assertThatThrownBy(() -> new Result.Route(0, 0)).isInstanceOf(IllegalArgumentException.class);

        var failed = LocationMvpContract.evaluateWalking(Result.Unavailable.ROUTE_FAILED);
        assertThat(failed.evaluationState()).isEqualTo(WalkingResultEvaluationState.ROUTE_FAILED);
        assertThat(failed.withinTenMinutes()).isNull();
        assertThat(failed.durationSeconds()).isNull();
        assertThat(LocationMvpContract.evaluateWalking(Result.Unavailable.QUOTA_EXCEEDED).evaluationState())
                .isEqualTo(WalkingResultEvaluationState.QUOTA_PARTIAL);
        assertThat(LocationMvpContract.unavailableWalking(WalkingResultEvaluationState.LOCATION_UNCONFIRMED).distanceMeters())
                .isNull();
        assertThatThrownBy(() -> LocationMvpContract.unavailableWalking(WalkingResultEvaluationState.NOT_MET))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
