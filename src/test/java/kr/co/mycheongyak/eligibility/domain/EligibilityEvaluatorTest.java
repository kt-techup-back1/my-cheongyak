package kr.co.mycheongyak.eligibility.domain;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.fail;

/**
 * 평가기의 경계값 단위 테스트(담당: 박상민). {@code fixtures/s03.json}의 답변과 기대값을 실제 평가기에 연결합니다.
 * 기대값의 계약 일치는 {@code GuidedFixtureContractTest}가 검사합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 시나리오를 채우고 그 메서드의 {@code @Disabled}만 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
 */
class EligibilityEvaluatorTest {
    /** 서울 시작일 2024-11-13은 MET, 다음 날은 NOT_MET. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void appliesSeoulResidenceBoundary() {
        // TODO(Sara03C, #70): [자격 2] s03의 seoulAtBoundary·seoulNextDay를 평가한다.
        fail("[자격 2] 시나리오를 작성하세요.");
    }

    /** 예치금 3,000,000원은 MET, 2,999,999원은 NOT_MET. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void appliesDepositBoundary() {
        // TODO(Sara03C, #70): [자격 2] s03의 depositOneWonShort를 평가한다.
        fail("[자격 2] 시나리오를 작성하세요.");
    }

    /** 해외 체류 YES·null·생략과 인천 현재 주소만 있는 경우. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void separatesUnknownFromNotAnswered() {
        // TODO(Sara03C, #70): [자격 2] s03의 나머지 시나리오에서 UNKNOWN·NOT_ANSWERED와 unknownCause를 확인한다.
        fail("[자격 2] 시나리오를 작성하세요.");
    }

    /** 민영 아닌 GENERAL은 UNSUPPORTED_SUPPLY, 규칙 없음은 RULE_NOT_VERIFIED. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void holdsUnsupportedOrUnverifiedConditions() {
        // TODO(Sara03C, #70): [자격 2] reason 우선순위와 주택형 생략의 MORE_INPUT_REQUIRED를 확인한다.
        fail("[자격 2] 시나리오를 작성하세요.");
    }
}
