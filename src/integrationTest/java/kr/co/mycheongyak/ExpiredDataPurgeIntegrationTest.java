package kr.co.mycheongyak;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.ExpiredCredentialService;
import kr.co.mycheongyak.member.account.application.KakaoLinkStore;
import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransactionRepository;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeToken.Purpose;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeTokenRepository;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 만료 데이터 파기가 만료·사용이 끝난 행만 지우고, 진행 중인 이관·로그인과 부딪히지 않는지 실제 PostgreSQL로 확인합니다(#226). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
// 이 클래스만 쓰는 컨텍스트라 캐시에 남기지 않고 끝나면 닫습니다(통합 테스트 메모리 절약).
@DirtiesContext
class ExpiredDataPurgeIntegrationTest {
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

    @Autowired GuestDraftService drafts;
    @Autowired GuestAnswersValidator validator;
    @Autowired ExpiredCredentialService credentials;
    @Autowired MemberOneTimeTokenRepository tokens;
    @Autowired KakaoLoginTransactionRepository kakao;
    @Autowired KakaoLinkStore kakaoLinks;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaction;

    @BeforeEach
    void clear() {
        jdbc.update("delete from guest_draft");
        jdbc.update("delete from kakao_login_transaction");
        jdbc.update("delete from member");
    }

    /** now()는 트랜잭션 동안 고정되므로, 같은 트랜잭션에서 만료 정각과 1마이크로초 뒤를 정확히 비교할 수 있습니다. */
    @Test
    void deletesDraftsFromTheExactExpiryAndKeepsTheRest() {
        transaction.executeWithoutResult(status -> {
            insertDraft("past", "- interval '1 microsecond'");
            insertDraft("exact", "");
            insertDraft("live", "+ interval '1 microsecond'");

            assertThat(drafts.purgeExpired()).isEqualTo(2);
            assertThat(jdbc.queryForList("select token_hash from guest_draft", String.class)).containsExactly("live");
            assertThat(drafts.purgeExpired()).isZero();
        });
    }

    @Test
    void deletesExpiredOrUsedTokensAndKeepsUsableOnes() {
        transaction.executeWithoutResult(status -> {
            long expired = member();
            long used = member();
            long live = member();
            insertToken(expired, Purpose.PASSWORD_RESET, "", false);
            insertToken(used, Purpose.EMAIL_VERIFICATION, "+ interval '1 hour'", true);
            insertToken(live, Purpose.PASSWORD_RESET, "+ interval '1 microsecond'", false);

            assertThat(credentials.purgeOneTimeTokens()).isEqualTo(2);
            assertThat(jdbc.queryForList("select member_id from member_one_time_token", Long.class))
                    .containsExactly(live);
            assertThat(credentials.purgeOneTimeTokens()).isZero();
            assertThat(jdbc.queryForObject("select count(*) from member", Long.class)).isEqualTo(3);
        });
    }

    /** 콜백을 소비했어도 처리·계정 연결이 끝나지 않은 거래는 만료 전까지 남아야 합니다. */
    @Test
    void deletesExpiredOrFinishedKakaoTransactionsAndKeepsOnesInProgress() {
        transaction.executeWithoutResult(status -> {
            long member = member();
            insertKakao("PENDING", "", false, member);
            insertKakao("PENDING", "- interval '1 microsecond'", true, member);
            insertKakao("LINK_PENDING", "", true, member);
            insertKakao("COMPLETED", "+ interval '1 hour'", true, member);
            insertKakao("FAILED", "+ interval '1 hour'", true, member);
            long waiting = insertKakao("PENDING", "+ interval '1 microsecond'", false, member);
            long processing = insertKakao("PENDING", "+ interval '1 microsecond'", true, member);
            long linking = insertKakao("LINK_PENDING", "+ interval '1 microsecond'", true, member);

            assertThat(credentials.purgeKakaoTransactions()).isEqualTo(5);
            assertThat(jdbc.queryForList("select id from kakao_login_transaction order by id", Long.class))
                    .containsExactly(waiting, processing, linking);
            assertThat(credentials.purgeKakaoTransactions()).isZero();
        });
    }

    /** 만료 직전에 시작한 이관은 도중에 만료돼도 끝까지 진행되고, 파기는 기다리지 않습니다. */
    @Test
    void purgeSkipsADraftThatIsBeingImported() throws Exception {
        var created = drafts.create(validator.validate(JsonMapper.builder().build().readTree("{}")), null);
        expireDraftsIn("3 seconds");

        transaction.executeWithoutResult(status -> {
            drafts.requireActiveAnswersForImport(created.token());
            jdbc.execute("select pg_sleep(3.1)");
            assertThat(inOtherTransaction(drafts::purgeExpired)).isZero();
            drafts.deleteImportedDraft(created.token());
            status.setRollbackOnly();
        });

        assertThat(count("guest_draft")).isEqualTo(1);
        assertThat(drafts.purgeExpired()).isEqualTo(1);
        assertThatThrownBy(() -> transaction.executeWithoutResult(
                status -> drafts.requireActiveAnswersForImport(created.token())))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(404));
    }

    /** 만료된 토큰을 지우는 중에 재발송해도 새 토큰은 저장되고 사용할 수 있어야 합니다. */
    @Test
    void tokenReissuedDuringPurgeSurvives() throws Exception {
        long member = member();
        insertToken(member, Purpose.PASSWORD_RESET, "", false);
        byte[] hash = random();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var reissue = transaction.execute(status -> {
                assertThat(credentials.purgeOneTimeTokens()).isEqualTo(1);
                var pending = pool.submit(() -> transaction.execute(other -> replaceToken(member, hash)));
                awaitBlockedSession();
                return pending;
            });
            assertThat(reissue.get(8, TimeUnit.SECONDS)).isPositive();
        }

        assertThat(credentials.purgeOneTimeTokens()).isZero();
        assertThat(consume(hash)).contains(member);
    }

    /** 재발송이 만료된 행을 먼저 잡고 있으면 파기가 건너뛰고, 새 토큰을 지우지 않습니다. */
    @Test
    void purgeSkipsATokenThatIsBeingReissued() {
        long member = member();
        insertToken(member, Purpose.PASSWORD_RESET, "", false);
        byte[] hash = random();

        transaction.executeWithoutResult(status -> {
            replaceToken(member, hash);
            assertThat(inOtherTransaction(credentials::purgeOneTimeTokens)).isZero();
        });

        assertThat(credentials.purgeOneTimeTokens()).isZero();
        assertThat(consume(hash)).contains(member);
    }

    /** 지운 뒤에도 쓴 토큰은 다시 쓸 수 없고, 새 토큰은 발급할 수 있어야 합니다. */
    @Test
    void usedTokenStaysUnusableAfterPurge() {
        long member = member();
        byte[] used = random();
        transaction.executeWithoutResult(status -> {
            replaceToken(member, used);
            assertThat(tokens.consume(Purpose.PASSWORD_RESET, used)).contains(member);
        });

        assertThat(credentials.purgeOneTimeTokens()).isEqualTo(1);

        assertThat(tokens.findMemberId(Purpose.PASSWORD_RESET, used)).isEmpty();
        assertThat(consume(used)).isEmpty();
        byte[] next = random();
        transaction.executeWithoutResult(status -> replaceToken(member, next));
        assertThat(consume(next)).contains(member);
    }

    /** 카카오 계정 연결이 거래를 잠근 동안 만료돼도 연결은 끝까지 진행되고, 끝난 거래는 다음 파기에서 지웁니다. */
    @Test
    void purgeSkipsAKakaoLinkInProgress() {
        long member = member();
        byte[] binding = random();
        long id = insertKakao("LINK_PENDING", "+ interval '3 seconds'", true, member, binding);

        transaction.executeWithoutResult(status -> {
            assertThat(kakaoLinks.complete(member, binding)).isEqualTo(KakaoLinkStore.Result.LINKED);
            jdbc.execute("select pg_sleep(3.1)");
            assertThat(inOtherTransaction(credentials::purgeKakaoTransactions)).isZero();
        });

        assertThat(jdbc.queryForObject("select status from kakao_login_transaction where id = ?", String.class, id))
                .isEqualTo("COMPLETED");
        assertThat(credentials.purgeKakaoTransactions()).isEqualTo(1);
        assertThat(count("member_external_account")).isEqualTo(1);
    }

    /** 별도 연결에서 실행합니다. 잠긴 행을 기다리면 호출한 쪽이 끝나지 않으므로 2초 안에 끝나는지도 함께 확인합니다. */
    private static int inOtherTransaction(IntSupplier purge) {
        return CompletableFuture.supplyAsync(purge::getAsInt).orTimeout(2, TimeUnit.SECONDS).join();
    }

    private void awaitBlockedSession() {
        for (int i = 0; i < 100; i++) {
            jdbc.execute("select pg_stat_clear_snapshot()");
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from pg_stat_activity where pg_backend_pid() = any(pg_blocking_pids(pid)))
                    """, Boolean.class))) {
                return;
            }
            jdbc.execute("select pg_sleep(0.02)");
        }
        throw new AssertionError("재발송이 파기 트랜잭션을 기다리지 않았습니다.");
    }

    private long replaceToken(long member, byte[] hash) {
        var now = jdbc.queryForObject("select clock_timestamp()", OffsetDateTime.class);
        return tokens.replace(member, Purpose.PASSWORD_RESET, hash, now, now.plusMinutes(30));
    }

    private Optional<Long> consume(byte[] hash) {
        return transaction.execute(status -> tokens.consume(Purpose.PASSWORD_RESET, hash));
    }

    private long member() {
        return jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
    }

    private void insertDraft(String hash, String offset) {
        jdbc.update("""
                insert into guest_draft (token_hash, answers, created_at, expires_at)
                values (?, '{}', now() %1$s - interval '168 hours', now() %1$s)
                """.formatted(offset), hash);
    }

    private void expireDraftsIn(String remaining) {
        jdbc.update("""
                update guest_draft set created_at = now() + ?::interval - interval '168 hours',
                    expires_at = now() + ?::interval
                """, remaining, remaining);
    }

    private void insertToken(long member, Purpose purpose, String offset, boolean used) {
        jdbc.update("""
                insert into member_one_time_token (member_id, purpose, token_hash, created_at, expires_at, used_at)
                values (?, ?, ?, now() - interval '1 day', now() %s, case when ? then now() end)
                """.formatted(offset), member, purpose.name(), random(), used);
    }

    private long insertKakao(String state, String offset, boolean consumed, long member) {
        return insertKakao(state, offset, consumed, member, random());
    }

    private long insertKakao(String state, String offset, boolean consumed, long member, byte[] binding) {
        return jdbc.queryForObject("""
                insert into kakao_login_transaction (state_hash, browser_binding_hash, mode, status,
                    created_at, expires_at, consumed_at, kakao_subject, link_member_id)
                values (?, ?, 'LOGIN', ?, now() - interval '1 day', now() %s, case when ? then now() end,
                    'purge-fixture', ?)
                returning id
                """.formatted(offset), Long.class, random(), binding, state, consumed, member);
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private static byte[] random() {
        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
