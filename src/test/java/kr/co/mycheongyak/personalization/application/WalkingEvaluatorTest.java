package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.ComplexLocation;
import kr.co.mycheongyak.location.application.LocationMvpContract;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.location.application.LocationMvpContract.NearbyFacility;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResult;
import kr.co.mycheongyak.location.application.LocationMvpService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemLivingEnvironmentStatus;
import kr.co.mycheongyak.personalization.application.WalkingEvaluator.Evaluation;
import kr.co.mycheongyak.personalization.application.WalkingEvaluator.Living;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory.PARK;
import static kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory.SUBWAY;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.notice;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 추천의 생활환경 6상태와 도보 조회 상한입니다(#195, #190 인계 사항). 실제 카카오 대신 대역을 씁니다.
 * 실패하면 확인하지 못한 공고가 시설 부족으로 보이거나, 검색 한 번이 외부 호출을 과하게 쓸 수 있습니다.
 */
class WalkingEvaluatorTest {
    private final LocationMvpService location = mock(LocationMvpService.class);
    private final List<NearbyFacility> facilities = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-24T00:00:00Z");

    @BeforeEach
    void facilitiesNearEveryComplex() {
        when(location.findNearby(any(), any())).thenAnswer(call -> List.copyOf(facilities));
    }

    @ParameterizedTest
    @CsvSource({"600, MET, 1, 600", "601, NOT_MET, 0, "})
    void tenMinutesIsTheBoundary(int seconds, MatchItemLivingEnvironmentStatus status, int matched, Integer average) {
        facility(1, PARK, 400);
        route(1, seconds);

        assertThat(living(evaluate(10, 30, PARK))).isEqualTo(new Living(status, matched, 0, average));
    }

    @Test
    void countsEachPreferredTypeOnceAndAveragesTheirNearestRoutes() {
        facility(1, PARK, 200);
        facility(2, PARK, 210);
        facility(3, SUBWAY, 300);
        route(1, 300);
        route(2, 200);
        route(3, 500);

        assertThat(living(evaluate(10, 30, PARK, SUBWAY)))
                .isEqualTo(new Living(MatchItemLivingEnvironmentStatus.MET, 2, 0, 400));
        verify(location, never()).walkingRoute(anyLong(), anyLong(), eq(2L));
    }

    @Test
    void triesTheNextFacilityWhenTheNearestIsTooFarOnFoot() {
        facility(1, PARK, 500);
        facility(2, PARK, 520);
        route(1, 700);
        route(2, 590);

        assertThat(living(evaluate(10, 30, PARK)))
                .isEqualTo(new Living(MatchItemLivingEnvironmentStatus.MET, 1, 0, 590));
    }

    @Test
    void missingFacilityDataIsNotAShortage() {
        // Given: 시설 적재(#257) 전이라 1,500m 안에 그 유형이 하나도 조회되지 않는다.
        var evaluation = evaluate(10, 30, PARK);

        assertThat(living(evaluation)).isEqualTo(Living.NOT_EVALUATED);
        assertThat(evaluation.evaluatedNotices()).isZero();
        assertThat(evaluation.truncated()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"1000, 1", "1001, 0"})
    void skipsRoutesBeyondThePrefilter(int straightMeters, int calls) {
        // Given: 1,001m는 적재된 시설이 있지만 10분 안에 닿지 않는 거리로 본다.
        facility(1, PARK, straightMeters);
        route(1, 900);

        assertThat(living(evaluate(10, 30, PARK)).status()).isEqualTo(MatchItemLivingEnvironmentStatus.NOT_MET);
        verify(location, times(calls)).walkingRoute(anyLong(), anyLong(), anyLong());
    }

    @ParameterizedTest
    @CsvSource({"500, 1", "501, 0"})
    void unverifiedRouteWithinFiveHundredMetersIsOnlyEstimated(int straightMeters, int estimated) {
        facility(1, PARK, straightMeters);
        when(location.walkingRoute(1, 100, 1)).thenReturn(
                LocationMvpContract.evaluateWalking(Result.Unavailable.ROUTE_FAILED));

        assertThat(living(evaluate(10, 30, PARK)))
                .isEqualTo(new Living(MatchItemLivingEnvironmentStatus.ROUTE_FAILED, 0, estimated, null));
    }

    @Test
    void confirmedLongWalkIsNotEstimatedEvenWhenClose() {
        facility(1, PARK, 300);
        route(1, 601);

        assertThat(living(evaluate(10, 30, PARK)).estimated()).isZero();
    }

    @Test
    void serviceQuotaExhaustionIsPartialNotShortage() {
        facility(1, PARK, 300);
        when(location.walkingRoute(1, 100, 1)).thenReturn(
                LocationMvpContract.evaluateWalking(Result.Unavailable.QUOTA_EXCEEDED));

        var evaluation = evaluate(10, 30, PARK);

        assertThat(living(evaluation)).isEqualTo(new Living(MatchItemLivingEnvironmentStatus.QUOTA_PARTIAL, 0, 1, null));
        assertThat(evaluation.truncated()).isTrue();
    }

    @Test
    void routeLimitStopsCallsAndMarksTheRest() {
        // Given: 공고 세 건, 요청당 경로 상한 1건이다.
        facility(1, PARK, 300);
        route(1, 100);

        var evaluation = evaluator(10, 1).evaluate(notices(3), List.of(PARK));

        assertThat(evaluation.of(1).status()).isEqualTo(MatchItemLivingEnvironmentStatus.MET);
        assertThat(evaluation.of(2)).isEqualTo(new Living(MatchItemLivingEnvironmentStatus.QUOTA_PARTIAL, 0, 1, null));
        assertThat(evaluation.evaluatedNotices()).isOne();
        assertThat(evaluation.truncated()).isTrue();
        verify(location, times(1)).walkingRoute(anyLong(), anyLong(), anyLong());
    }

    @Test
    void complexLimitLeavesLaterNoticesUnevaluated() {
        facility(1, PARK, 300);
        route(1, 100);

        var evaluation = evaluator(1, 30).evaluate(notices(3), List.of(PARK));

        assertThat(evaluation.of(3)).isEqualTo(Living.NOT_EVALUATED);
        assertThat(evaluation.truncated()).isTrue();
        verify(location, times(1)).findNearby(any(), any());
    }

    @Test
    void timeBudgetStopsNewCalls() {
        // Given: 경로 조회 한 번이 시간 예산 3초를 모두 쓴다.
        facility(1, PARK, 300);
        when(location.walkingRoute(anyLong(), anyLong(), eq(1L))).thenAnswer(call -> {
            now = now.plusSeconds(3);
            return walked(100);
        });

        var evaluation = evaluator(10, 30).evaluate(notices(3), List.of(PARK));

        assertThat(evaluation.evaluatedNotices()).isOne();
        assertThat(evaluation.truncated()).isTrue();
    }

    @Test
    void unknownCoordinatesAreReportedWithoutLookingUpFacilities() {
        var unknown = notice(1).complex(100, "단지", null, null).build();

        var evaluation = evaluator(10, 30).evaluate(List.of(unknown, notice(2).build()), List.of(PARK));

        assertThat(evaluation.of(1).status()).isEqualTo(MatchItemLivingEnvironmentStatus.LOCATION_UNCONFIRMED);
        assertThat(evaluation.of(2).status()).isEqualTo(MatchItemLivingEnvironmentStatus.LOCATION_UNCONFIRMED);
        verify(location, never()).findNearby(any(), any());
    }

    @Test
    void oneUnknownComplexPreventsConfirmedShortage() {
        // Given: 확인된 단지에서는 10분을 넘지만 다른 단지의 위치는 모른다.
        facility(1, PARK, 400);
        route(1, 601);
        var partial = notice(1).complex(100, "A", "37.5", "126.9").complex(101, "B", null, null).build();

        assertThat(evaluator(10, 30).evaluate(List.of(partial), List.of(PARK)).of(1).status())
                .isEqualTo(MatchItemLivingEnvironmentStatus.LOCATION_UNCONFIRMED);
    }

    @Test
    void noticeReplacedDuringSearchCountsAsRouteFailure() {
        facility(1, PARK, 300);
        when(location.walkingRoute(1, 100, 1)).thenThrow(ApiException.resourceNotFound());

        assertThat(living(evaluate(10, 30, PARK)).status()).isEqualTo(MatchItemLivingEnvironmentStatus.ROUTE_FAILED);
    }

    private void facility(long id, FacilityCategory category, int straightMeters) {
        facilities.add(new NearbyFacility(Long.toString(id), "시설", category, null, straightMeters));
    }

    private void route(long facilityId, int seconds) {
        when(location.walkingRoute(anyLong(), anyLong(), eq(facilityId))).thenReturn(walked(seconds));
    }

    private static WalkingResult walked(int seconds) {
        return LocationMvpContract.evaluateWalking(new Result.Route(500, seconds));
    }

    private static List<CandidateNotice> notices(int count) {
        return LongStream.rangeClosed(1, count)
                .mapToObj(id -> notice(id).complex(id * 100, "단지", "37.5", "126.9").build()).toList();
    }

    private Evaluation evaluate(int complexes, int routes, FacilityCategory... preferred) {
        var evaluation = evaluator(complexes, routes).evaluate(notices(1), List.of(preferred));
        verify(location).findNearby(new ComplexLocation(1, 100, new BigDecimal("37.5"), new BigDecimal("126.9")),
                List.of(preferred));
        return evaluation;
    }

    private static Living living(Evaluation evaluation) {
        return evaluation.of(1);
    }

    private WalkingEvaluator evaluator(int complexes, int routes) {
        var clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        return new WalkingEvaluator(location, new WalkingSearchSettings(1000, complexes, routes,
                Duration.ofSeconds(3)), clock);
    }
}
