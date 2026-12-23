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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 초안이 DB에 어떻게 저장되는지 확인하는 테스트입니다(담당: 심민승). JPA 매핑 자체는 {@code SkeletonPersistenceMappingTest}가 확인합니다.
 * <p>GuestDraftService·GuestAnswersValidator·JdbcTemplate을 주입받고, 시작할 때 guest_draft를 비웁니다.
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

    @Autowired
    GuestDraftService drafts;

    @Autowired
    GuestAnswersValidator validator;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Test
    void importLocksDraftUntilCallerFinishesAndDeletionRollsBackWithCaller() {
        var input = JsonMapper.builder().build().readTree("{}");
        var created = drafts.create(validator.validate(input), null);
        var concurrent = new TransactionTemplate(transaction.getTransactionManager());
        concurrent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        assertThrows(IllegalTransactionStateException.class,
                () -> drafts.requireActiveAnswersForImport(created.token()));
        assertThrows(IllegalTransactionStateException.class,
                () -> drafts.deleteImportedDraft(created.token()));

        transaction.executeWithoutResult(status -> {
            assertThat(drafts.requireActiveAnswersForImport(created.token()).json()).isEqualTo(input);
            var timeout = assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> concurrent.executeWithoutResult(other -> {
                        jdbc.execute("SET LOCAL lock_timeout = '250ms'");
                        jdbc.update("UPDATE guest_draft SET answers = '{}'::jsonb WHERE expires_at = ?",
                                created.draft().expiresAt());
                    }));
            assertThat(timeout.getMostSpecificCause()).isInstanceOf(java.sql.SQLException.class);
            assertThat(((java.sql.SQLException) timeout.getMostSpecificCause()).getSQLState()).isEqualTo("55P03");
            drafts.deleteImportedDraft(created.token());
            status.setRollbackOnly();
        });
        assertThat(drafts.get(created.token()).answers().json()).isEqualTo(input);

        transaction.executeWithoutResult(status -> {
            drafts.requireActiveAnswersForImport(created.token());
            drafts.deleteImportedDraft(created.token());
        });
        assertThat(assertThrows(ApiException.class, () -> transaction.executeWithoutResult(
                status -> drafts.requireActiveAnswersForImport(created.token()))).status()).isEqualTo(404);
        assertThat(assertThrows(ApiException.class, () -> transaction.executeWithoutResult(
                status -> drafts.deleteImportedDraft(created.token()))).status()).isEqualTo(409);
    }

    /** DB에는 쿠키 토큰 원문이 아닌 해시만 저장되는지 확인합니다. DB가 유출돼도 남의 초안을 열 수 없어야 합니다. */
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

    @Autowired
    GuestDraftRepository repository;

    /** 서버를 다시 켜도 초안이 같은 만료 시각으로 남고, 만료 뒤에는 404인지 확인합니다. */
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

    /** 같은 토큰 해시가 두 행으로 저장되지 않는지 확인합니다. */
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
