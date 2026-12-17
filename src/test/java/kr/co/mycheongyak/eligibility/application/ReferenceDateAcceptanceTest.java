package kr.co.mycheongyak.eligibility.application;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 공고 기준일 판정의 대표 경계 사례입니다(06-1 '법적 판정 기준 시점', 2026-12-15 결정 D1).
 *
 * <p>공고일은 2026년이며, 판정 상태는 MET(충족)·NOT_MET(미충족)·UNKNOWN(알 수 없음)입니다.
 * "확인"은 날짜 근거가 있는 판정, "추정"은 공고일 이후 바뀐 정보가 없어 현재 값을 그대로 쓴 판정입니다.
 * 메서드를 하나씩 완성하고 {@code @Disabled}를 지웁니다.
 */
class ReferenceDateAcceptanceTest {
    @Test
    @Disabled("미구현: #192 바뀐 정보가 없으면 현재 값으로 추정 판정")
    void usesCurrentFactsWhenNoChangeIsKnown() {
        // TODO(박상민, #192): 바뀐 정보가 없으면 현재 입력값으로 판정하되 "추정"임을 표시하는지 확인합니다(06-1 사례 ①).
        //   - 예방하려는 오류: 공고 전에 입력한 정보라는 이유로 모두 보류하거나, 추정을 확인된 사실처럼 보여 주는 문제.

        // Given: 11/01에 "무주택·세대주·예치금 충족"을 입력했고 이후 바뀐 정보가 없는 회원

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 세 조건 모두 MET, assumedCurrentState=true
        //   assumedCurrentStateGroups에 HOUSEHOLD·HOUSING·SUBSCRIPTION
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 세 조건 모두 MET이고 \"추정\"으로 표시");
    }

    @Test
    @Disabled("미구현: #192 공고일에 확인한 정보는 확인 판정")
    void usesConfirmedFactsWhenGroupDateMatches() {
        // TODO(박상민, #192): 공고일에 확인한 정보는 "추정"이 아니라 "확인"으로 판정하는지 확인합니다(06-1 사례 ②).
        //   - 예방하려는 오류: 확인한 정보에도 추정 안내가 붙어 사용자가 다시 확인해야 한다고 오해하는 문제.

        // Given: 무주택·세대주·예치금 정보를 공고일 11/13에 전체 확인한 회원

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 세 조건 모두 확인 판정, assumedCurrentState=false
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 세 조건 모두 확인 판정 (assumedCurrentState=false)");
    }

    @Test
    @Disabled("미구현: #192 조건별로 확인과 추정을 따로 표시")
    void distinguishesHomeHistoryFromHouseholdAssumptions() {
        // TODO(박상민, #192): 조건별로 확인과 추정을 따로 표시하는지 확인합니다(06-1 사례 ③).
        //   - 예방하려는 오류: 한 항목이 추정이라고 전체를 추정으로, 또는 한 항목이 확인이라고 전체를 확인으로 표시하는 문제.

        // Given: 11/20 가입 기록이 있고, 지금 집이 없으며(ownsHome=false) 과거에도 가진 적 없는(ownedHomePreviously=false) 회원

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 본인 무주택은 확인 판정
        //   세대주 여부와 세대 구성은 추정 판정
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 본인 무주택은 확인, 세대주·세대 구성은 추정");
    }

    @Test
    @Disabled("미구현: #192 집을 판 날이 공고일 전인지 후인지 구분")
    void distinguishesDisposalBeforeAndAfterReferenceDate() {
        // TODO(박상민, #192): 집을 판 날짜가 공고일 전인지 후인지에 따라 결과가 달라지는지 확인합니다(06-1 사례 ④).
        //   - 예방하려는 오류: 공고 때는 집이 있었을 수도 있는데 지금 무주택이라는 이유로 무주택 처리하는 문제.

        // Given: 11/10에 집을 팔고 지금은 무주택인 회원

        // When: 같은 입력으로 11/13 공고와 11/05 공고를 각각 판정

        // Then: 11/13 공고: 무주택 확인
        //   11/05 공고: UNKNOWN, 사유 CHANGED_AFTER_REFERENCE_DATE (유주택으로 확정하지 않음)
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 11/13 공고는 무주택, 11/05 공고는 UNKNOWN");
    }

    @Test
    @Disabled("미구현: #192 공고일이 오지 않은 공고는 예상으로만 분류")
    void keepsFutureCandidatesSeparate() {
        // TODO(박상민, #192): 공고일이 아직 오지 않은 공고는 "예상"으로만 분류하는지 확인합니다(06-1 사례 ⑤).
        //   - 예방하려는 오류: 미래 조건이 확정된 것처럼 "지원 가능"과 접수 경로를 안내하는 문제.

        // Given: 오늘 이후인 12/20 공고이며, 다른 보류 사유도 함께 있음

        // When: 공고 기준일(12/20)의 자격을 판정

        // Then: evaluationBasis=PROJECTED_FUTURE, 보류 원인에 FUTURE_REFERENCE_DATE와 다른 사유가 모두 남음
        //   확정 후보에서 제외하고 접수 경로(receiptRouteScheduleIds)는 빈 목록
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: PROJECTED_FUTURE이고 접수 경로는 빈 목록");
    }

    @Test
    @Disabled("미구현: #192 집 2채 중 1채를 팔아도 유주택")
    void preservesOwnershipWhenOneOfTwoHomesIsDisposed() {
        // TODO(박상민, #192): 집 2채 중 1채만 팔면 계속 유주택인지 확인합니다(06-1 사례 ⑥).
        //   - 예방하려는 오류: "처분했다"는 입력만 보고 무주택으로 바꾸는 문제.

        // Given: 본인 명의 집 2채 중 1채의 처분을 직접 입력(DISPOSED)해 1채가 남은 회원

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 남은 1채가 있으므로 유주택
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 남은 1채가 있으므로 유주택");
    }

    @Test
    @Disabled("미구현: #192 예치금은 추정, 통장 가입일은 날짜로 확정")
    void checksDepositAssumptionAndAccountOpeningSeparately() {
        // TODO(박상민, #192): 예치금은 추정할 수 있지만 통장 가입일은 날짜로 확정하는지 확인합니다(06-1 사례 ⑦).
        //   - 예방하려는 오류: 공고일에 통장이 없던 사람을 현재 잔액만 보고 충족 처리하는 문제.

        // Given: (1) 11/20에 현재 예치금 충족을 입력한 회원
        //   (2) 통장 가입일이 11/15인 회원

        // When: 두 회원 각각 11/13 공고의 통장 요건을 판정

        // Then: (1) 예치금 MET(추정)과 청약홈 순위확인서 확인 안내
        //   (2) 통장 요건 NOT_MET(확인)
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 예치금은 MET(추정), 11/15 가입 통장은 NOT_MET");
    }

    @Test
    @Disabled("미구현: #192 공고일 뒤에 전입한 세대원은 제외")
    void excludesHouseholdMemberWhoJoinedAfterNotice() {
        // TODO(박상민, #192): 공고일 뒤에 전입한 세대원은 당시 세대에서 빼는지 확인합니다(06-1 사례 ⑧).
        //   - 예방하려는 오류: 나중에 합친 부모를 부양가족 가점에 넣거나, 그 집 때문에 유주택으로 판정하는 문제.

        // Given: 세대원 1명이 11/15에 전입함(등본에 올라야 세대원이 되는 관계)

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 그 세대원은 부양가족 수와 세대 무주택 판정에서 제외
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 부양가족 수와 세대 무주택 판정에서 제외");
    }

    @Test
    @Disabled("미구현: #192 공고일 뒤의 혼인은 적용하지 않음")
    void doesNotApplyMarriageRetroactively() {
        // TODO(박상민, #192): 공고일 뒤의 혼인을 과거 공고에 적용하지 않는지 확인합니다(06-1 사례 ⑨).
        //   - 예방하려는 오류: 공고 때 미혼이었는데 신혼부부 특별공급이 가능하다고 안내하는 문제.

        // Given: 11/20에 혼인신고한 회원 (배우자는 집을 가지고 있음)

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 신혼부부 특별공급 NOT_MET(확인)
        //   배우자의 집은 공고일 세대의 주택에 포함하지 않음
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 신혼부부 특별공급 NOT_MET, 배우자 집은 제외");
    }

    @Test
    @Disabled("미구현: #192 확실히 가진 집이 있으면 유주택")
    void confirmedNonExemptHomeTakesPrecedence() {
        // TODO(박상민, #192): 확실히 가진 집이 있으면 다른 집의 정보가 불완전해도 유주택인지 확인합니다(06-1 사례 ⑩).
        //   - 예방하려는 오류: 이미 결론이 난 조건을 "확인 필요"로 보류하는 문제.

        // Given: 집 A: 11/01 취득, 제53조 무주택 예외에 해당하지 않으며 지금도 보유
        //   집 B: 11/20 처분, 취득일 모름

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 무주택 조건은 NOT_MET(추정 아님)
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 무주택 조건이 NOT_MET (추정 아님)");
    }

    @Test
    @Disabled("미구현: #192 팔린 집만 걸리면 판정 보류")
    void defersWhenOnlyTheDisposedHomeMayDisqualify() {
        // TODO(박상민, #192): 팔린 집만이 탈락 사유일 수 있으면 보류하는지 확인합니다(06-1 사례 ⑩).
        //   - 예방하려는 오류: 공고일에 집이 있었는지 알 수 없는데 무주택이나 유주택으로 단정하는 문제.

        // Given: 집 B: 11/20 처분, 취득일 모름
        //   집 A: (1) 제53조 예외 적용 (2) 예외 여부 미확인 (3) 11/14 취득, 세 경우를 각각 준비

        // When: 공고 기준일(2026-11-13)의 자격을 판정

        // Then: 세 경우 모두 UNKNOWN, 사유 CHANGED_AFTER_REFERENCE_DATE
        //   참고: A의 취득일이 11/13이면 공고일 당일 보유에 포함
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 세 경우 모두 UNKNOWN");
    }
}
