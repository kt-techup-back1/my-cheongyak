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
 * <p>작성 방법: 구현하는 TODO 번호의 시나리오를 채우고 그 메서드의 {@code @Disabled}만 제거합니다. 남겨 둔 {@code fail}은 빈 테스트가 통과하지 않게 합니다.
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
        fail("[임시 1] 시나리오를 작성하세요.");
    }

    /** 앱 재시작 뒤에도 같은 만료 시각으로 복원된다. */
    @Test
    @Disabled("[임시 2] 기능 구현과 함께 작성합니다.")
    void keepsDraftAcrossRestartUntilAbsoluteExpiry() {
        // TODO(minseung0521, #66): [임시 2] 저장 후 새 컨텍스트 또는 새 서비스에서 읽어 확인한다.
        fail("[임시 2] 시나리오를 작성하세요.");
    }
}
