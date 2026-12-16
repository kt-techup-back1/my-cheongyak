package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Embedded;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 원천 근거를 확보한 공고·주택형의 회차별 납부 일정입니다. */
@Entity
@Table(name = "housing_model_payment_schedule")
public class HousingModelPaymentSchedule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long announcementId;
    private long housingModelId;
    private long announcementRevision;
    private short installmentOrder;
    @Embedded
    private Terms terms;

    protected HousingModelPaymentSchedule() {
    }

    public HousingModelPaymentSchedule(long announcementId, long housingModelId, long announcementRevision,
                                       short installmentOrder, Terms terms) {
        this.announcementId = announcementId;
        this.housingModelId = housingModelId;
        this.announcementRevision = announcementRevision;
        this.installmentOrder = installmentOrder;
        this.terms = terms;
    }

    public short installmentOrder() {
        return installmentOrder;
    }

    public Terms terms() {
        return terms;
    }

    /** 한 회차의 금액·납부 시점과 각 값의 확인 상태 및 출처입니다. */
    @Embeddable
    public record Terms(
            @Enumerated(EnumType.STRING) Stage stage,
            String label,
            BigDecimal ratioPercent,
            Long amountWon,
            @Enumerated(EnumType.STRING) Confirmation amountStatus,
            LocalDate dueDate,
            String dueConditionText,
            @Enumerated(EnumType.STRING) Confirmation dueDateStatus,
            @Enumerated(EnumType.STRING) DataOrigin dataOrigin,
            String evidenceUrl) {
    }

    public enum Stage {
        CONTRACT, INTERIM, BALANCE
    }

    public enum Confirmation {
        CONFIRMED, ASSUMED, UNKNOWN
    }

    public enum DataOrigin {
        API_CONFIRMED, MANUAL_CURATED, ATTACHMENT_PARSED
    }
}
