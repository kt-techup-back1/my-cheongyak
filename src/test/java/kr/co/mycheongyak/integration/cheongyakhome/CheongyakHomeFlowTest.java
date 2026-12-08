package kr.co.mycheongyak.integration.cheongyakhome;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/** 외부 HTTP·정규화·수집 증거를 DB 없이 검증하는 시작점입니다. 구현한 시나리오부터 활성화합니다. */
class CheongyakHomeFlowTest {
    @Test
    @Disabled("[수집 1] 원천 HTTP 호출을 연결할 때 작성합니다.")
    void usesFilteredCountAndDistinguishesFailureFromAnEmptyPage() {
        // TODO(kyhdudgns113, #63): [수집 1] 루프백 HTTP 대역에 matchCount=0, totalCount>0 응답과 실패 응답을 각각 준비한다.
        //   정상 빈 페이지는 성공, 타임아웃·비정상 응답·잘못된 JSON은 실패로 구별한다.
        //   공고 조회는 일자·지역, 주택형 조회는 두 원천 키가 실제 요청에 포함되는지 확인한다.
        fail("HTTP 대역과 페이지 단언을 작성하세요.");
    }

    @Test
    @Disabled("[수집 1] 원천 응답을 정규화할 때 작성합니다.")
    void preservesSourceIdentityAndDistinguishesZeroFromUnknownQuantity() {
        // TODO(kyhdudgns113, #63): [수집 1] 가상 공고·주택형 JSON에 선행 0이 있는 원천 키, 주소 원문, 수량 0/null을 넣는다.
        //   키·주소가 보존되고 분류가 UNKNOWN이면 임의 추정하지 않는지 확인한다.
        //   역전 일정은 빠지고 missingFields에 근거가 남아야 한다.
        fail("가상 응답과 정규화 단언을 작성하세요.");
    }

    @Test
    @Disabled("[수집 1] 배치 조립을 구현할 때 작성합니다.")
    void marksOnlyCompleteInScopeCollectionAsComplete() {
        // TODO(kyhdudgns113, #63): [수집 1] Client·Mapper 대역과 ImportService 호출 캡처로 배치 증거를 비교한다.
        //   기대 건수·고유 키·성공 페이지가 일치할 때만 COMPLETE가 되는지 확인한다.
        //   중복 키, 범위 밖 행, 건수 변동, 주택형 페이지 실패는 각각 COMPLETE를 막아야 한다.
        fail("대역과 수집 증거 단언을 작성하세요.");
    }
}
