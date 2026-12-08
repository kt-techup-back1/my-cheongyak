package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.fail;

/**
 * 수집·재수집 상태 전이의 인수 테스트(담당: 강영훈). 외부 API는 대역을 쓰고 {@code fixtures/s06.json}을 단계대로 적용합니다.
 * 기대값의 계약 일치는 {@code GuidedFixtureContractTest}가 검사하며 그 검사는 지우지 않습니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: {@code AnnouncementImportService.apply}에 넘길 AnnouncementBatch를 테스트에서 직접 만듭니다.
 * 빈 DB에서 최초 수집하면 ID가 새로 생기므로 s06의 1024·4103 대신 최초 수집에서 생긴 ID를 기억해 비교합니다.
 * 테스트끼리 DB를 공유하므로 시작할 때 announcement와 announcement_import_batch를 비웁니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementSyncTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> "http://localhost:8080");
    }

    /** S06 initial → repeat: ID·revision 유지, lastSeenAt만 갱신. */
    @Test
    @Disabled("[수집 2] 기능 구현과 함께 작성합니다.")
    void repeatedImportKeepsIdsAndRevision() {
        // TODO(kyhdudgns113, #64): [수집 2] 문래 표본을 두 번 적용해 중복이 없고 하위 ID가 같은지 확인한다.

        // Given: 문래 원천 키(2026000560, 2026000560)의 Notice 1건을 담은 COMPLETE 배치를 만든다.
        //   값은 fixtures/munrae.sql을 참고하고 주택형 01(084.9409A)과 일정 PRIORITY_1_RECEIPT:LOCAL(2026-11-24)을 넣는다.
        //   두 번째 배치는 내용이 같고 observedAt만 더 늦다. s06의 initial → repeat에 해당한다.
        // When: apply를 두 번 차례로 호출한다.
        // Then:
        //   - 첫 SyncResult는 inserted 1, 두 번째는 unchanged 1이고 inserted·revised는 0이다. missing·canceled는 0이다.
        //   - announcement·housing_model·announcement_supply·announcement_schedule의 행 수와 ID가 두 번째에도 그대로다.
        //   - revision은 1, source_status는 ACTIVE, updated_at은 그대로이고 last_seen_at만 두 번째 observedAt으로 바뀐다.
        //   - announcement_import_batch에는 실행마다 1행씩 남는다.

        fail("[수집 2] 시나리오를 작성하세요.");
    }

    /** S06 partialFailure·duplicatePages·outsideScope: 상태 유지. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void incompleteEvidenceKeepsExistingState() {
        // TODO(kyhdudgns113, #65): [수집 3] 부분 실패·중복 페이지·범위 밖 입력을 적용한다.

        // Given: 위 테스트의 initial 배치를 적용해 둔다. 이어서 적용할 배치는 모두 공고 목록에서 문래 공고를 뺀다.
        //   (넣어 두면 누락 처리가 잘못돼도 통과한다.)
        //   - partialFailure: outcome PARTIAL(또는 FAILED), 실패한 페이지(succeeded=false)를 증거에 둔다.
        //   - duplicatePages: outcome PARTIAL, receivedRows가 distinctKeys보다 크다.
        //   - outsideScope: outcome COMPLETE이지만 Scope의 기간이 공고일 2026-11-13을 포함하지 않는다.
        // When: 배치마다 apply를 호출한다.
        // Then: 매번 source_status ACTIVE, revision 1, 일정 startsOn 2026-11-24, last_seen_at 그대로이고 missing은 0이다.
        //   행이 삭제되지 않는다. 실패하면 markMissing의 outcome·조회 범위 조건을 본다.

        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /** S06 completeMissing → reappears → dateCorrection. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void completeImportMarksMissingAndRestoresOnReappearance() {
        // TODO(kyhdudgns113, #65): [수집 3] 상태·revision과 날짜 정정 후 같은 일정 ID를 확인한다.

        // Given: initial 배치를 적용하고 공고 ID와 1순위 해당지역 일정 ID를 기억한다.
        // When: 아래 배치를 차례로 apply한다. Scope는 initial과 같게 둔다.
        //   - completeMissing: COMPLETE인데 문래 공고가 없다.
        //   - reappears: initial과 같은 내용의 문래 공고가 다시 온다.
        //   - dateCorrection: 같은 일정 키의 날짜를 2026-11-25로 바꾼다. 종료일도 시작일 이상이어야 한다(DB CHECK).
        // Then:
        //   - completeMissing: MISSING_UNCONFIRMED, revision 2, missing 1, notice_fingerprint는 그대로다.
        //   - reappears: ACTIVE, revision 3.
        //   - dateCorrection: ACTIVE, revision 4, startsOn 2026-11-25이고 일정 ID는 처음과 같다.
        //   - 세 단계 모두 공고 ID가 같다.

        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /** S06 partialCancellation·officialCancellation·재등장. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void onlyReviewedEntireCancellationChangesNoticeState() {
        // TODO(kyhdudgns113, #65): [수집 3] 부분 취소는 유지, 전체 취소는 CANCELED_CONFIRMED와 근거 저장, 재등장 후에도 유지를 확인한다.

        // Given: s06의 initial → completeMissing → reappears → dateCorrection을 적용해 revision 4를 만든다.
        //   취소 근거는 fixtures/s06.json의 cancellationEvidence 값으로 Cancellation을 만든다.
        // When: 아래 배치를 차례로 apply한다. 공고 내용은 dateCorrection과 같게 둔다(다르면 revision이 따로 오른다).
        //   - partialCancellation: entireNotice=false 근거.
        //   - officialCancellation: entireNotice=true 근거.
        //   - reappearsAfterCancellation: 취소 근거 없이 같은 공고만 다시 보낸다.
        // Then:
        //   - 부분 취소: ACTIVE, revision 4, canceled 0.
        //   - 전체 취소: CANCELED_CONFIRMED, revision 5, canceled 1. cancellation_evidence에 원천 키·officialUrl·
        //     publishedOn·verifiedAt·entireNotice가 저장된다.
        //   - 재등장: CANCELED_CONFIRMED, revision 5 그대로다.
        //   - 상세 API의 cancellationNoticeUrl이 전체 취소의 officialUrl이다.
        //     목록 제외는 [공고 1], 분석 NOTICE_CANCELED는 [자격 2] 테스트에서 확인한다.

        fail("[수집 3] 시나리오를 작성하세요.");
    }
}
