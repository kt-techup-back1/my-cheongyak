package kr.co.mycheongyak;

import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/** 공고 갱신과 자격 분석 조회가 겹칠 때의 스냅샷 일관성 테스트입니다(담당: 김동윤). */
class EligibilitySourceSnapshotTest {

    @Test
    @Disabled("#144 구현 대기")
    void keepsOneRevisionWhileNoticeIsUpdated() {
        // TODO(김동윤, #144): 래치로 순서를 제어해 확인합니다(sleep 금지). 실제 적용된 격리 수준도 확인합니다.
        // Given: revision 7인 공고와 공급·주택형·일정
        // When: 트랜잭션 A가 공고를 읽은 직후 B가 revision 8로 갱신·커밋하고, A가 하위 데이터를 읽음
        // Then: A의 결과는 모두 revision 7이고, 새 조회에서는 revision 8이 보임
        fail("#144에서 작성합니다.");
    }
}
