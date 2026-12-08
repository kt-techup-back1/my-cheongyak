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
 * 초안 저장 내용의 DB 인수 테스트(담당: 심민승). 새 매핑 자체의 저장 확인은 SkeletonPersistenceMappingTest가 합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 *
 * <p>공통 준비: GuestDraftService·GuestAnswersValidator·JdbcTemplate을 주입받고, 시작할 때 guest_draft를 비웁니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class GuestDraftPersistenceTest {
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

    /** 저장 행에 토큰 원문이 없고 token_hash만 있다. */
    @Test
    @Disabled("[임시 1] 기능 구현과 함께 작성합니다.")
    void storesOnlyTheTokenHash() {
        // TODO(minseung0521, #66): [임시 1] 생성 후 DB 행을 직접 읽어 확인한다.

        // Given: guest_draft가 비어 있고, 가상 답변을 GuestAnswersValidator로 검증해 만든다.
        // When: GuestDraftService.create를 현재 토큰 null로 호출하고 반환된 token을 기억한다.
        // Then: JdbcTemplate으로 행을 직접 읽는다.
        //   - token_hash가 token과 다르고, 어떤 컬럼에도 token 원문이 들어 있지 않다.
        //   - answers가 보낸 답변과 같고, expires_at은 created_at + 168시간이다.
        //   해시 알고리즘 자체는 문서가 정하지 않았으므로 특정 알고리즘 값과 비교하지 않는다.

        fail("[임시 1] 시나리오를 작성하세요.");
    }

    /** 앱 재시작 뒤에도 같은 만료 시각으로 복원된다. */
    @Test
    @Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
    void keepsDraftAcrossRestartUntilAbsoluteExpiry() {
        // TODO(minseung0521, #66): [임시 2] 저장 후 새 컨텍스트 또는 새 서비스에서 읽어 확인한다.

        // Given: create로 초안을 저장하고 token과 DB에서 읽은 expires_at을 기억한다.
        // When: 메모리 상태를 이어받지 않도록 GuestDraftService를 새로 만들어(Repository는 주입받은 것) get을 호출한다.
        //   시계는 Clock.fixed로 expires_at 1초 전과 정각을 각각 넣는다.
        // Then:
        //   - 1초 전: answers와 expiresAt이 저장 값과 같다. DB는 마이크로초까지 저장하므로 DB에서 읽은 시각과 비교한다.
        //   - 정각: ApiException 404 GUEST_DRAFT_NOT_FOUND.

        fail("[임시 2] 시나리오를 작성하세요.");
    }
}
