package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "housing_model_supply")
@IdClass(NoticeQuantity.Key.class)
public class NoticeQuantity {
    @Id
    @Column(name = "housing_model_id")
    private Long housingModelId;
    @Id
    private Long supplyId;
    private Integer householdCount;
    private String status;

    protected NoticeQuantity() { }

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
