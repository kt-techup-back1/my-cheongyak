package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 아직 구현되지 않은 MVP 기능의 테스트 목록입니다(07 MVP 구현 명세).
 *
 * <p>담당 이슈의 TODO와 Given·When·Then이 작성할 테스트의 내용입니다. 이 파일은 DB를 띄울 수 없는
 * {@code src/test}에 있으므로, DB·HTTP가 필요한 테스트는 {@code src/integrationTest}에 작성하고
 * 여기의 메서드는 같은 PR에서 지웁니다(각 이슈의 '테스트·완료 기준' 참고).
 */
class MvpFeatureAcceptanceTest {
    @Test
    @Disabled("미구현: #187 정정 한 번에 알림 한 건")
    void correctionAndRevisionOfOneIncidentCreateOneNotification() {
        // TODO(심민승, #187): 정정 한 번에 알림이 한 건만 생기는지 확인합니다.
        //   - 예방하려는 오류: 정정 전 공고 두 개를 즐겨찾기한 회원이 같은 알림을 여러 번 받는 문제.
        //   - 참고: 저장 계층 검증은 CorrectionOutboxIntegrationTest에 있습니다.

        // Given: 공고가 A → B → C로 두 번 정정됐고, 회원 한 명이 A와 B를 즐겨찾기함

        // When: C의 '계보 연결'과 'revision 갱신' 처리가 같은 정정 사건으로 동시에 실행되고, 같은 공고를 다시 수집함

        // Then: 회원의 CORRECTED(정정) 알림은 1건, 중복 방지 키는 superseded:{C의 공고 ID}
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 두 경로가 동시에 처리해도 정정 알림은 1건");
    }
}
