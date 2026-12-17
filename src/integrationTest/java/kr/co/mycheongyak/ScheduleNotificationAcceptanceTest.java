package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 일정 알림의 지연 발송·늦은 수집·중복 방지를 확인하는 테스트 골격입니다(담당: 심민승).
 * <p>정책은 07 구현 명세의 "알림 시점과 사건 키"와 "지연·늦은 수집 시 일정 알림"입니다.
 * 구현할 때 시계를 고정할 수 있는 테스트용 Clock과 DB를 쓰는 실제 검증으로 바꿉니다.
 */
class ScheduleNotificationAcceptanceTest {
    /** 예정된 알림이 서버 지연으로 늦어져도 접수 마감 전이면 한 번 보내고, 문구는 보내는 시점의 남은 기간을 따르는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 지연된 일정 알림의 발송과 문구")
    void delayedAlertIsSentBeforeTheReceiptDeadlineWithTheCurrentWording() {
        // TODO(심민승, #187): 테스트용 Clock으로 시각을 고정해 알림 행과 문구를 확인합니다.
        //   - 마감 시각이 없는 공고의 "오늘 마감" 문구는 쓰지 않습니다(마감 시각 확보 전, 07 문서).

        // Given: 접수 마감이 모레인 공고를 즐겨찾기한 회원이 있고, 마감 D-3 알림 실행이 하루 늦게 일어납니다.

        // When: 알림 워커가 실행됩니다.

        // Then: 마감 전이므로 알림이 한 건 만들어지고 문구는 실행 시점의 남은 기간을 기준으로 합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 마감 시각이 없는 공고는 KST 마감일이 시작된 뒤에는 알림을 만들지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 마감일 시작 후 일정 알림 제외")
    void noAlertIsCreatedAfterTheDeadlineDayHasStartedWhenNoDeadlineTimeExists() {
        // TODO(심민승, #187): KST 기준 마감일 00:00 직전·직후의 두 실행에서 notification 행을 조회합니다.

        // Given: 마감 시각이 없고 접수 마감이 오늘(KST)인 공고를 즐겨찾기한 회원이 있습니다.

        // When: 오늘 00:00 이후에 알림 워커가 실행됩니다.

        // Then: 알림이 만들어지지 않습니다. 같은 공고를 어제 23:59에 실행하면 한 건 만들어집니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 늦게 수집된 공고도 마감 전이면 즐겨찾기한 회원에게 알리고, 마감일 당일 첫 수집은 알리지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 늦게 수집한 공고의 일정 알림")
    void lateCollectedNoticeNotifiesOnlyBeforeTheDeadlineDay() {
        // TODO(심민승, #187): 수집 시각을 바꿔 두 공고의 알림 행 수를 비교합니다.

        // Given: 접수 마감이 모레인 공고와 오늘인 공고가 각각 방금 처음 수집됐고 즐겨찾기한 회원이 있습니다.

        // When: 알림 워커가 실행됩니다.

        // Then: 모레 마감 공고는 현재 단계의 알림 한 건이 만들어지고, 오늘 마감 공고는 만들어지지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 접수 시작 알림이 늦어져도 접수 마감 전이면 "접수가 진행 중입니다" 문구로 보내고, 마감 뒤에는 만들지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 지연된 접수 시작 알림의 발송과 문구")
    void delayedReceiptStartAlertIsSentOnlyBeforeTheDeadline() {
        // TODO(심민승, #187): 테스트용 Clock으로 시각을 고정해 문구와 행 수를 확인합니다.
        //   - 마감 시각이 없으면 KST 마감일 00:00 전까지만 보냅니다.

        // Given: 접수가 시작됐지만 마감 전인 공고를 즐겨찾기한 회원이 있고, 시작일 09:00 실행이 건너뛰어졌습니다.

        // When: 접수 마감일 전날 23:59에 이어 마감일 00:00 이후에 알림 워커가 실행됩니다.

        // Then: 첫 실행에는 "접수가 진행 중입니다" 문구의 알림이 한 건 만들어지고, 두 번째 실행에는 새 알림이 없습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 당첨 발표 알림은 발표 예정일(KST) 당일에만 만들고, 발표 완료를 단정하지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 당첨 발표 알림의 당일 한정과 문구")
    void winnerAlertIsSentOnlyOnTheAnnouncementDayWithoutClaimingResults() {
        // TODO(심민승, #187): 발표 예정일 당일과 다음 날 두 실행에서 알림 행과 문구를 확인합니다.
        //   - 늦게 수집한 공고도 같은 기준을 따릅니다.

        // Given: 발표 예정일이 오늘(KST)인 공고를 즐겨찾기한 회원이 있고, 09:00 실행이 건너뛰어졌습니다.

        // When: 같은 날 저녁과 다음 날에 알림 워커가 실행됩니다.

        // Then: 당일에는 알림이 한 건 만들어지고 문구는 "발표 여부와 결과는 공식 공고에서 확인해 주세요"를 안내하며, 다음 날에는 만들어지지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 시작·발표 알림이 일정 ID 기반 사건 키로 한 번만 만들어지고, 날짜가 정정돼도 다시 만들어지지 않으며, 늦은 실행의 시작·마감 알림은 마감 하나만 만들어지는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 시작·발표 알림의 사건 키와 겹침 처리")
    void startAndWinnerAlertsUseScheduleBasedKeysAndOverlapKeepsTheDeadlineAlert() {
        // TODO(심민승, #187): 사건 키 schedule:{일정ID}:START|WINNER와 알림 고유 제약으로 한 건임을 확인합니다(07 문서 "사건 키").
        //   - 같은 날 같은 종류의 여러 일정은 가장 작은 일정 ID 하나로 한 건만 만듭니다.

        // Given: 시작 알림을 이미 보낸 공고의 접수 시작일이 정정돼 같은 일정 ID의 날짜가 바뀝니다. 다른 공고는 늦은 실행에서 시작 알림과 마감 D-1 알림이 모두 대상입니다.

        // When: 알림 워커를 두 번 실행합니다.

        // Then: 첫 공고에는 시작 알림이 다시 만들어지지 않고(날짜 변경은 정정 알림이 알립니다), 둘째 공고에는 마감 알림 한 건만 만들어집니다.
        fail("기능 구현 후 활성화합니다.");
    }

    /** 이미 D-1 알림이 있으면 D-3을 다시 만들지 않고, 같은 실행을 반복해도 알림이 늘지 않는지 확인합니다. */
    @Test
    @Disabled("미구현: #187 D-3·D-1 알림의 중복 방지(제안 규칙)")
    void deadlineAlertsDoNotDuplicateAcrossStagesAndReruns() {
        // TODO(심민승, #187): 사건 키 deadline:{마감일}:D3|D1과 알림 고유 제약으로 한 건임을 확인합니다.
        //   - 07 문서의 "중복 방지(제안)"가 확정되기 전에는 이 기대값을 바꿀 수 있습니다.

        // Given: 마감 D-1이 된 공고에 D-1 알림이 이미 있고 D-3 알림은 만들어지지 않았습니다.

        // When: 알림 워커를 두 번 실행합니다.

        // Then: 회원·공고·마감일 기준으로 알림은 D-1 한 건뿐입니다.
        fail("기능 구현 후 활성화합니다.");
    }
}
