package kr.co.mycheongyak.location.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import kr.co.mycheongyak.common.ratelimit.RateLimitExceeded;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** 시설 후보와 도보 조회입니다. 위치가 미확인인 경우 후보 충족으로 분류하지 않습니다. */
@Service
@EnableConfigurationProperties(WalkingCacheSettings.class)
public class LocationMvpService {
    /** 시설 목록과 개별 도보 조회의 직선거리 범위입니다(FR-10). */
    private static final int RADIUS_METERS = 1_500;
    /** 이보다 가까우면 같은 지점으로 보고 공급자를 호출하지 않습니다(07 구현명세 §5). */
    private static final double SAME_POINT_METERS = 5;
    private static final double EARTH_RADIUS_METERS = 6_371_008.8;
    /** 위도 1도의 길이를 실제(약 111,195m)보다 짧게 잡아 사각 범위가 반경을 모두 덮게 합니다. */
    private static final double METERS_PER_DEGREE = 111_000;
    private static final String PROVIDER = "KAKAO_WALK";

    private static final Logger LOG = LoggerFactory.getLogger(LocationMvpService.class);

    private final AnnouncementQueryService announcements;

    private final FacilityRepository facilities;

    private final WalkingRouteCacheRepository cache;
    private final WalkingRouteProvider routes;
    private final RequestRateLimiter limiter;
    private final Clock clock;
    private final WalkingCacheSettings settings;

    public LocationMvpService(AnnouncementQueryService announcements, FacilityRepository facilities,
                              WalkingRouteCacheRepository cache, WalkingRouteProvider routes,
                              RequestRateLimiter limiter, Clock clock, WalkingCacheSettings settings) {
        this.announcements = announcements;
        this.facilities = facilities;
        this.cache = cache;
        this.routes = routes;
        this.limiter = limiter;
        this.clock = clock;
        this.settings = settings;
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
        var categories = category == null ? List.of(FacilityCategory.values()) : List.of(category);
        return new FacilityList(FacilityListStatus.AVAILABLE, findNearby(location, categories));
    }

    /**
     * 이미 읽은 검증 좌표에서 1,500m 안의 시설을 가까운 순으로 돌려줍니다. 공고를 다시 조회하지 않아
     * 추천(#195)처럼 여러 단지를 볼 때 유형 수만큼만 조회합니다.
     *
     * @param location 좌표가 확인된 단지
     */
    public List<NearbyFacility> findNearby(ComplexLocation location, Collection<FacilityCategory> categories) {
        double latitude = location.latitude().doubleValue();
        double latitudeDelta = RADIUS_METERS / METERS_PER_DEGREE;
        double longitudeDelta = latitudeDelta / Math.cos(Math.toRadians(latitude));
        double longitude = location.longitude().doubleValue();
        return categories.stream()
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
        var origin = new WalkingRouteProvider.Point(location.latitude(), location.longitude());
        var destination = new WalkingRouteProvider.Point(facility.latitude(), facility.longitude());
        var now = OffsetDateTime.now(clock);
        if (settings.cacheEnabled()) {
            var cached = cache.findByKeyAndProviderAndExpiresAtAfter(key, PROVIDER, now)
                    .filter(row -> row.connects(origin, destination));
            if (cached.isPresent()) {
                return LocationMvpContract.evaluateWalking(
                        new Result.Route(cached.get().distanceMeters(), cached.get().durationSeconds()));
            }
        }
        Result result = callProvider(origin, destination);
        if (settings.cacheEnabled() && result instanceof Result.Route route) {
            save(new WalkingRouteCache(key, route, origin, destination, PROVIDER, now,
                    now.plus(settings.cacheTtl())));
        }
        return LocationMvpContract.evaluateWalking(result);
    }

    /** 서비스 전체 일 한도는 실제 호출만 셉니다. 서비스를 직접 부르는 다른 기능에도 같은 한도가 걸립니다. */
    private Result callProvider(WalkingRouteProvider.Point origin, WalkingRouteProvider.Point destination) {
        try {
            limiter.requireService("walking-service");
        } catch (RateLimitExceeded exhausted) {
            return Result.Unavailable.QUOTA_EXCEEDED;
        }
        return routes.findRoute(origin, destination);
    }

    /** 캐시 저장에 실패해도 이미 받은 경로는 돌려줍니다. */
    private void save(WalkingRouteCache row) {
        try {
            cache.upsert(row);
        } catch (DataAccessException failure) {
            // 예외 메시지에는 좌표가 든 SQL 값이 있을 수 있어 클래스 이름만 남깁니다.
            LOG.warn("도보 경로 캐시 저장 실패: exception={}", failure.getClass().getSimpleName());
        }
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
