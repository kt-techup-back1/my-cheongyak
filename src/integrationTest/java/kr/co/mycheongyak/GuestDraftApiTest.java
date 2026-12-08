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
 * <p>작성 방법: 구현하는 TODO 번호의 시나리오를 채우고 그 메서드의 {@code @Disabled}만 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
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
        fail("[임시 1] 시나리오를 작성하세요.");
    }

    /** [임시 2·3] GET·PUT → 200, 만료 시각 유지, 생략/null 보존. */
    @Test
    @Disabled("[임시 3] 조회([임시 2])와 교체를 모두 구현한 뒤 작성합니다.")
    void restoresAndReplacesWithoutExtendingExpiry() {
        // TODO(minseung0521, #67): [임시 3] 교체 전후 expiresAt과 answers를 비교한다.
        fail("[임시 3] 시나리오를 작성하세요.");
    }

    /** [임시 2] 쿠키 없음·다른 브라우저·만료는 모두 404 GUEST_DRAFT_NOT_FOUND. */
    @Test
    @Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
    void hidesMissingForeignAndExpiredDrafts() {
        // TODO(minseung0521, #66): [임시 2] 세 경우의 응답이 같은지 확인한다.
        fail("[임시 2] 시나리오를 작성하세요.");
    }

    /** [임시 4] DELETE → 204와 만료 쿠키. 반복·쿠키 없음도 204. */
    @Test
    @Disabled("[임시 4] 기능 구현과 함께 작성합니다.")
    void deletesIdempotently() {
        // TODO(minseung0521, #67): [임시 4] 해당 행만 삭제되는지 확인한다.
        fail("[임시 4] 시나리오를 작성하세요.");
    }

    /** [임시 5] 제한 초과 → 429 RATE_LIMITED와 Retry-After. */
    @Test
    @Disabled("[임시 5] 제한값과 적용 위치를 정한 뒤 작성합니다.")
    void limitsRequestRate() {
        // TODO(minseung0521, #68): [임시 5] 제한값을 합의한 뒤 확인한다.
        fail("[임시 5] 시나리오를 작성하세요.");
    }
}
