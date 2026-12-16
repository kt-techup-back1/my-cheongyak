package kr.co.mycheongyak.eligibility.application;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/** 06-1 청약 판정 구현 명세 §6-1의 D1 대표 경계 사례입니다. */
class ReferenceDateAcceptanceTest {
    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void usesCurrentFactsWhenNoChangeIsKnown() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고와 11/01에 입력한 무주택·세대주·예치금 충족 사실이 있습니다. 변동 정보는 없습니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 세 조건이 MET이고 assumedCurrentState=true이며 HOUSEHOLD·HOUSING·SUBSCRIPTION을 전달합니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void usesConfirmedFactsWhenGroupDateMatches() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고와 11/13에 전체 확인한 무주택·세대주·예치금 사실이 있습니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 세 조건은 확인 판정이고 assumedCurrentState=false입니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void distinguishesHomeHistoryFromHouseholdAssumptions() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고, 11/20 가입 기록, ownsHome=false, ownedHomePreviously=false입니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 본인 무주택은 확인하고 세대주·세대 구성은 추정합니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void distinguishesDisposalBeforeAndAfterReferenceDate() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/10 처분 후 현재 무주택인 같은 입력을 11/13 및 11/05 공고에 사용합니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 11/13은 확인 무주택이고 11/05는 UNKNOWN과 CHANGED_AFTER_REFERENCE_DATE입니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void keepsFutureCandidatesSeparate() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 현재보다 뒤인 12/20 공고가 있고 다른 보류 사유도 있습니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: PROJECTED_FUTURE와 FUTURE_REFERENCE_DATE를 보존하며 확정 후보와 접수 경로에서 제외합니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void preservesOwnershipWhenOneOfTwoHomesIsDisposed() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 회원이 두 채 중 한 채를 명시 처분했고 본인 보유 주택 한 채가 남았습니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 남은 주택을 기준으로 유주택을 유지합니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void checksDepositAssumptionAndAccountOpeningSeparately() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고와 11/20에 입력한 현재 충족 예치금, 11/15 통장 가입 사례를 비교합니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 현재 예치금은 추정 MET 및 순위확인서 안내, 가입일 이후 바뀐 사례의 통장 요건은 확인 NOT_MET입니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void excludesHouseholdMemberWhoJoinedAfterNotice() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고와 11/15에 전입한 등본 편입 대상 세대원이 있습니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 해당 세대원은 당시 부양가족과 세대 무주택 계산에서 제외합니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void doesNotApplyMarriageRetroactively() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고와 11/20 혼인신고가 있습니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 신혼부부 특공은 확인 NOT_MET이고 배우자 주택을 당시 세대에 포함하지 않습니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void confirmedNonExemptHomeTakesPrecedence() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고, 현재 A는 11/01 취득한 예외 미해당 주택, B는 11/20 처분 및 취득일 미상입니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 무주택은 추정 없이 확인된 NOT_MET입니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 공고 기준일을 적용한 자격 판정")
    void defersWhenOnlyTheDisposedHomeMayDisqualify() {
        // TODO(박상민, #192): 공고 기준일과 회원 사실을 조합하는 자격 평가 결과를 검사합니다.

        // Given: 11/13 공고, B는 11/20 처분과 취득일 미상입니다. A의 제53조 예외 적용·미확인 및 11/14 취득을 각각 확인합니다.

        // When: 승인된 기준일 규칙으로 자격이나 후보 상태를 분석합니다.

        // Then: 무주택은 UNKNOWN/CHANGED_AFTER_REFERENCE_DATE입니다. A가 11/13에 취득됐다면 당일 보유에는 포함합니다.
        fail("기준일 판정 구현 후 활성화합니다.");
    }
}
