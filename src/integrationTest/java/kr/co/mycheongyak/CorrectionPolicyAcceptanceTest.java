package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/** 청약 신청에 영향을 주는 변경만 정정 사건·알림이 되는지 확인하는 테스트 골격입니다. 구현할 때 DB를 쓰는 실제 검증으로 바꿉니다. */
class CorrectionPolicyAcceptanceTest {
    /** 접수 일정·분양가·공급 세대수가 바뀐 전체 수집은 바뀐 항목 분류로 정정 사건이 한 건 기록되는지 확인합니다. */
    @Test
    @Disabled("미구현: #189 일정·분양가·공급 물량 변경의 정정 사건 기록")
    void relevantValueChangesAreRecordedAsCorrections() {
        // TODO(강영훈, #189): 같은 공고를 두 번 수집해 정정 사건을 확인합니다.
        //   - 두 번째 수집 뒤 correction_incident_outbox를 조회합니다.

        // Given: 전체 수집으로 저장한 공고의 접수일·분양가·공급 세대수가 원천에서 바뀝니다.

        // When: 같은 원천 키를 다시 전체 수집합니다.

        // Then: 바뀐 항목의 분류가 한 건으로 기록됩니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 제목만 바뀌었거나 처음 채워진 값, 부분 수집은 정정 사건으로 기록하지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #189 정정이 아닌 수집의 사건 제외")
    void editsAndIncompleteCollectionsAreNotCorrections() {
        // TODO(강영훈, #189): 정정 사건이 만들어지지 않았는지 확인합니다.
        //   - 각 수집 뒤 correction_incident_outbox가 0건인지 조회합니다.

        // Given: 제목만 바뀐 수집, 처음 채워진 값, 부분 수집이 있습니다.

        // When: 각각 다시 수집합니다.

        // Then: 정정 사건은 기록되지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 분류가 OTHER뿐인 정정은 알림을 만들지 않고, 분류를 모르면(null) 알리는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 중요 변경이 없는 정정의 알림 제외")
    void correctionWithoutAnApplicationRelevantChangeCreatesNoNotification() {
        // TODO(심민승, #187): 정정 알림 소비자의 처리 결과를 확인합니다.
        //   - 소비자가 돌려준 결과와 notification 행 수를 함께 조회합니다.

        // Given: 분류가 OTHER뿐인 확정 정정과 즐겨찾기 회원이 있습니다.

        // When: 소비자가 처리합니다.

        // Then: 알림을 만들지 않습니다. 분류를 모르면(null) 알립니다.
        fail("기능 구현 후 활성화합니다.");
    }
}
