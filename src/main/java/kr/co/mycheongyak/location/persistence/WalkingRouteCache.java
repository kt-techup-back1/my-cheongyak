package kr.co.mycheongyak.location.persistence;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Point;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;

import java.math.BigDecimal;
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

    private BigDecimal originLatitude;
    private BigDecimal originLongitude;
    private BigDecimal destinationLatitude;
    private BigDecimal destinationLongitude;

    protected WalkingRouteCache() {
    }

    public WalkingRouteCache(Key key, Result.Route route, Point origin, Point destination, String provider,
                             OffsetDateTime fetchedAt, OffsetDateTime expiresAt) {
        this.key = key;
        this.distanceMeters = route.distanceMeters();
        this.durationSeconds = route.durationSeconds();
        this.originLatitude = origin.latitude();
        this.originLongitude = origin.longitude();
        this.destinationLatitude = destination.latitude();
        this.destinationLongitude = destination.longitude();
        this.provider = provider;
        this.fetchedAt = fetchedAt;
        this.expiresAt = expiresAt;
    }

    /** 저장할 때의 두 지점이 지금 좌표와 같은지 확인합니다. 좌표가 없는 옛 행은 일치하지 않습니다. */
    public boolean connects(Point origin, Point destination) {
        return same(originLatitude, origin.latitude()) && same(originLongitude, origin.longitude())
                && same(destinationLatitude, destination.latitude())
                && same(destinationLongitude, destination.longitude());
    }

    private static boolean same(BigDecimal stored, BigDecimal current) {
        return stored != null && stored.compareTo(current) == 0;
    }

    public int distanceMeters() {
        return distanceMeters;
    }

    public int durationSeconds() {
        return durationSeconds;
    }

    public Key key() {
        return key;
    }

    public String provider() {
        return provider;
    }

    public OffsetDateTime fetchedAt() {
        return fetchedAt;
    }

    public OffsetDateTime expiresAt() {
        return expiresAt;
    }

    public BigDecimal originLatitude() {
        return originLatitude;
    }

    public BigDecimal originLongitude() {
        return originLongitude;
    }

    public BigDecimal destinationLatitude() {
        return destinationLatitude;
    }

    public BigDecimal destinationLongitude() {
        return destinationLongitude;
    }

    @Embeddable
    public record Key(long complexId, long facilityId) {
    }
}
