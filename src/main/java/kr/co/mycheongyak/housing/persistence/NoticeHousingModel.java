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

/**
 * {@code housing_model} 테이블의 주택형 Entity입니다(예: 84A, 전용 84.9409㎡).
 *
 * <ul>
 *   <li>{@code noticeComplexId}가 null이면 단지 소속이 불명확한 주택형입니다. 추정해서 단지에 넣지 않습니다.</li>
 *   <li>{@code exclusiveAreaM2}는 소수 넷째 자리까지 정확해야 하므로 오차가 생기는 double 대신 {@code BigDecimal}을 씁니다.
 *       85㎡ 이하·초과 같은 경계 판정에서 부동소수점 오차는 잘못된 자격 결과로 이어질 수 있습니다.</li>
 *   <li>{@code quantities}: 이 주택형의 공급 방식별 세대 수. {@code @BatchSize(size = 32)}는 여러 주택형의 수량을
 *       주택형마다 따로 SELECT하지 않고 최대 32개씩 IN 조건으로 묶어 읽게 해 N+1 쿼리를 줄입니다.</li>
 * </ul>
 */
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
