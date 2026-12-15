package kr.co.mycheongyak.location.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** 재사용이 허용된 원천에서 확보한 주변 시설 좌표입니다. */
@Entity
@Table(name = "facility")
public class Facility {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String source;
    private String sourceKey;
    @Enumerated(EnumType.STRING)
    private Category category;
    private String name;
    private BigDecimal latitude;
    private BigDecimal longitude;
    private OffsetDateTime fetchedAt;

    protected Facility() {
    }

    public Facility(String source, String sourceKey, Category category, String name, BigDecimal latitude,
                    BigDecimal longitude, OffsetDateTime fetchedAt) {
        this.source = source;
        this.sourceKey = sourceKey;
        this.category = category;
        this.name = name;
        this.latitude = latitude;
        this.longitude = longitude;
        this.fetchedAt = fetchedAt;
    }

    public Long id() {
        return id;
    }

    public String name() {
        return name;
    }

    public BigDecimal latitude() {
        return latitude;
    }

    public BigDecimal longitude() {
        return longitude;
    }

    public enum Category {
        SUBWAY, BUS_STOP, CONVENIENCE_STORE, SUPERMARKET, HYPERMARKET,
        MEDICAL, CHILDCARE, ELEMENTARY_SCHOOL, GYM, PARK
    }
}
