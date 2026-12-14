package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/**
 * {@code housing_model_supply} 테이블: "어떤 주택형이 어떤 공급 방식으로 몇 세대인가"를 나타냅니다.
 *
 * <h2>복합 키</h2>
 * 이 테이블은 단일 id 열이 없고 (housing_model_id, supply_id) 두 열을 합쳐 기본 키로 씁니다.
 * JPA에서는 {@code @IdClass}와 키 record({@link Key})로 이를 표현합니다.
 *
 * <h2>DB가 지켜 주는 규칙(V1의 CHECK·FK)</h2>
 * <ul>
 *   <li>status가 CONFIRMED이면 householdCount는 0 이상 필수, SOURCE_EMPTY·UNVERIFIED_MAPPING이면 반드시 null입니다.
 *       "값이 없음"과 "0세대"를 섞지 않기 위한 제약입니다.</li>
 *   <li>복합 FK로 주택형과 공급이 <b>같은 공고</b>에 속할 때만 저장됩니다. 다른 공고의 공급을 잘못 연결하는 데이터를 DB가 거부합니다.</li>
 * </ul>
 */
@Entity
@Table(name = "housing_model_supply")
@IdClass(NoticeQuantity.Key.class)
public class NoticeQuantity {
    @Id
    @Column(name = "housing_model_id")
    private Long housingModelId;
    @Id
    private Long supplyId;
    /** 기본 키는 아니지만 복합 FK에 필요한 열입니다. */
    @Column(name = "announcement_id")
    private Long announcementId;
    private Integer householdCount;
    private String status;

    protected NoticeQuantity() { }

    public NoticeQuantity(Long announcementId, Long housingModelId, Long supplyId) {
        this.announcementId = announcementId;
        this.housingModelId = housingModelId;
        this.supplyId = supplyId;
    }

    public void apply(Integer newHouseholdCount, String newStatus) {
        householdCount = newHouseholdCount;
        status = newStatus;
    }

    public Long announcementId() {
        return announcementId;
    }

    /** JPA 복합 키 클래스. 동등 비교가 필요하므로 equals/hashCode를 자동 제공하는 record로 만들었습니다. */
    public record Key(Long housingModelId, Long supplyId) implements java.io.Serializable { }

    public Long housingModelId() {
        return housingModelId;
    }

    public Long supplyId() {
        return supplyId;
    }

    public Integer householdCount() {
        return householdCount;
    }

    public String status() {
        return status;
    }
}
