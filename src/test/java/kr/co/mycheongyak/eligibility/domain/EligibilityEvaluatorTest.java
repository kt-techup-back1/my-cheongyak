package kr.co.mycheongyak.eligibility.domain;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.fail;

/**
 * 평가기의 경계값 단위 테스트(담당: 박상민). {@code fixtures/s03.json}의 답변과 기대값을 실제 평가기에 연결합니다.
 * 기대값의 계약 일치는 {@code GuidedFixtureContractTest}가 검사합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: 답변은 s03의 case별 answers를 {@code GuestAnswersValidator.validate}에 통과시켜 만듭니다.
 * EligibilitySource는 fixtures/munrae.sql의 문래 값(공고 1024, 기준일 2026-11-13, SEOUL, ACTIVE, PRIVATE,
 * 공급 2050 GENERAL, 주택형 3101의 84.9409㎡)으로 만듭니다. 적용할 규칙 키는 [자격 2]에서 정한 값을 씁니다.
 */
class EligibilityEvaluatorTest {
    /** 서울 시작일 2024-11-13은 MET, 다음 날은 NOT_MET. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void appliesSeoulResidenceBoundary() {
        // TODO(Sara03C, #70): [자격 2] s03의 seoulAtBoundary·seoulNextDay를 평가한다.

        // Given: s03의 seoulAtBoundary(서울 시작일 2024-11-13)와 seoulNextDay(2024-11-14), 위의 문래 source와 규칙.
        // When: 두 입력으로 evaluate를 각각 호출한다.
        // Then: conditionCode가 REGIONAL_RESIDENCE_PRIORITY인 check를 찾아 비교한다.
        //   - seoulAtBoundary: MET, priorityGroup LOCAL.
        //   - seoulNextDay: NOT_MET, priorityGroup METROPOLITAN_OTHER(수도권 기타지역이며 신청 불가가 아니다).
        //   - 기대값은 s03의 expected 값에서 읽는다. 실패하면 경계일 포함 여부를 본다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }

    /** 예치금 3,000,000원은 MET, 2,999,999원은 NOT_MET. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void appliesDepositBoundary() {
        // TODO(Sara03C, #70): [자격 2] s03의 depositOneWonShort를 평가한다.

        // Given: s03의 seoulAtBoundary(예치금 3,000,000원)와 depositOneWonShort(2,999,999원). 선택 주택형은 3101(84.9409㎡).
        // When: 두 입력으로 evaluate를 각각 호출한다.
        // Then: conditionCode SUBSCRIPTION_ACCOUNT_AMOUNT, scope SUBSCRIPTION_ACCOUNT인 check가
        //   3,000,000원은 MET, 2,999,999원은 NOT_MET이다. 두 입력의 지역 우선 조건 결과는 같게 유지된다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }

    /** 해외 체류 YES·null·생략과 인천 현재 주소만 있는 경우. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void separatesUnknownFromNotAnswered() {
        // TODO(Sara03C, #70): [자격 2] s03의 나머지 시나리오에서 UNKNOWN·NOT_ANSWERED와 unknownCause를 확인한다.

        // Given: s03의 overseasStayExceeded(YES), overseasStayUnknown(null), overseasStayNotAnswered(키 생략),
        //   incheonCurrentOnly. 네 입력 모두 통장 답변이 없다.
        // When: 입력마다 evaluate를 호출한다.
        // Then:
        //   - 통장 금액 조건은 NOT_ANSWERED, priorityGroup은 UNKNOWN이다.
        //   - YES·null·인천의 REGIONAL_RESIDENCE_PRIORITY는 UNKNOWN이다.
        //   - 키 생략은 s03에 지역 우선 조건의 기대값이 없다. MET이 아닌지만 확인하고 정확한 상태는 합의한다.
        //   - 인천 현재 주소만으로는 APPLICATION_RESIDENCE도 UNKNOWN이다.
        //   - UNKNOWN인 check만 unknownCause가 있고(OpenAPI의 네 값 중 하나) 나머지 상태는 null이다.
        //     사례별로 어떤 값을 쓸지는 문서에 정해져 있지 않으므로 구현 전에 합의해 기대값으로 고정한다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }

    /** 민영 아닌 GENERAL은 UNSUPPORTED_SUPPLY, 규칙 없음은 RULE_NOT_VERIFIED. */
    @Test
    @Disabled("[자격 2] 기능 구현과 함께 작성합니다.")
    void holdsUnsupportedOrUnverifiedConditions() {
        // TODO(Sara03C, #70): [자격 2] reason 우선순위와 주택형 생략의 MORE_INPUT_REQUIRED를 확인한다.

        // Given: 답변은 s03 seoulAtBoundary를 쓰고 source·규칙을 하나씩 바꾼다.
        //   - housingClassification이 NATIONAL, UNKNOWN인 GENERAL 공급
        //   - 적용할 검증 규칙이 없는 선택(Selection의 두 키가 null)
        //   - 주택형별 평가가 필요한 규칙이 있는데 model이 null
        //   - 미지원 공급이면서 규칙도 없는 겹친 경우
        // When: 경우마다 evaluate를 호출한다.
        // Then:
        //   - reason은 순서대로 UNSUPPORTED_SUPPLY, RULE_NOT_VERIFIED, MORE_INPUT_REQUIRED, UNSUPPORTED_SUPPLY다.
        //   - 미지원·규칙 없음에서 NOT_MET인 check가 없고 priorityGroup은 UNKNOWN이다.
        //   - 우선순위는 OpenAPI FirstEligibilityResult의 reason 설명을 따른다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }
}
