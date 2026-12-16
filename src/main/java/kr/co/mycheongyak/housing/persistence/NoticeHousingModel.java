package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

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
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "announcement_id")
    private Long announcementId;
    /** 청약홈 MODEL_NO 원문. 재수집 때 같은 주택형을 찾아 ID를 유지합니다. */
    private String modelKey;
    private String modelNo;
    private Long noticeComplexId;
    private String name;
    @Column(name = "exclusive_area_m2")
    private BigDecimal exclusiveAreaM2;
    private Long topPriceWon;
    private Integer specialHouseholdTotal;
    /** 원천 공급 유형별 세대 수 원문. 0, 명시적 null, 키 누락을 구분해 보존합니다. */
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> sourceSupplyCounts;
    @OneToMany
    @BatchSize(size = 32)
    @JoinColumn(name = "housing_model_id", insertable = false, updatable = false)
    @OrderBy("supplyId ASC")
    private List<NoticeQuantity> quantities;

    protected NoticeHousingModel() { }

    public NoticeHousingModel(Long announcementId, String modelKey, String modelNo) {
        this.announcementId = announcementId;
        this.modelKey = modelKey;
        this.modelNo = modelNo;
    }

    public void apply(Content content) {
        noticeComplexId = content.noticeComplexId();
        name = content.name();
        exclusiveAreaM2 = content.exclusiveAreaM2();
        topPriceWon = content.topPriceWon();
        specialHouseholdTotal = content.specialHouseholdTotal();
        sourceSupplyCounts = content.sourceSupplyCounts();
    }

    /** apply에 넘기는 주택형 내용 묶음. 원천에 없는 값은 null로 둡니다. */
    public record Content(Long noticeComplexId, String name, BigDecimal exclusiveAreaM2, Long topPriceWon,
                          Integer specialHouseholdTotal, Map<String, Object> sourceSupplyCounts) { }

    public Long announcementId() {
        return announcementId;
    }

    public String modelKey() {
        return modelKey;
    }

    public void recordModelNo(String sourceModelNo) {
        modelNo = sourceModelNo;
    }

    public String modelNo() {
        return modelNo;
    }

    public Map<String, Object> sourceSupplyCounts() {
        return sourceSupplyCounts;
    }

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
