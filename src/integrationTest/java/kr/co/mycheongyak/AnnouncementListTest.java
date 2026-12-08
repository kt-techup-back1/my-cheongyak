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
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: HTTP 호출·표본 적재는 {@code FirstIntegrationTest}의 request·setupFixture를 참고합니다.
 * 테스트끼리 DB를 공유하므로 시작할 때 announcement를 CASCADE로 비우고 필요한 표본만 넣습니다.
 * [공고 1]을 구현하면 {@code FirstIntegrationTest}의 목록 501 기대값도 함께 갱신합니다.
 */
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
    @Disabled("[공고 1] 기능 구현과 함께 작성합니다.")
    void filtersByRegionAndExcludesCanceledNotices() {
        // TODO(Dy-990221, #61): [공고 1] 표본을 넣고 지역 필터와 취소 제외를 확인한다.

        // Given: fixtures/munrae.sql(1024, 서울 ACTIVE)과 announcement-detail-variants.sql(1025 서울 취소 확정,
        //   1026 서울 ACTIVE)을 적재하고, GYEONGGI·ACTIVE 가상 공고 1건을 announcement에 직접 넣는다.
        // When: GET /api/v1/announcements?region=SEOUL 과 region 없는 GET /api/v1/announcements를 호출한다.
        // Then:
        //   - 두 요청 모두 200이다.
        //   - 서울 요청의 items id는 1026, 1024뿐이고 totalElements는 2다. 취소 1025와 경기 공고는 없다.
        //   - region이 없으면 경기 공고까지 3건이며 취소 1025는 여전히 없다.
        //   - id는 문자열이고 응답 항목 이름은 OpenAPI AnnouncementSummary와 같다.

        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** Given 같은 날짜·null 날짜, Then 날짜 DESC(null 마지막), ID DESC. */
    @Test
    @Disabled("[공고 1] 기능 구현과 함께 작성합니다.")
    void ordersByNoticeDateThenIdWithNullDatesLast() {
        // TODO(Dy-990221, #61): [공고 1] 응답 items의 ID 순서를 확인한다.

        // Given: ACTIVE 가상 공고를 직접 넣는다. 같은 notice_date 2건(ID가 서로 다름), 더 이른 날짜 1건,
        //   notice_date가 null인 1건. 정렬이 우연히 맞지 않도록 ID 크기와 날짜 순서를 섞는다.
        // When: GET /api/v1/announcements를 호출한다.
        // Then: items의 id 순서가 최신 날짜 → 같은 날짜 안에서는 큰 ID 먼저 → 이른 날짜 → null 날짜(맨 뒤)다.
        //   null 날짜 항목의 noticeDate는 응답에서 null이다.

        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** When 범위를 넘은 page, Then 200 빈 items와 실제 totalElements. */
    @Test
    @Disabled("[공고 1] 기능 구현과 함께 작성합니다.")
    void returnsEmptyPageWithRealTotalBeyondRange() {
        // TODO(Dy-990221, #61): [공고 1] 페이지·총건수와 공급 유형 요약, 공급 없는 공고의 빈 배열을 확인한다.

        // Given: fixtures/munrae.sql과 announcement-detail-variants.sql을 적재한다.
        //   목록 대상은 1024(공급 7종)와 1026(공급 없음) 2건이다.
        // When: GET /api/v1/announcements?page=99&size=20, 기본 값 요청, page=2147483647 요청을 각각 호출한다.
        // Then:
        //   - 범위를 넘은 요청은 200이고 items는 빈 배열, page·size는 요청 값, totalElements는 2다.
        //   - 아주 큰 page도 500이 아니라 같은 모양의 200이다.
        //   - 기본 요청은 page 0, size 20이다. 1024의 supplyTypes는 상세 응답의 7종과 같은 집합이고
        //     1026의 supplyTypes는 null이 아닌 빈 배열이다.

        fail("[공고 1] 시나리오를 작성하세요.");
    }

    /** [공고 2] (1024, 2050, 3101) → 같은 revision의 공고·공급·주택형·일정. */
    @Test
    @Disabled("[공고 2] 기능 구현과 함께 작성합니다.")
    void returnsEligibilitySourceFromOneRevision() {
        // TODO(Dy-990221, #62): [공고 2] requireEligibilitySource의 값과 상세의 announcementRevision을 비교한다.

        // Given: fixtures/munrae.sql을 적재하고 AnnouncementQueryService를 주입받는다.
        // When: requireEligibilitySource에 (1024, 2050, 3101)을 넘기고, GET /api/v1/announcements/1024도 호출한다.
        // Then:
        //   - revision이 상세 응답의 announcementRevision(표본은 1)과 같다.
        //   - noticeDate 2026-11-13, region SEOUL, sourceStatus ACTIVE, housingClassification PRIVATE,
        //     noticeFingerprint fixture:2026000560, supplyId 2050, supplyType GENERAL이다.
        //   - model은 id 3101, 전용면적 84.9409, 세대 수 51, 수량 상태 CONFIRMED다.
        //   - 일정은 공급 2050에 연결된 4103~4106만 있다.
        //   - 원천에 없는 housingAreaCodes는 빈 목록이 아니라 null이다.
        //   - 주택형 ID를 null로 넘길 때의 반환 모양은 자격 담당과 합의한 뒤 확인을 추가한다.

        fail("[공고 2] 시나리오를 작성하세요.");
    }

    /** [공고 2] 다른 공고 소속·연결 없는 주택형은 RESOURCE_NOT_FOUND. */
    @Test
    @Disabled("[공고 2] 기능 구현과 함께 작성합니다.")
    void rejectsSupplyOrModelOfAnotherNotice() {
        // TODO(Dy-990221, #62): [공고 2] 공급·주택형 소속이 틀린 조합을 확인한다.

        // Given: fixtures/munrae.sql과 announcement-detail-variants.sql을 적재한다. 공급 2059와 주택형 3109는 공고 1025 소속이다.
        //   연결 없는 주택형은 1024에 가상 주택형 1건을 넣고 housing_model_supply 행은 만들지 않아 재현한다.
        // When: requireEligibilitySource를 다음 조합으로 각각 호출한다.
        //   (1024, 2059, null), (1024, 9999, null), (1024, 2050, 3109), (1024, 2050, 연결 없는 주택형 ID).
        // Then: 모두 ApiException이며 status 404, error의 code는 RESOURCE_NOT_FOUND다.
        //   실패하면 공급과 주택형의 공고 소속 조건, 수량 연결 확인을 본다.

        fail("[공고 2] 시나리오를 작성하세요.");
    }
}
