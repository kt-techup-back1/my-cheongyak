package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 답변과 공고 근거를 비교해 조건별 결과를 계산합니다. 담당: 박상민(자격 분석). <b>현재 미구현</b>.
 *
 * <p>부수 효과가 없는 계산입니다. DB·HTTP·현재 시각을 쓰지 않고 판단 기준일은 {@code source.noticeDate}입니다.
 * 근거가 없거나 입력이 모호하면 NOT_MET이 아니라 UNKNOWN입니다. 생략은 NOT_ANSWERED, 명시적 null은 UNKNOWN입니다.
 */
@Component
public class EligibilityEvaluator {
    /**
     * @param source 취소·출처 미확인이 아닌 공고의 분석 재료
     * @param answers 최신 답변의 사본
     * @param rules 적용할 규칙 집합
     * @return 조건별 결과, 종합 사유, 지역 우선 그룹
     */
    public Evaluation evaluate(EligibilitySource source, GuestAnswers answers, RuleSetCatalog.Selection rules) {
        // TODO(Sara03C, #70): [자격 2] 답변 상태(생략/null/값)와 공고 근거로 조건별 ConditionCheck를 만든다.
        //   근거 부족은 UNKNOWN과 unknownCause로 표시한다. 거주 기간 계산은 06 청약 규칙 "거주 입력과 계산"을 따른다.
        //   reason은 미지원 공급 → 공고 근거 누락 → 검증 규칙 없음 → 필수 입력 부족(필요한 주택형 생략 포함)
        //   → 부분 검증 순으로 고른다. 민영 규칙은 PRIVATE의 GENERAL에만 적용한다.
        //   EligibilityEvaluatorTest에서 fixtures/s03.json의 경계값을 비교한다.
        throw ApiException.notImplemented();
    }

    /** 평가 결과. priorityGroup은 검증된 분기가 없으면 UNKNOWN입니다. */
    public record Evaluation(List<ConditionCheck> checks, String reason, String priorityGroup) {
        public Evaluation {
            checks = List.copyOf(checks);
        }
    }
}
