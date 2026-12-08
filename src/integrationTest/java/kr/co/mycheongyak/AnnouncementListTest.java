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
 * 공고 목록과 자격 분석용 공고 조회의 인수 테스트(담당: 김동윤). 격리 PostgreSQL에 표본을 넣고 확인합니다.
 * 근거: docs/TEAM_PREPARATION.md "공고 목록", OpenAPI listAnnouncements.
 *
 * <p>작성 방법: 시나리오를 채운 뒤 {@code @Disabled}를 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
 */
@Disabled("[공고 1] 기능 구현과 함께 작성합니다.")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementListTest {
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

    /** Given 서울·경기·취소 공고, When region=SEOUL, Then 취소를 뺀 서울 공고만. */
    @Test
    void filtersByRegionAndExcludesCanceledNotices() {
        // TODO: [공고 1] 표본을 넣고 지역 필터와 취소 제외를 확인한다.
        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** Given 같은 날짜·null 날짜, Then 날짜 DESC(null 마지막), ID DESC. */
    @Test
    void ordersByNoticeDateThenIdWithNullDatesLast() {
        // TODO: [공고 1] 응답 items의 ID 순서를 확인한다.
        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** When 범위를 넘은 page, Then 200 빈 items와 실제 totalElements. */
    @Test
    void returnsEmptyPageWithRealTotalBeyondRange() {
        // TODO: [공고 1] 페이지·총건수와 공급 유형 요약, 공급 없는 공고의 빈 배열을 확인한다.
        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** [공고 2] (1024, 2050, 3101) → 같은 revision의 공고·공급·주택형·일정. */
    @Test
    void returnsEligibilitySourceFromOneRevision() {
        // TODO: [공고 1] requireEligibilitySource의 값과 상세의 announcementRevision을 비교한다.
        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** [공고 2] 다른 공고 소속·연결 없는 주택형은 RESOURCE_NOT_FOUND. */
    @Test
    void rejectsSupplyOrModelOfAnotherNotice() {
        // TODO: [공고 1] 공급·주택형 소속이 틀린 조합을 확인한다.
        fail("[공고 1] 시나리오를 작성하세요.");
    }
}
