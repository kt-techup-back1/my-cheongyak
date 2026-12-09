package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertThrows;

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

    /**
     * 저장 행에 토큰 원문이 없고 token_hash만 있다.
     */
    @Autowired
    GuestDraftService drafts;

    @Autowired
    GuestAnswersValidator validator;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void storesOnlyTheTokenHash() {
        jdbc.update("DELETE FROM guest_draft");

        var json = JsonMapper.builder().build();
        var input = json.readTree("{\"birthDate\":null}");
        var created = drafts.create(validator.validate(input), null);

        String hash = jdbc.queryForObject("SELECT token_hash FROM guest_draft", String.class);
        String row = jdbc.queryForObject("SELECT row_to_json(guest_draft)::text FROM guest_draft", String.class);
        String savedAnswers = jdbc.queryForObject("SELECT answers::text FROM guest_draft", String.class);
        Boolean expiresIn168Hours = jdbc.queryForObject(
                "SELECT expires_at = created_at + interval '168 hours' FROM guest_draft",
                Boolean.class
        );

        assertThat(hash).isNotBlank();
        assertThat(hash.equals(created.token())).isFalse();
        assertThat(row.contains(created.token())).isFalse();
        assertThat(json.readTree(savedAnswers)).isEqualTo(input);
        assertThat(expiresIn168Hours).isTrue();
    }

    /**
     * 앱 재시작 뒤에도 같은 만료 시각으로 복원된다.
     */
    @Autowired
    GuestDraftRepository repository;

    @Test
    void keepsDraftAcrossRestartUntilAbsoluteExpiry() {
        jdbc.update("DELETE FROM guest_draft");

        var json = JsonMapper.builder().build();
        var input = json.readTree("{\"birthDate\":null}");
        var created = drafts.create(validator.validate(input), null);
        OffsetDateTime storedExpiry = jdbc.queryForObject(
                "SELECT expires_at FROM guest_draft", OffsetDateTime.class
        );

        Clock beforeExpiry = Clock.fixed(storedExpiry.minusSeconds(1).toInstant(), ZoneOffset.UTC);
        var freshService = new GuestDraftService(repository, beforeExpiry);
        var restored = freshService.get(created.token());

        assertThat(restored.answers().json()).isEqualTo(input);
        assertThat(restored.expiresAt()).isEqualTo(storedExpiry);

        Clock atExpiry = Clock.fixed(storedExpiry.toInstant(), ZoneOffset.UTC);
        var expiredService = new GuestDraftService(repository, atExpiry);
        var error = assertThrows(ApiException.class, () -> expiredService.get(created.token()));

        assertThat(error.status()).isEqualTo(404);
        assertThat(error.error().code()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void doesNotInsertDuplicateTokenHash() {
        jdbc.update("DELETE FROM guest_draft");
        OffsetDateTime createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z");
        OffsetDateTime expiresAt = createdAt.plusHours(168);

        int first = repository.insertIfTokenHashAvailable(
                "duplicate-test-hash", "{}", createdAt, expiresAt
        );
        int second = repository.insertIfTokenHashAvailable(
                "duplicate-test-hash", "{}", createdAt, expiresAt
        );

        assertThat(first).isEqualTo(1);
        assertThat(second).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM guest_draft", Long.class))
                .isEqualTo(1L);
    }
}
