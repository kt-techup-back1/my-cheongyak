package kr.co.mycheongyak.location.persistence;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 저장이 허용된 도보 제공자의 경로를 공급자·만료 조건과 함께 유지합니다. */
@Entity
@Table(name = "walking_route_cache")
public class WalkingRouteCache {
    @EmbeddedId
    private Key key;
    private int distanceMeters;
    private int durationSeconds;
    private String provider;
    private OffsetDateTime fetchedAt;
    private OffsetDateTime expiresAt;

    protected WalkingRouteCache() {
    }

    public int distanceMeters() {
        return distanceMeters;
    }

    public int durationSeconds() {
        return durationSeconds;
    }

    public OffsetDateTime fetchedAt() {
        return fetchedAt;
    }

    @Embeddable
    public record Key(long complexId, long facilityId) {
    }
}
