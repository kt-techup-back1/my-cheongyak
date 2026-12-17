package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/** 신청에 영향을 주는 값 변경만 정정 사건으로 기록하고, 확인된 정정은 모두 알리는지 확인하는 테스트 골격입니다. 구현할 때 DB를 쓰는 실제 검증으로 바꿉니다. */
class CorrectionPolicyAcceptanceTest {
    /** 접수 일정·분양가·공급 세대수가 바뀐 전체 수집은 바뀐 항목 분류로 정정 사건이 한 건 기록되는지 확인합니다. */
    @Test
    @Disabled("미구현: #236 일정·분양가·공급 물량 변경의 정정 사건 기록")
    void relevantValueChangesAreRecordedAsCorrections() {
        // TODO(강영훈, #236): 같은 공고를 두 번 수집해 정정 사건을 확인합니다.
        //   - 두 번째 수집 뒤 correction_incident_outbox를 조회합니다.

        // Given: 전체 수집으로 저장한 공고의 접수일·분양가·공급 세대수가 원천에서 바뀝니다.

        // When: 같은 원천 키를 다시 전체 수집합니다.

        // Then: 바뀐 항목의 분류가 한 건으로 기록됩니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 같은 수집을 다시 적용해도 사건이 늘지 않고, 값이 되돌아왔다가 다시 바뀌면 별개 사건이 되는지 확인합니다. */
    @Test
    @Disabled("미구현: #236 정정 사건 식별(재시도·되돌림 후 재변경)")
    void incidentIdentityIsStableForRetriesAndDistinctAfterRevertingAndChangingAgain() {
        // TODO(강영훈, #236): evidenceReference가 value-change:{공고ID}:{revision}인지와 사건 수를 correction_incident_outbox에서 확인합니다.
        //   - 수집 배치 증거 ID는 쓰지 않으므로 수동 재실행으로 배치가 새로 생겨도 사건은 늘지 않아야 합니다.

        // Given: 마감일이 A에서 B로 바뀐 전체 수집이 한 번 기록돼 있습니다.

        // When: 같은 수집을 다시 적용한 뒤 마감일이 A로 되돌아오고, 다시 B로 바뀌는 수집을 적용합니다.

        // Then: 재적용에서는 사건이 늘지 않고, 되돌림과 재변경은 revision이 달라 각각 별개의 사건으로 기록됩니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 원천이 비워 둔 것으로 기록된 핵심 항목이 후속 전체 수집에서 채워지면 사건으로 기록하고, 수집 보강은 기록하지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #236 뒤늦게 채워진 핵심 정보의 구분")
    void lateFilledValuesAreRecordedOnlyWhenTheSourceHadLeftThemEmpty() {
        // TODO(강영훈, #236): MissingField의 구조화된 종류(SOURCE_OMITTED·COLLECTION_INCOMPLETE·UNPARSEABLE) 추가 뒤 활성화합니다.
        //   - 대기 시간 같은 임의 기준은 쓰지 않습니다(07 구현 명세).

        // Given: 최초 수집에서 분양가가 원천 누락으로 기록된 공고와, 부분 수집(LH 상세 실패)으로 공급 세대수가 비어 있던 공고가 있습니다.

        // When: 두 공고를 각각 후속 전체 수집하고 값이 채워집니다.

        // Then: 분양가 채움은 PRICE 분류의 사건 한 건으로 기록되고, 공급 세대수 채움은 사건이 기록되지 않습니다. 최초 수집은 사건이 아닙니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 부분 수집은 정정 사건으로 기록하지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #236 부분 수집의 사건 제외")
    void incompleteCollectionsAreNotRecordedAsCorrections() {
        // TODO(강영훈, #236): 정정 사건이 만들어지지 않았는지 확인합니다.
        //   - 수집 뒤 correction_incident_outbox가 0건인지 조회합니다.
        //   - 오탈자뿐인 수집을 걸러 내는 기대값은 두지 않습니다(현재 데이터로 판별할 수 없음, 07 문서).

        // Given: 일정·분양가·공급 세대수 값이 기존과 다른 부분 수집(PARTIAL)이 있습니다.

        // When: 부분 수집으로 다시 수집합니다.

        // Then: 정정 사건은 기록되지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 오탈자뿐이라는 근거가 없는 정정은 제외하지 않고 일반 정정 알림을 보내는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 오탈자 근거가 없는 정정의 일반 알림 유지")
    void correctionWithoutTypoOnlyEvidenceKeepsTheGeneralNotice() {
        // TODO(심민승, #187): 확정된 정정 사건이 오탈자뿐이라는 근거 없이 소비될 때 알림 행을 조회합니다.
        //   - 일정·분양가·공급 세대수가 그대로라는 사실만으로 오탈자뿐이라고 판단하지 않습니다.

        // Given: 분류가 비어 있거나 OTHER뿐인 확정 정정 사건이 있고, 오탈자뿐이라는 근거는 없습니다.

        // When: 정정 알림 소비자가 사건을 처리합니다.

        // Then: 일반 정정 알림이 만들어집니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 분류가 빈 목록·OTHER뿐·null인 확정 정정도 변경 내용을 추측하지 않는 일반 안내 알림으로 보내는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 분류를 알 수 없는 정정의 일반 안내 알림")
    void unclassifiedCorrectionCreatesGenericNotification() {
        // TODO(심민승, #187): 정정 알림 소비자의 처리 결과를 확인합니다.
        //   - 분류 3가지(빈 목록·OTHER뿐·null) 각각에 대해 notification 행과 안내 문구를 조회합니다.

        // Given: 분류가 빈 목록·OTHER뿐·null인 확정 정정 3건과 각 공고의 즐겨찾기 회원이 있습니다.

        // When: 소비자가 각 정정을 처리합니다.

        // Then: 회원마다 알림이 한 건씩 만들어지고, 문구는 "공고가 정정됐습니다. 정확한 변경 내용은 공식 공고 원문을 확인해 주세요."이며 변경 항목을 적지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 분류가 SCHEDULE이면 일정 정정 문구로 한 번만 알리고, 같은 사건을 다시 처리해도 늘지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 분류별 정정 알림과 중복 방지")
    void classifiedCorrectionNotifiesOnceWithItsCategory() {
        // TODO(심민승, #187): 같은 사건을 두 번 처리해 notification 행 수를 확인합니다.
        //   - 알림 고유 제약(회원·correction_incident_key)이 중복을 막는지 함께 조회합니다.

        // Given: 분류가 SCHEDULE인 확정 정정과 즐겨찾기 회원이 있습니다.

        // When: 같은 정정 사건을 두 번 처리합니다.

        // Then: 알림은 한 건이고 일정 정정 문구입니다.
        fail("기능 구현 후 활성화합니다.");
    }
}
