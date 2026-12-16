package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

/** 검토된 자금 정책이 없으면 빈 결과를 반환해 호출자가 보류할 수 있게 합니다. */
public interface FinancePolicyRepository extends Repository<FinancePolicy, Long> {
    Optional<FinancePolicy> findByPolicyKey(String policyKey);
}
