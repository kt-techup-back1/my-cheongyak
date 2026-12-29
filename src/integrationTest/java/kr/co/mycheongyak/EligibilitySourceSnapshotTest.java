package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 공고 갱신과 자격 분석 조회가 겹칠 때의 스냅샷 일관성 테스트입니다(#144).
 *
 * <p>조회(A)가 공고 행을 읽은 직후 멈춰 있는 동안 갱신(B)이 커밋되고, 그다음 A가 공급·주택형·물량·일정을 읽습니다.
 * 순서는 래치로 정합니다. 테스트 클래스와 메서드에는 트랜잭션을 걸지 않아 운영 호출 경계를 그대로 씁니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class EligibilitySourceSnapshotTest {
    private static final long TIMEOUT_SECONDS = 10;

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

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired AnnouncementQueryService queries;
    @MockitoSpyBean AnnouncementRepository repository;

    @BeforeEach
    void loadRevisionSeven() {
        jdbc.execute("TRUNCATE announcement CASCADE");
        var munrae = new ResourceDatabasePopulator(new ClassPathResource("fixtures/munrae.sql"));
        munrae.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        munrae.execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/announcement-detail-variants.sql"))
                .execute(dataSource);
        jdbc.update("UPDATE announcement SET revision = 7 WHERE id = 1024");
    }

    @Test
    void keepsOneRevisionWhileNoticeIsUpdated() throws Exception {
        // Given: revision 7인 공고와 공급·주택형·물량·일정. 호출 스레드에는 트랜잭션이 없습니다.
        var before = read();
        assertThat(before.revision()).isEqualTo(7);
        assertThat(before.schedules()).isNotEmpty();

        // When: A가 공고를 읽은 직후 B가 revision 8로 갱신·커밋하고, A가 하위 데이터를 읽습니다.
        var overlapped = readWhileUpdating(this::read);

        // Then: A는 실제 DB에서 REPEATABLE READ였고 모든 값이 revision 7 기준입니다.
        assertThat(overlapped.isolation()).isEqualTo("repeatable read");
        assertThat(overlapped.source()).isEqualTo(before);
        // 새 조회는 모든 값이 revision 8 기준입니다.
        assertRevisionEight(read(), before);
    }

    /** 상위 트랜잭션이 있으면 기본 전파(REQUIRED)로 참여하므로 메서드에 선언한 격리 수준은 적용되지 않습니다. */
    @Test
    void joinsReadCommittedCallerAndLosesSnapshot() throws Exception {
        // Given: 호출자가 READ COMMITTED 트랜잭션을 먼저 연 경우(현재 운영 호출 경로에는 없습니다).
        var before = read();
        var caller = new TransactionTemplate(transactionManager);
        caller.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        // When: 같은 순서로 조회 중에 갱신합니다.
        var overlapped = readWhileUpdating(() -> caller.execute(status -> read()));

        // Then: 공고 행은 revision 7, 나중에 읽은 하위 데이터는 revision 8이 섞입니다.
        // 전파 방식을 바꾸면 이 테스트를 함께 고칩니다.
        var mixed = overlapped.source();
        var after = read();
        assertThat(overlapped.isolation()).isEqualTo("read committed");
        assertThat(mixed.revision()).isEqualTo(7);
        assertThat(mixed.noticeFingerprint()).isEqualTo(before.noticeFingerprint());
        assertThat(mixed.supplyType()).isEqualTo(after.supplyType());
        assertThat(mixed.model()).isEqualTo(after.model());
        assertThat(mixed.schedules()).isEqualTo(after.schedules());
    }

    private EligibilitySource read() {
        return queries.requireEligibilitySource(1024, 2050, 3101L);
    }

    /** reader가 공고 행을 읽은 직후 멈추고, 그 사이 별도 트랜잭션으로 revision 8을 커밋한 뒤 이어서 읽게 합니다. */
    private Overlapped readWhileUpdating(Supplier<EligibilitySource> reader) throws Exception {
        var noticeRead = new CountDownLatch(1);
        var updateCommitted = new CountDownLatch(1);
        var pauseNext = new AtomicBoolean(true);
        var isolation = new AtomicReference<String>();
        var spied = mockingDetails(repository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            var notice = spied.answer(invocation);
            if (pauseNext.compareAndSet(true, false)) {
                // 조회와 같은 연결에서 실행되므로 실제 적용된 격리 수준이 나옵니다.
                isolation.set(jdbc.queryForObject("SHOW transaction_isolation", String.class));
                noticeRead.countDown();
                assertThat(updateCommitted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            }
            return notice;
        }).when(repository).findById(anyLong());

        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(reader::get);
            try {
                assertThat(noticeRead.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                commitRevisionEight();
            } finally {
                updateCommitted.countDown();
            }
            return new Overlapped(result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), isolation.get());
        }
    }

    private void commitRevisionEight() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("""
                    UPDATE announcement SET revision = 8, notice_fingerprint = 'fixture:2026000560:r8'
                    WHERE id = 1024""");
            jdbc.update("UPDATE announcement_supply SET type = 'SPECIAL_OTHER' WHERE id = 2050");
            jdbc.update("UPDATE housing_model SET exclusive_area_m2 = 84.5 WHERE id = 3101");
            jdbc.update("""
                    UPDATE housing_model_supply SET household_count = 50
                    WHERE housing_model_id = 3101 AND supply_id = 2050""");
            jdbc.update("""
                    UPDATE announcement_schedule SET starts_on = starts_on + 7, ends_on = ends_on + 7
                    WHERE announcement_id = 1024""");
        });
    }

    private static void assertRevisionEight(EligibilitySource after, EligibilitySource before) {
        assertThat(after.revision()).isEqualTo(8);
        assertThat(after.noticeFingerprint()).isEqualTo("fixture:2026000560:r8");
        assertThat(after.supplyType()).isEqualTo("SPECIAL_OTHER");
        assertThat(after.model().exclusiveAreaM2()).isEqualByComparingTo(new BigDecimal("84.5"));
        assertThat(after.model().householdCount()).isEqualTo(50);
        assertThat(after.schedules()).extracting(EligibilitySource.Schedule::startsOn).containsExactlyElementsOf(
                before.schedules().stream().map(EligibilitySource.Schedule::startsOn)
                        .map((LocalDate date) -> date.plusDays(7)).toList());
    }

    private record Overlapped(EligibilitySource source, String isolation) { }
}
