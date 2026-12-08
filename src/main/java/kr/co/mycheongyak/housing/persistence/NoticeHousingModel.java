package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.List;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "housing_model")
public class NoticeHousingModel {
    @Id
    private Long id;
    private Long noticeComplexId;
    private String name;
    @Column(name = "exclusive_area_m2")
    private BigDecimal exclusiveAreaM2;
    private Long topPriceWon;
    private Integer specialHouseholdTotal;
    @OneToMany
    @BatchSize(size = 32)
    @JoinColumn(name = "housing_model_id", insertable = false, updatable = false)
    @OrderBy("supplyId ASC")
    private List<NoticeQuantity> quantities;

    protected NoticeHousingModel() { }

    public Long id() {
        return id;
    }

    public Long noticeComplexId() {
        return noticeComplexId;
    }

    public String name() {
        return name;
    }

    public BigDecimal exclusiveAreaM2() {
        return exclusiveAreaM2;
    }

    public Long topPriceWon() {
        return topPriceWon;
    }

    public Integer specialHouseholdTotal() {
        return specialHouseholdTotal;
    }

    public List<NoticeQuantity> quantities() {
        return quantities;
    }
}
