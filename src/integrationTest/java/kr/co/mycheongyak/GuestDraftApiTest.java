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
 * 비회원 초안 API 4개의 HTTP 인수 테스트(담당: 심민승). 구현하면 FirstIntegrationTest의 501 기대값도 함께 갱신합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: HTTP 호출은 {@code FirstIntegrationTest}의 request·verifyError를 참고합니다.
 * 쓰기 요청에는 Origin 헤더(위 설정의 http://localhost:8080)를 넣고, 응답 Set-Cookie의 이름=값 부분을
 * 다음 요청의 Cookie 헤더로 보냅니다. 시작할 때 guest_draft를 비웁니다. 답변은 가상 값만 씁니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class GuestDraftApiTest {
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

    /** POST → 201 + 쿠키, 같은 쿠키로 다시 POST → 409 GUEST_DRAFT_EXISTS. */
    @Test
    @Disabled("[임시 1] 기능 구현과 함께 작성합니다.")
    void createsDraftOnceAndIssuesCookie() {
        // TODO(minseung0521, #66): [임시 1] 상태·Set-Cookie 속성·no-store를 확인한다.

        // Given: guest_draft가 비어 있고, 본문은 OpenAPI FirstGuestAnswers 예시 같은 가상 답변이다.
        // When: Origin을 넣어 POST /api/v1/guest/draft를 호출하고, 받은 쿠키를 붙여 한 번 더 POST한다.
        // Then:
        //   - 첫 응답 201. 본문은 answers와 expiresAt이며 토큰이 없다.
        //   - Set-Cookie 이름은 mycheongyak_draft이고 HttpOnly, SameSite=Lax, Path=/api/v1, Domain 없음(host-only),
        //     Max-Age는 7일 이하다. local http에서의 Secure 처리는 리뷰어와 합의한 값을 확인한다.
        //   - 두 번째 응답 409 GUEST_DRAFT_EXISTS.
        //   - 두 응답 모두 Cache-Control no-store이고 guest_draft는 1행이다.

        fail("[임시 1] 시나리오를 작성하세요.");
    }

    /** [임시 2·3] GET·PUT → 200, 만료 시각 유지, 생략/null 보존. */
    @Test
    @Disabled("[임시 3] 조회([임시 2])와 교체를 모두 구현한 뒤 작성합니다.")
    void restoresAndReplacesWithoutExtendingExpiry() {
        // TODO(minseung0521, #67): [임시 3] 교체 전후 expiresAt과 answers를 비교한다.

        // Given: 일부 값은 null(예: overseasStayExceeded), 일부 키는 생략(예: subscriptionAccount)한 답변으로 초안을 만들고
        //   쿠키와 expiresAt을 기억한다.
        // When: GET → 다른 답변으로 PUT(Origin·쿠키) → 다시 GET 순으로 호출한다.
        // Then:
        //   - 모두 200이고 no-store다.
        //   - expiresAt은 생성 응답과 계속 같다.
        //   - answers는 보낸 JSON 그대로다. null은 null로 남고 생략한 키는 응답에도 없다.
        //   - PUT 뒤에는 이전 답변이 남지 않고 전체가 바뀐다. PUT 응답은 쿠키를 다시 발급하지 않는다.

        fail("[임시 3] 시나리오를 작성하세요.");
    }

    /** [임시 2] 쿠키 없음·다른 브라우저·만료는 모두 404 GUEST_DRAFT_NOT_FOUND. */
    @Test
    @Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
    void hidesMissingForeignAndExpiredDrafts() {
        // TODO(minseung0521, #66): [임시 2] 세 경우의 응답이 같은지 확인한다.

        // Given: 초안 하나를 만든다. 만료는 그 행의 created_at을 지금-169시간, expires_at을 지금-1시간으로 함께
        //   UPDATE해 재현한다(DB CHECK가 두 값의 차이를 168시간으로 강제). 서버가 발급한 적 없는 쿠키 값도 준비한다.
        // When: GET을 쿠키 없음, 발급한 적 없는 쿠키, 만료된 쿠키로 각각 호출한다. PUT도 같은 세 경우를 확인한다.
        // Then: 모두 404 GUEST_DRAFT_NOT_FOUND이고 본문이 서로 같으며 no-store다.
        //   두 초안을 만든 경우 각 쿠키로는 자기 답변만 보인다.

        fail("[임시 2] 시나리오를 작성하세요.");
    }

    /** [임시 4] DELETE → 204와 만료 쿠키. 반복·쿠키 없음도 204. */
    @Test
    @Disabled("[임시 4] 기능 구현과 함께 작성합니다.")
    void deletesIdempotently() {
        // TODO(minseung0521, #67): [임시 4] 해당 행만 삭제되는지 확인한다.

        // Given: 서로 다른 초안 A, B를 만들어 두 쿠키를 보관한다.
        // When: Origin을 넣어 DELETE를 A 쿠키로 두 번, 쿠키 없이 한 번 호출한다.
        // Then:
        //   - 세 번 모두 204이고 no-store다.
        //   - Set-Cookie는 같은 이름·Path의 만료 쿠키다.
        //   - guest_draft에는 B의 1행만 남는다. A 쿠키의 GET은 404, B 쿠키의 GET은 200이다.

        fail("[임시 4] 시나리오를 작성하세요.");
    }

    /** [임시 5] 제한 초과 → 429 RATE_LIMITED와 Retry-After. */
    @Test
    @Disabled("[임시 5] 제한값과 적용 위치를 정한 뒤 작성합니다.")
    void limitsRequestRate() {
        // TODO(minseung0521, #68): [임시 5] 제한값을 합의한 뒤 확인한다.

        // Given: 제한값(횟수·시간 창)과 적용 위치는 아직 정해지지 않았다(03 보안 요구사항 2절).
        //   공통 담당과 먼저 합의해 이슈 #68에 남기고, 테스트에서는 합의한 값을 설정으로 작게 낮춰 쓴다.
        // When: 같은 호출자로 제한 대상 요청(저장·복원·분석)을 한도보다 한 번 더 보낸다.
        // Then: 마지막 응답이 429 RATE_LIMITED이고 Retry-After는 1 이상의 정수(초), Cache-Control은 no-store다.
        //   한도 안의 요청은 429가 아니어야 한다.

        fail("[임시 5] 시나리오를 작성하세요.");
    }
}
