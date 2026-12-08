package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import org.springframework.stereotype.Component;

/**
 * 이번 판정에 적용할 검증된 규칙 집합을 고릅니다. 담당: 박상민(자격 분석). <b>현재 미구현</b>.
 *
 * <p>규칙 집합은 eligibility 영역의 버전 관리 파일로 둡니다(06 청약 규칙 "규칙 집합과 버전").
 * 검증·승인되지 않은 규칙 값은 만들지 않습니다. 실제로 적용한 집합이 없으면 해당 키는 null입니다.
 */
@Component
public class RuleSetCatalog {
    public Selection select(EligibilitySource source) {
        // TODO(Sara03C, #70): [자격 2] 공고 기준일·주택 분류·공급 유형에 맞는 법령 집합을 고른다.
        //   공고별 집합은 저장한 지문이 source.noticeFingerprint와 같을 때만 적용한다.
        //   규칙 파일의 형식과 위치를 정하고 승인된 조건만 등록한다.
        throw ApiException.notImplemented();
    }

    /** 선택한 규칙 집합 키. 적용한 집합이 없으면 null입니다. */
    public record Selection(String lawRuleSetKey, String noticeRuleSetKey) { }
}
