package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;

/** 지역·시설·주택 유형 선호를 관계형 집합으로 저장합니다. */
@Entity
@Table(name = "member_preference")
public class MemberPreference {
    @Id
    private Long memberId;
    private OffsetDateTime updatedAt;
    @ElementCollection
    @CollectionTable(name = "member_preferred_region", joinColumns = @JoinColumn(name = "member_id"))
    @Column(name = "region")
    @Enumerated(EnumType.STRING)
    private Set<Region> regions = new HashSet<>();
    @ElementCollection
    @CollectionTable(name = "member_preferred_facility", joinColumns = @JoinColumn(name = "member_id"))
    @Column(name = "category")
    @Enumerated(EnumType.STRING)
    private Set<Facility> facilities = new HashSet<>();
    @ElementCollection
    @CollectionTable(name = "member_preferred_housing_type", joinColumns = @JoinColumn(name = "member_id"))
    @Column(name = "housing_type")
    @Enumerated(EnumType.STRING)
    private Set<HousingType> housingTypes = new HashSet<>();

    protected MemberPreference() {
    }

    public MemberPreference(long memberId, OffsetDateTime now) {
        this.memberId = memberId;
        updatedAt = now;
    }

    /** 검증된 세 선택 집합을 같은 트랜잭션에서 교체합니다. */
    public void replace(Set<Region> regions, Set<Facility> facilities, Set<HousingType> housingTypes, OffsetDateTime now) {
        this.regions.clear();
        this.regions.addAll(regions);
        this.facilities.clear();
        this.facilities.addAll(facilities);
        this.housingTypes.clear();
        this.housingTypes.addAll(housingTypes);
        updatedAt = now;
    }

    public Set<Region> regions() {
        return Set.copyOf(regions);
    }

    public Set<Facility> facilities() {
        return Set.copyOf(facilities);
    }

    public Set<HousingType> housingTypes() {
        return Set.copyOf(housingTypes);
    }

    public enum Region {
        SEOUL, GYEONGGI
    }

    public enum Facility {
        SUBWAY, BUS_STOP, CONVENIENCE_STORE, SUPERMARKET, HYPERMARKET,
        MEDICAL, CHILDCARE, ELEMENTARY_SCHOOL, GYM, PARK
    }

    public enum HousingType {
        PRIVATE_APT, PUBLIC_SALE, HAPPY_RENTAL, NATIONAL_RENTAL, PURCHASE_RENTAL, OFFICETEL_URBAN, JEONSE_RENTAL, UNKNOWN
    }
}
