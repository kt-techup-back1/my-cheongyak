package kr.co.mycheongyak;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Change;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ComplexInput;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.VerifiedCoordinates;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.FinanceEvidenceReader;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue;
import kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue.Completion;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.Source;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ManualImportContractTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
    }

    @Autowired AnnouncementImportService importer;
    @Autowired AnnouncementSyncQueue queue;
    @Autowired AnnouncementLineageService lineage;
    @Autowired AnnouncementQueryService queries;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaction;
    @Autowired FinanceEvidenceReader finance;

    @Test
    void requiredAndEnrichmentStagesHaveSeparateTerminalMeaning() {
        OffsetDateTime now = OffsetDateTime.now();
        long actor = actor();
        for (Outcome required : Outcome.values()) {
            var run = queue.start(queue.enqueue(Source.MYHOME, actor, now).orElseThrow(),
                    Set.of(Stage.MYHOME_MAIN, Stage.LH_DETAIL, Stage.LH_SUPPLY), now).orElseThrow();
            var main = importer.applyWithEvidence(run, Stage.MYHOME_MAIN, batch("MYHOME", "required-" + required, now, required));
            assertThat(queue.finish(run, now)).isEmpty();
            var enrich = importer.applyWithEvidence(run, Stage.LH_DETAIL,
                    batch("LH", "enrichment-" + required, now, required == Outcome.FAILED ? Outcome.COMPLETE : Outcome.FAILED));
            assertThat(queue.finish(run, now)).isEmpty();
            var supply = importer.applyWithEvidence(run, Stage.LH_SUPPLY,
                    batch("LH", "supply-" + required, now, Outcome.PARTIAL));
            assertThat(queue.finish(new ManualImportRun(run.requestId(), UUID.randomUUID()), now)).isEmpty();
            assertThat(queue.finish(run, now)).contains(required == Outcome.COMPLETE ? Completion.COMPLETED : Completion.FAILED);
            assertThat(jdbc.queryForList("select id from announcement_import_batch where sync_request_id = ?", Long.class,
                    run.requestId())).containsExactlyInAnyOrder(main.importBatchId(), enrich.importBatchId(), supply.importBatchId());
            assertThat(jdbc.queryForObject("select import_batch_id from announcement_sync_request where id = ?", Long.class,
                    run.requestId())).isNull();
        }
        var missing = queue.start(queue.enqueue(Source.MYHOME, actor, now).orElseThrow(),
                Set.of(Stage.MYHOME_MAIN, Stage.LH_NEW), now).orElseThrow();
        importer.applyWithEvidence(missing, Stage.MYHOME_MAIN, batch("MYHOME", "missing-lh", now, Outcome.COMPLETE));
        assertThat(queue.finish(missing, now)).contains(Completion.FAILED);
    }

    @Test
    void evidenceStoreFailureKeepsCommittedNoticeAndPreventsFalseCompletion() {
        OffsetDateTime now = OffsetDateTime.now();
        var run = queue.start(queue.enqueue(Source.MYHOME, actor(), now).orElseThrow(), Set.of(Stage.MYHOME_MAIN), now)
                .orElseThrow();
        jdbc.execute("""
                create function reject_fixture_evidence() returns trigger language plpgsql as $$
                begin
                    if NEW.scope_key = 'injected-evidence-failure' then
                        raise exception 'fixture rejects evidence';
                    end if;
                    return NEW;
                end;
                $$;
                create trigger reject_fixture_evidence before insert on announcement_import_batch
                for each row execute function reject_fixture_evidence()
                """);
        try {
            Notice notice = notice("preserved-on-evidence-failure", List.of(), List.of());
            assertThatThrownBy(() -> importer.applyWithEvidence(run, Stage.MYHOME_MAIN,
                    batch("MYHOME", "injected-evidence-failure", now, Outcome.COMPLETE, notice)))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(jdbc.queryForObject("select count(*) from announcement where house_manage_no = ?", Long.class,
                    notice.key().houseManageNo())).isEqualTo(1);
            assertThat(queue.finish(run, now)).isEmpty();
            assertThat(queue.fail(run.requestId(), now)).isTrue();
            assertThatThrownBy(() -> importer.applyWithEvidence(run, Stage.MYHOME_MAIN,
                    batch("MYHOME", "late", now, Outcome.COMPLETE)))
                    .isInstanceOf(AnnouncementImportService.ExecutionLost.class);
        } finally {
            jdbc.execute("drop trigger reject_fixture_evidence on announcement_import_batch");
            jdbc.execute("drop function reject_fixture_evidence()");
        }
    }

    @Test
    void operatorFailureWaitsForRealLineageWriteAndFencesFollowingWrite() throws Exception {
        OffsetDateTime now = OffsetDateTime.now();
        var run = queue.start(queue.enqueue(Source.MYHOME, actor(), now).orElseThrow(), Set.of(Stage.MYHOME_MAIN), now)
                .orElseThrow();
        var seeded = importer.applyWithEvidence(batch("MYHOME", "lineage", now, Outcome.PARTIAL,
                notice("root-a", List.of(), List.of()), notice("root-b", List.of(), List.of())));
        long previous = seeded.notices().getFirst().announcementId();
        long current = seeded.notices().getLast().announcementId();
        var ready = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var writer = workers.submit(() -> transaction.executeWithoutResult(status -> {
                        lineage.link(run, Stage.MYHOME_MAIN, "MYHOME", "SEOUL", previous, current);
                        ready.countDown();
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) {
                                throw new AssertionError("종료 요청 대기 초과");
                            }
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(ex);
                        }
                    }));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            var operator = workers.submit(() -> queue.fail(run.requestId(), now));
            try {
                boolean blocked = false;
                long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!blocked && System.nanoTime() < limit) {
                    blocked = Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists (select 1 from pg_stat_activity where wait_event_type = 'Lock'
                                and query like '%update announcement_sync_request set status = ''FAILED''%')
                            """, Boolean.class));
                }
                assertThat(blocked).isTrue();
                assertThat(operator.isDone()).isFalse();
            } finally {
                release.countDown();
            }
            writer.get(5, TimeUnit.SECONDS);
            assertThat(operator.get(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                lineage.link(run, Stage.MYHOME_MAIN, "MYHOME", "SEOUL", current, previous)))
                .isInstanceOf(AnnouncementImportService.ExecutionLost.class);
        var reread = importer.applyWithEvidence(batch("MYHOME", "lineage", now.plusSeconds(5), Outcome.COMPLETE,
                notice("root-b", List.of(), List.of())));
        assertThat(reread.notices()).singleElement().satisfies(row -> assertThat(row.announcementId()).isEqualTo(current));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, previous))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, previous)).isEqualTo(1);
    }

    @Test
    void explicitKeysKeepRepeatedAndUnassignedModelsSeparately() {
        OffsetDateTime now = OffsetDateTime.now();
        var a = new ComplexInput("complex-a", "검증 단지 A", "주소 A", true,
                new VerifiedCoordinates(new BigDecimal("37.50"), new BigDecimal("127.01"), "fixture", now));
        var b = new ComplexInput("complex-b", "확인 단지 B", "주소 B", true, null);
        Model left = model("15:a", "15", "complex-a", 10);
        Model right = model("15:b", "15", "complex-b", 11);
        Model u1 = model("0:1", "0", null, 1);
        Model u2 = model("0:2", "0", null, 2);
        Model u3 = model("0:3", "0", null, 3);
        Notice input = notice("fixture-21640", List.of(a, b), List.of(u1, left, u2, right, u3));
        var inserted = importer.applyWithEvidence(batch("MYHOME", "models", now, Outcome.COMPLETE, input)).notices().getFirst();
        long id = inserted.announcementId();
        assertThat(inserted.change()).isEqualTo(Change.INSERTED);
        assertThat(jdbc.queryForObject("select count(*) from housing_model where announcement_id = ? and notice_complex_id is null",
                Long.class, id)).isEqualTo(3);
        assertThat(jdbc.queryForList("select model_no from housing_model where announcement_id = ? and model_no = '15'",
                String.class, id)).containsExactly("15", "15");
        long leftId = jdbc.queryForObject("select id from housing_model where announcement_id = ? and model_key = '15:a'",
                Long.class, id);
        assertThat(queries.findVerifiedComplexLocations(new BigDecimal("127.00"), new BigDecimal("37.49"),
                new BigDecimal("127.10"), new BigDecimal("37.51"))).anyMatch(row -> row.announcementId() == id);

        Notice reordered = notice("fixture-21640", List.of(b, a), List.of(right, u3, u2, left, u1));
        var unchanged = importer.applyWithEvidence(batch("MYHOME", "models", now.plusSeconds(1), Outcome.COMPLETE, reordered))
                .notices().getFirst();
        assertThat(unchanged.change()).isEqualTo(Change.UNCHANGED);
        assertThat(unchanged.revision()).isEqualTo(inserted.revision());

        Notice partial = notice("fixture-21640", List.of(a), List.of(new Model("15:a", "15", null, null,
                null, null, null, Map.of())));
        var preserved = importer.applyWithEvidence(batch("MYHOME", "models", now.plusSeconds(2), Outcome.PARTIAL, partial))
                .notices().getFirst();
        assertThat(preserved.change()).isEqualTo(Change.UNCHANGED);
        assertThat(jdbc.queryForObject("select count(*) from housing_model where announcement_id = ?", Long.class, id))
                .isEqualTo(5);
        assertThatThrownBy(() -> notice("conflict", List.of(a, b), List.of(left, model("15:a", "15", "complex-b", 10))))
                .isInstanceOf(IllegalArgumentException.class);

        Notice changed = notice("fixture-21640", List.of(a, b), List.of(model("15:a", "15", "complex-b", 20)));
        var revised = importer.applyWithEvidence(batch("MYHOME", "models", now.plusSeconds(3), Outcome.COMPLETE, changed))
                .notices().getFirst();
        assertThat(revised.change()).isEqualTo(Change.REVISED);
        assertThat(revised.revision()).isEqualTo(inserted.revision() + 1);
        assertThat(jdbc.queryForList("select id from housing_model where announcement_id = ?", Long.class, id))
                .containsExactly(leftId);
        assertThat(jdbc.queryForObject("""
                select c.complex_key from housing_model m join notice_complex c on c.id = m.notice_complex_id
                where m.id = ?
                """, String.class, leftId)).isEqualTo("complex-b");
    }

    @Test
    void historicalFinanceReferencesPreventUnsafeModelDeletion() {
        OffsetDateTime now = OffsetDateTime.now();
        Notice first = notice("finance-protected-model", List.of(), List.of(model("history", "15", null, 10)));
        long noticeId = importer.applyWithEvidence(batch("MYHOME", "finance", now, Outcome.COMPLETE, first))
                .notices().getFirst().announcementId();
        long modelId = jdbc.queryForObject("select id from housing_model where announcement_id = ?", Long.class, noticeId);
        long installment = jdbc.queryForObject("""
                insert into housing_model_payment_schedule
                (announcement_id, housing_model_id, announcement_revision, installment_order, stage, amount_status,
                 due_date_status, data_origin) values (?, ?, 1, 1, 'CONTRACT', 'UNKNOWN', 'UNKNOWN', 'API_CONFIRMED')
                returning id
                """, Long.class, noticeId, modelId);

        Notice without = notice("finance-protected-model", List.of(), List.of());
        var result = importer.applyWithEvidence(batch("MYHOME", "finance", now.plusSeconds(1), Outcome.COMPLETE, without));

        assertThat(result.outcome()).isEqualTo(Outcome.PARTIAL);
        assertThat(result.notices()).singleElement().satisfies(row -> {
            assertThat(row.change()).isEqualTo(Change.FAILED);
            assertThat(row.announcementId()).isNull();
            assertThat(row.revision()).isNull();
        });
        assertThat(jdbc.queryForObject("select revision from announcement where id = ?", Long.class, noticeId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select housing_model_id from housing_model_payment_schedule where id = ?",
                Long.class, installment)).isEqualTo(modelId);
    }

    /** G4-CHATGPT-01: 판정 지문 밖의 공개 좌표 변경은 조회 revision·updated_at만 올리고 지문은 유지합니다. */
    @Test
    void verifiedCoordinateChangeRevisesPublicReadWithoutChangingRuleFingerprint() {
        OffsetDateTime now = OffsetDateTime.now();
        var first = importer.applyWithEvidence(batch("MYHOME", "g4-coordinate", now, Outcome.COMPLETE,
                coordinateNotice("g4-coordinate", point("37.50", "127.01", now)))).notices().getFirst();
        long id = first.announcementId();
        long modelId = jdbc.queryForObject("select id from housing_model where announcement_id = ?", Long.class, id);
        jdbc.update("""
                insert into housing_model_payment_schedule
                (announcement_id, housing_model_id, announcement_revision, installment_order, stage, amount_status,
                 due_date_status, data_origin) values (?, ?, 1, 1, 'CONTRACT', 'UNKNOWN', 'UNKNOWN', 'API_CONFIRMED')
                """, id, modelId);
        assertThat(finance.read(id, modelId).installments()).hasSize(1);
        String fingerprint = fingerprint(id);
        var firstUpdatedAt = updatedAt(id);

        var result = importer.applyWithEvidence(batch("MYHOME", "g4-coordinate", now.plusSeconds(1), Outcome.COMPLETE,
                coordinateNotice("g4-coordinate", point("37.60", "127.02", now.plusSeconds(1)))));
        var next = result.notices().getFirst();

        assertThat(next.change()).isEqualTo(Change.REVISED);
        assertThat(next.revision()).isEqualTo(first.revision() + 1).isEqualTo(revision(id));
        assertThat(result.counts().revised()).isEqualTo(1);
        assertThat(fingerprint(id)).isEqualTo(fingerprint);
        assertThat(updatedAt(id)).isAfter(firstUpdatedAt);
        assertThat(queries.findVerifiedComplexLocations(new BigDecimal("127.015"), new BigDecimal("37.59"),
                new BigDecimal("127.03"), new BigDecimal("37.61"))).anyMatch(row -> row.announcementId() == id);
        // 구 revision 납부 근거는 재확인 전까지 노출하지 않음(fail-safe, #188·#189 인계).
        assertThat(finance.read(id, modelId).installments()).isEmpty();
    }

    /** 같은 좌표의 스케일·7자리 입력과 검증 시각만 바뀐 재수집은 공개 조회 결과가 같아 UNCHANGED입니다. */
    @Test
    void sameStoredCoordinatesAndNewerVerificationTimeStayUnchanged() {
        // DB는 시각을 마이크로초로 반올림해 저장하므로 기준 시각을 같은 정밀도로 맞춰 시계 정밀도와 무관하게 비교합니다.
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var first = importer.applyWithEvidence(batch("MYHOME", "g4-idempotent", now, Outcome.COMPLETE,
                coordinateNotice("g4-idempotent", point("37.6", "127.02", now)))).notices().getFirst();
        long id = first.announcementId();
        var updatedAt = updatedAt(id);
        int step = 1;
        for (var same : List.of(point("37.600000", "127.020000", now), point("37.6000004", "127.0199996", now),
                point("37.6", "127.02", now.plusDays(1)))) {
            var result = importer.applyWithEvidence(batch("MYHOME", "g4-idempotent", now.plusSeconds(step++),
                    Outcome.COMPLETE, coordinateNotice("g4-idempotent", same))).notices().getFirst();
            assertThat(result.change()).isEqualTo(Change.UNCHANGED);
            assertThat(revision(id)).isEqualTo(first.revision());
        }
        assertThat(updatedAt(id)).isEqualTo(updatedAt);
        assertThat(jdbc.queryForObject("select coordinate_verified_at from notice_complex where announcement_id = ?",
                OffsetDateTime.class, id).toInstant()).isEqualTo(now.plusDays(1).toInstant());
    }

    /** 오래된 좌표, 검증 해제 시도, 좌표 생략은 기존 VERIFIED 좌표를 바꾸지 않습니다(PARTIAL 포함). */
    @Test
    void staleCoordinatesAndDowngradeAttemptsKeepVerifiedComplex() {
        OffsetDateTime now = OffsetDateTime.now();
        var first = importer.applyWithEvidence(batch("MYHOME", "g4-stale", now, Outcome.COMPLETE,
                coordinateNotice("g4-stale", point("37.50", "127.01", now)))).notices().getFirst();
        long id = first.announcementId();
        var attempts = List.of(
                new ComplexInput("g4-complex", "검증 단지", "주소", true, point("37.70", "127.05", now.minusDays(1))),
                new ComplexInput("g4-complex", "다른 이름", "다른 주소", false, null),
                new ComplexInput("g4-complex", "검증 단지", "주소", true, null));
        int step = 1;
        for (Outcome outcome : List.of(Outcome.COMPLETE, Outcome.PARTIAL)) {
            for (ComplexInput attempt : attempts) {
                var result = importer.applyWithEvidence(batch("MYHOME", "g4-stale", now.plusSeconds(step++), outcome,
                        notice("g4-stale", List.of(attempt), List.of(model("g4-model", "15", "g4-complex", 10)))))
                        .notices().getFirst();
                assertThat(result.change()).isEqualTo(Change.UNCHANGED);
            }
        }
        assertThat(revision(id)).isEqualTo(first.revision());
        assertThat(jdbc.queryForMap("""
                select name, address, association_status, latitude, longitude from notice_complex where announcement_id = ?
                """, id)).containsEntry("name", "검증 단지").containsEntry("address", "주소")
                .containsEntry("association_status", "VERIFIED")
                .containsEntry("latitude", new BigDecimal("37.500000")).containsEntry("longitude", new BigDecimal("127.010000"));
    }

    /** PARTIAL 보강의 좌표 추가·단지 이름·승격은 공개 정보 변경이라 revision을 올립니다. 주소가 바뀌면 이전 좌표를 내립니다. */
    @Test
    void partialComplexEnrichmentRevisesAndAddressChangeDropsStaleCoordinates() {
        OffsetDateTime now = OffsetDateTime.now();
        Model linked = model("g4-model", "15", "g4-complex", 10);
        var first = importer.applyWithEvidence(batch("MYHOME", "g4-partial", now, Outcome.COMPLETE,
                notice("g4-partial", List.of(new ComplexInput("g4-complex", "단지", "주소", false, null)), List.of(linked))))
                .notices().getFirst();
        long id = first.announcementId();
        String fingerprint = fingerprint(id);
        var steps = List.of(
                new ComplexInput("g4-complex", "단지", "주소", true, null),
                new ComplexInput("g4-complex", "단지", "주소", true, point("37.50", "127.01", now)),
                new ComplexInput("g4-complex", "단지 정식명", "주소", true, null),
                new ComplexInput("g4-complex", "단지 정식명", "새 주소", true, null));
        long expected = first.revision();
        int step = 1;
        for (ComplexInput input : steps) {
            var result = importer.applyWithEvidence(batch("MYHOME", "g4-partial", now.plusSeconds(step++), Outcome.PARTIAL,
                    notice("g4-partial", List.of(input), List.of(linked)))).notices().getFirst();
            assertThat(result.change()).isEqualTo(Change.REVISED);
            assertThat(result.revision()).isEqualTo(++expected).isEqualTo(revision(id));
        }
        assertThat(fingerprint(id)).isEqualTo(fingerprint);
        assertThat(jdbc.queryForMap("""
                select name, address, association_status, latitude, coordinate_verified_at
                from notice_complex where announcement_id = ?
                """, id)).containsEntry("name", "단지 정식명").containsEntry("address", "새 주소")
                .containsEntry("association_status", "VERIFIED").containsEntry("latitude", null)
                .containsEntry("coordinate_verified_at", null);
    }

    /** G4-FINAL-01B: 같은 판정 지문으로 재등장해도 함께 온 단지·좌표 갱신을 저장합니다. */
    @Test
    void reappearanceWithSameFingerprintStoresNewCoordinates() {
        OffsetDateTime now = OffsetDateTime.now();
        String source = "G4-REAPPEAR";
        var first = importer.applyWithEvidence(batch(source, "g4-reappear", now, Outcome.COMPLETE,
                coordinateNotice("g4-reappear", point("37.50", "127.01", now)))).notices().getFirst();
        long id = first.announcementId();
        String fingerprint = fingerprint(id);
        importer.applyWithEvidence(batch(source, "g4-reappear", now.plusSeconds(1), Outcome.COMPLETE));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id))
                .isEqualTo("MISSING_UNCONFIRMED");
        long missingRevision = revision(id);

        var back = importer.applyWithEvidence(batch(source, "g4-reappear", now.plusSeconds(2), Outcome.COMPLETE,
                coordinateNotice("g4-reappear", point("37.80", "127.30", now.plusSeconds(2))))).notices().getFirst();

        assertThat(back.change()).isEqualTo(Change.REVISED);
        assertThat(back.revision()).isEqualTo(missingRevision + 1).isEqualTo(revision(id));
        assertThat(jdbc.queryForObject("select source_status from announcement where id = ?", String.class, id))
                .isEqualTo("ACTIVE");
        assertThat(fingerprint(id)).isEqualTo(fingerprint);
        assertThat(queries.findVerifiedComplexLocations(new BigDecimal("127.29"), new BigDecimal("37.79"),
                new BigDecimal("127.31"), new BigDecimal("37.81"))).anyMatch(row -> row.announcementId() == id);
    }

    private static VerifiedCoordinates point(String latitude, String longitude, OffsetDateTime verifiedAt) {
        return new VerifiedCoordinates(new BigDecimal(latitude), new BigDecimal(longitude), "fixture", verifiedAt);
    }

    private static Notice coordinateNotice(String key, VerifiedCoordinates point) {
        return notice(key, List.of(new ComplexInput("g4-complex", "검증 단지", "주소", true, point)),
                List.of(model("g4-model", "15", "g4-complex", 10)));
    }

    private String fingerprint(long id) {
        return jdbc.queryForObject("select notice_fingerprint from announcement where id = ?", String.class, id);
    }

    private long revision(long id) {
        return jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id);
    }

    private OffsetDateTime updatedAt(long id) {
        return jdbc.queryForObject("select updated_at from announcement where id = ?", OffsetDateTime.class, id);
    }

    private long actor() {
        return jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
    }

    private static AnnouncementBatch batch(String source, String scope, OffsetDateTime at, Outcome outcome, Notice... notices) {
        return new AnnouncementBatch(source, new Scope(scope, null, null, Set.of("SEOUL")), at.toInstant(),
                new Evidence(outcome, notices.length, notices.length, null, null, List.of()),
                List.of(notices), List.of());
    }

    private static Notice notice(String key, List<ComplexInput> complexes, List<Model> models) {
        return new Notice(new SourceKey(key, "SEOUL"), "테스트 공고", "SEOUL", LocalDate.of(2026, 12, 10),
                "https://example.test/notice", null, "PRIVATE", List.of(), models, List.of(), List.of(), null, complexes);
    }

    private static Model model(String key, String number, String complex, int count) {
        return new Model(key, number, complex, "84A", new BigDecimal("84.50"), null, null, Map.of("SUPLY_HSHLDCO", count));
    }
}
