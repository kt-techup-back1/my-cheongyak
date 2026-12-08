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
 * 자격 분석 API의 HTTP 인수 테스트(담당: 박상민). 초안·공고 조회 구현 뒤 실제 연결로 확인합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: {@code FirstIntegrationTest}처럼 fixtures/munrae.sql과 announcement-detail-variants.sql을 적재합니다.
 * 초안은 POST /api/v1/guest/draft로 만들고 응답 Set-Cookie의 이름=값 부분을 Cookie 헤더로 보냅니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class EligibilityApiTest {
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

    /** Origin 통과 후 쿠키가 없거나 만료면 404 GUEST_DRAFT_NOT_FOUND. */
    @Test
    @Disabled("[자격 1] 초안 조회([임시 2]) 병합 뒤 작성합니다.")
    void requiresActiveDraftBeforeReadingTheNotice() {
        // TODO(Sara03C, #69): [자격 1] 초안 확인이 공고 조회보다 먼저인지 확인한다.

        // Given: 표본을 적재한다. 만료 쿠키는 초안을 만든 뒤 created_at을 지금-169시간, expires_at을 지금-1시간으로
        //   함께 UPDATE해 재현한다.
        // When: Origin을 넣어 POST /api/v1/announcements/1024/supplies/2050/eligibility를 쿠키 없이, 만료 쿠키로 호출한다.
        //   순서를 확인하려면 없는 공고 ID(예: 999999) 경로도 쿠키 없이 호출한다.
        // Then: 모두 404 GUEST_DRAFT_NOT_FOUND이고 no-store다. 없는 공고 경로에서 RESOURCE_NOT_FOUND가 나오면
        //   초안보다 공고를 먼저 조회한 것이다.
        //   이 테스트를 켜는 PR에서 FirstIntegrationTest의 자격 분석 501 테스트를 삭제한다.

        fail("[자격 1] 시나리오를 작성하세요.");
    }

    /** 다른 공고의 공급·주택형은 404 RESOURCE_NOT_FOUND. */
    @Test
    @Disabled("[자격 1] 초안 저장·조회([임시 1·2])와 공고 조회([공고 2]) 병합 뒤 작성합니다.")
    void rejectsSupplyOutsideTheNotice() {
        // TODO(Sara03C, #69): [자격 1] no-store도 함께 확인한다.

        // Given: 표본 2개를 적재하고 s03 seoulAtBoundary의 answers로 초안을 만든다.
        // When: 쿠키와 Origin을 넣어 아래를 각각 POST한다.
        //   - /api/v1/announcements/1024/supplies/2059/eligibility (2059는 공고 1025의 공급)
        //   - /api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3109 (3109는 공고 1025의 주택형)
        // Then: 둘 다 404 RESOURCE_NOT_FOUND, 본문은 code와 message뿐이며 Cache-Control은 no-store다.

        fail("[자격 1] 시나리오를 작성하세요.");
    }

    /** [자격 2] 답변 수정 후 재분석 → 최신 답변, NEEDS_REVIEW, 빈 후보 배열. */
    @Test
    @Disabled("[자격 2] 초안 교체([임시 3])와 공고 조회([공고 2]) 병합 뒤 작성합니다.")
    void returnsNeedsReviewWithLatestAnswers() {
        // TODO(Sara03C, #71): [자격 2] 같은 공고 버전 반복 요청의 결과가 같은지 확인한다.

        // Given: 표본을 적재하고 s03 seoulAtBoundary(예치금 3,000,000원)의 answers로 초안을 만든다.
        // When: POST /api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3101 을 호출한다.
        //   PUT으로 depositOneWonShort(2,999,999원)로 바꾼 뒤 같은 분석을 두 번 호출한다.
        // Then:
        //   - 200, status NEEDS_REVIEW, rankGroup UNKNOWN, score null, receiptRouteScheduleIds 빈 배열, no-store.
        //   - SUBSCRIPTION_ACCOUNT_AMOUNT 조건이 MET에서 NOT_MET으로 바뀐다(최신 답변 사용).
        //   - announcementRevision이 상세 응답의 값과 같다.
        //   - 수정 후 두 번의 응답 본문이 서로 같다.

        fail("[자격 2] 시나리오를 작성하세요.");
    }
}
