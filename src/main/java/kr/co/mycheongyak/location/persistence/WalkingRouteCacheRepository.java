package kr.co.mycheongyak.location.persistence;

import org.springframework.data.repository.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;

/** 활성화된 공급자와 만료 시각이 일치할 때만 캐시를 반환합니다. */
public interface WalkingRouteCacheRepository extends Repository<WalkingRouteCache, WalkingRouteCache.Key> {
    Optional<WalkingRouteCache> findByKeyAndProviderAndExpiresAtAfter(WalkingRouteCache.Key key, String provider,
                                                                    OffsetDateTime now);
}
