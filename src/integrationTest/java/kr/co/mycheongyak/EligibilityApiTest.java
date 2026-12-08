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
 * <p>작성 방법: 구현하는 TODO 번호의 시나리오를 채우고 그 메서드의 {@code @Disabled}만 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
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
        fail("[자격 1] 시나리오를 작성하세요.");
    }

    /** 다른 공고의 공급·주택형은 404 RESOURCE_NOT_FOUND. */
    @Test
    @Disabled("[자격 1] 초안 저장·조회([임시 1·2])와 공고 조회([공고 2]) 병합 뒤 작성합니다.")
    void rejectsSupplyOutsideTheNotice() {
        // TODO(Sara03C, #69): [자격 1] no-store도 함께 확인한다.
        fail("[자격 1] 시나리오를 작성하세요.");
    }

    /** [자격 2] 답변 수정 후 재분석 → 최신 답변, NEEDS_REVIEW, 빈 후보 배열. */
    @Test
    @Disabled("[자격 2] 초안 교체([임시 3])와 공고 조회([공고 2]) 병합 뒤 작성합니다.")
    void returnsNeedsReviewWithLatestAnswers() {
        // TODO(Sara03C, #71): [자격 2] 같은 공고 버전 반복 요청의 결과가 같은지 확인한다.
        fail("[자격 2] 시나리오를 작성하세요.");
    }
}
