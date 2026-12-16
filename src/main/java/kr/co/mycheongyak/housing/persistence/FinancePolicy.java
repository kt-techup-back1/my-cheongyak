package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 공식 출처에서 확인한 자금 정책 숫자와 기준일입니다. 사용자 가정은 저장하지 않습니다. */
@Entity
@Table(name = "finance_policy")
public class FinancePolicy {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String policyKey;
    private BigDecimal loanRatioPercent;
    private Long policyLimitWon;
    private BigDecimal annualInterestPercent;
    private LocalDate asOf;
    private String officialUrl;

    protected FinancePolicy() {
    }

    public BigDecimal loanRatioPercent() {
        return loanRatioPercent;
    }

    public Long policyLimitWon() {
        return policyLimitWon;
    }

    public BigDecimal annualInterestPercent() {
        return annualInterestPercent;
    }

    public LocalDate asOf() {
        return asOf;
    }

    public String officialUrl() {
        return officialUrl;
    }
}
