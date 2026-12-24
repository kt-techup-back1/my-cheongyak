package kr.co.mycheongyak.location.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;

/** 활성화된 공급자와 만료 시각이 일치할 때만 캐시를 반환합니다. */
public interface WalkingRouteCacheRepository extends Repository<WalkingRouteCache, WalkingRouteCache.Key> {
    Optional<WalkingRouteCache> findByKeyAndProviderAndExpiresAtAfter(WalkingRouteCache.Key key, String provider,
                                                                    OffsetDateTime now);

    /** 같은 단지·시설의 만료 행을 덮어씁니다. 동시에 미적중한 두 요청도 키 충돌 없이 저장합니다. */
    @Modifying
    @Transactional
    @Query(nativeQuery = true, value = """
            insert into walking_route_cache (complex_id, facility_id, distance_meters, duration_seconds,
                provider, fetched_at, expires_at, origin_latitude, origin_longitude,
                destination_latitude, destination_longitude)
            values (:#{#row.key().complexId()}, :#{#row.key().facilityId()}, :#{#row.distanceMeters()},
                :#{#row.durationSeconds()}, :#{#row.provider()}, :#{#row.fetchedAt()}, :#{#row.expiresAt()},
                :#{#row.originLatitude()}, :#{#row.originLongitude()},
                :#{#row.destinationLatitude()}, :#{#row.destinationLongitude()})
            on conflict (complex_id, facility_id) do update set
                distance_meters = excluded.distance_meters, duration_seconds = excluded.duration_seconds,
                provider = excluded.provider, fetched_at = excluded.fetched_at, expires_at = excluded.expires_at,
                origin_latitude = excluded.origin_latitude, origin_longitude = excluded.origin_longitude,
                destination_latitude = excluded.destination_latitude,
                destination_longitude = excluded.destination_longitude
            """)
    void upsert(@Param("row") WalkingRouteCache row);
}
