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
 * <p>작성 방법: 구현하는 TODO 번호의 시나리오를 채우고 그 메서드의 {@code @Disabled}만 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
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
        fail("[수집 2] 시나리오를 작성하세요.");
    }

    /** S06 partialFailure·duplicatePages·outsideScope: 상태 유지. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void incompleteEvidenceKeepsExistingState() {
        // TODO(kyhdudgns113, #65): [수집 3] 부분 실패·중복 페이지·범위 밖 입력을 적용한다.
        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /** S06 completeMissing → reappears → dateCorrection. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void completeImportMarksMissingAndRestoresOnReappearance() {
        // TODO(kyhdudgns113, #65): [수집 3] 상태·revision과 날짜 정정 후 같은 일정 ID를 확인한다.
        fail("[수집 3] 시나리오를 작성하세요.");
    }

    /** S06 partialCancellation·officialCancellation·재등장. */
    @Test
    @Disabled("[수집 3] 기능 구현과 함께 작성합니다.")
    void onlyReviewedEntireCancellationChangesNoticeState() {
        // TODO(kyhdudgns113, #65): [수집 3] 부분 취소는 유지, 전체 취소는 CANCELED_CONFIRMED와 근거 저장, 재등장 후에도 유지를 확인한다.
        fail("[수집 3] 시나리오를 작성하세요.");
    }
}
