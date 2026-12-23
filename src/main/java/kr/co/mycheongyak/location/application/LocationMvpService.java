package kr.co.mycheongyak.location.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.ComplexLocation;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityList;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityListStatus;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResultEvaluationState;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResultStatus;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResult;
import kr.co.mycheongyak.location.application.LocationMvpContract.NearbyFacility;
import kr.co.mycheongyak.location.application.LocationMvpContract.Point;
import kr.co.mycheongyak.location.persistence.Facility;
import kr.co.mycheongyak.location.persistence.FacilityRepository;
import kr.co.mycheongyak.location.persistence.WalkingRouteCache;
import kr.co.mycheongyak.location.persistence.WalkingRouteCacheRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;

/** 시설 후보와 도보 조회입니다. 위치가 미확인인 경우 후보 충족으로 분류하지 않습니다. */
@Service
public class LocationMvpService {
    /** 시설 목록과 개별 도보 조회의 직선거리 범위입니다(FR-10). */
    private static final int RADIUS_METERS = 1_500;
    /** 이보다 가까우면 같은 지점으로 보고 공급자를 호출하지 않습니다(07 구현명세 §5). */
    private static final double SAME_POINT_METERS = 5;
    private static final double EARTH_RADIUS_METERS = 6_371_008.8;
    /** 위도 1도의 길이를 실제(약 111,195m)보다 짧게 잡아 사각 범위가 반경을 모두 덮게 합니다. */
    private static final double METERS_PER_DEGREE = 111_000;
    private static final String PROVIDER = "KAKAO_WALK";

    private final AnnouncementQueryService announcements;

    private final FacilityRepository facilities;

    private final WalkingRouteCacheRepository cache;
    private final WalkingRouteProvider routes;
    private final Clock clock;
    private final boolean cacheEnabled;
    private final Duration cacheTtl;

    public LocationMvpService(AnnouncementQueryService announcements, FacilityRepository facilities,
                              WalkingRouteCacheRepository cache, WalkingRouteProvider routes, Clock clock,
                              @Value("${my-cheongyak.walking.cache-enabled}") boolean cacheEnabled,
                              @Value("${my-cheongyak.walking.cache-ttl}") Duration cacheTtl) {
        this.announcements = announcements;
        this.facilities = facilities;
        this.cache = cache;
        this.routes = routes;
        this.clock = clock;
        this.cacheEnabled = cacheEnabled;
        this.cacheTtl = cacheTtl;
    }

    /** 확인된 시설 좌표의 후보 조회입니다. 거리 계산·후보 탈락·정렬은 호출자 정책으로 남깁니다. */
    public List<NearbyFacility> findCandidates(FacilityCategory category, BigDecimal south, BigDecimal north,
                                               BigDecimal west, BigDecimal east) {
        return facilities.findCandidates(Facility.Category.valueOf(category.name()), south, north, west, east).stream()
                .map(row -> new NearbyFacility(Long.toString(row.id()), row.name(), category,
                        new Point(row.longitude(), row.latitude()), null))
                .toList();
    }

    /** 검증 좌표에서 직선거리 1,500m 안의 시설을 가까운 순으로 돌려줍니다. 좌표가 없으면 확인 필요입니다. */
    public FacilityList listFacilities(long announcementId, long complexId, FacilityCategory category) {
        var location = announcements.requireComplexLocation(announcementId, complexId);
        if (location.latitude() == null) {
            return new FacilityList(FacilityListStatus.NEEDS_REVIEW, List.of());
        }
        double latitude = location.latitude().doubleValue();
        double latitudeDelta = RADIUS_METERS / METERS_PER_DEGREE;
        double longitudeDelta = latitudeDelta / Math.cos(Math.toRadians(latitude));
        double longitude = location.longitude().doubleValue();
        var categories = category == null ? List.of(FacilityCategory.values()) : List.of(category);
        var items = categories.stream()
                .flatMap(type -> findCandidates(type,
                        BigDecimal.valueOf(latitude - latitudeDelta), BigDecimal.valueOf(latitude + latitudeDelta),
                        BigDecimal.valueOf(longitude - longitudeDelta),
                        BigDecimal.valueOf(longitude + longitudeDelta)).stream())
                .map(item -> new NearbyFacility(item.id(), item.name(), item.category(), item.point(),
                        (int) Math.round(straightMeters(location, item.point().latitude(), item.point().longitude()))))
                .filter(item -> item.straightMeters() <= RADIUS_METERS)
                .sorted(Comparator.comparing(NearbyFacility::straightMeters)
                        .thenComparingLong(item -> Long.parseLong(item.id())))
                .toList();
        return new FacilityList(FacilityListStatus.AVAILABLE, items);
    }

    /**
     * 선택 시설까지의 도보 판정입니다. 외부 호출 동안 DB 트랜잭션을 잡지 않습니다.
     * 조회 범위 밖 시설은 이 단지의 시설이 아니므로 404입니다. 실패·한도 소진은 미충족으로 바꾸지 않습니다.
     */
    public WalkingResult walkingRoute(long announcementId, long complexId, long facilityId) {
        var location = announcements.requireComplexLocation(announcementId, complexId);
        var facility = facilities.findById(facilityId).orElseThrow(ApiException::resourceNotFound);
        if (location.latitude() == null) {
            return LocationMvpContract.unavailableWalking(WalkingResultEvaluationState.LOCATION_UNCONFIRMED);
        }
        double straight = straightMeters(location, facility.latitude(), facility.longitude());
        if (Math.round(straight) > RADIUS_METERS) {
            throw ApiException.resourceNotFound();
        }
        if (straight < SAME_POINT_METERS) {
            return new WalkingResult(WalkingResultStatus.AVAILABLE, WalkingResultEvaluationState.MET, 0, 0, true);
        }
        var key = new WalkingRouteCache.Key(complexId, facilityId);
        var now = OffsetDateTime.now(clock);
        if (cacheEnabled) {
            // 좌표를 다시 확인하기 전에 저장한 경로는 이전 위치 기준이라 쓰지 않습니다.
            var cached = cache.findByKeyAndProviderAndExpiresAtAfter(key, PROVIDER, now)
                    .filter(row -> !row.fetchedAt().isBefore(location.coordinateVerifiedAt()));
            if (cached.isPresent()) {
                return LocationMvpContract.evaluateWalking(
                        new Result.Route(cached.get().distanceMeters(), cached.get().durationSeconds()));
            }
        }
        Result result = routes.findRoute(
                new WalkingRouteProvider.Point(location.latitude(), location.longitude()),
                new WalkingRouteProvider.Point(facility.latitude(), facility.longitude()));
        if (cacheEnabled && result instanceof Result.Route route) {
            cache.upsert(complexId, facilityId, route.distanceMeters(), route.durationSeconds(), PROVIDER,
                    now, now.plus(cacheTtl));
        }
        return LocationMvpContract.evaluateWalking(result);
    }

    /** 하버사인 직선거리(m)입니다. */
    private static double straightMeters(ComplexLocation from, BigDecimal toLatitude, BigDecimal toLongitude) {
        double startLatitude = Math.toRadians(from.latitude().doubleValue());
        double endLatitude = Math.toRadians(toLatitude.doubleValue());
        double latitudeHalf = Math.sin((endLatitude - startLatitude) / 2);
        double longitudeHalf = Math.sin(Math.toRadians(
                toLongitude.doubleValue() - from.longitude().doubleValue()) / 2);
        double a = latitudeHalf * latitudeHalf
                + Math.cos(startLatitude) * Math.cos(endLatitude) * longitudeHalf * longitudeHalf;
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(a));
    }
}
