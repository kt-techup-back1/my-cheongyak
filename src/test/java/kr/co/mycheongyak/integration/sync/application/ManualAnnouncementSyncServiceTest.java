package kr.co.mycheongyak.integration.sync.application;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.lh.LhAnnouncementSyncJob;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.Source;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.SyncRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ManualAnnouncementSyncService}의 원천별 수동 수집 실행·중복 거절·장애 마감을 검증합니다.
 */
class ManualAnnouncementSyncServiceTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-18T07:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC);
    private static final Executor DIRECT_EXECUTOR = task -> task.run();

    @Test
    void applyHomeEnqueuesStartsRunsAndFinishes() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, lhJob, mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(10L, UUID.randomUUID());
        when(queue.enqueue(Source.APPLYHOME, 1L, now)).thenReturn(Optional.of(10L));
        when(queue.start(10L, Set.of(Stage.APPLYHOME_MAIN), now)).thenReturn(Optional.of(run));

        service.request(1L, new SyncRequest(Source.APPLYHOME));

        ArgumentCaptor<Scope> scopeCaptor = ArgumentCaptor.forClass(Scope.class);
        verify(applyHomeJob).syncWithEvidence(eq(run), eq(Stage.APPLYHOME_MAIN), scopeCaptor.capture(), eq(List.of()));
        verify(applyHomeJob, never()).syncWithEvidence(
            eq(run), eq(Stage.APPLYHOME_REMAINING), any(Scope.class), eq(List.of()));
        verify(applyHomeJob, never()).syncWithEvidence(
            eq(run), eq(Stage.APPLYHOME_OPTIONAL), any(Scope.class), eq(List.of()));
        assertEquals("수동-APPLYHOME", scopeCaptor.getValue().key());
        assertEquals(Set.of("서울", "경기"), scopeCaptor.getValue().regions());
        verify(queue).finish(run, now);
        verify(queue, never()).fail(any(Long.class), any());
        verifyNoInteractions(lhJob);
    }

    @Test
    void coordinatesAreFilledOnlyAfterApplyHomeRunIsFinished() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);
        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(12L, UUID.randomUUID());
        when(queue.enqueue(Source.APPLYHOME, 1L, now)).thenReturn(Optional.of(12L));
        when(queue.start(12L, Set.of(Stage.APPLYHOME_MAIN), now)).thenReturn(Optional.of(run));

        service.request(1L, new SyncRequest(Source.APPLYHOME));

        var order = inOrder(queue, applyHomeJob);
        order.verify(queue).finish(run, now);
        order.verify(applyHomeJob).fillMissingCoordinates();
    }

    @Test
    void coordinatesAreNotFilledWhenApplyHomeRunFails() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);
        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(13L, UUID.randomUUID());
        when(queue.enqueue(Source.APPLYHOME, 1L, now)).thenReturn(Optional.of(13L));
        when(queue.start(13L, Set.of(Stage.APPLYHOME_MAIN), now)).thenReturn(Optional.of(run));
        when(applyHomeJob.syncWithEvidence(eq(run), eq(Stage.APPLYHOME_MAIN), any(Scope.class), eq(List.of())))
            .thenThrow(new IllegalStateException("수집 실패"));

        service.request(1L, new SyncRequest(Source.APPLYHOME));

        verify(queue).fail(13L, now);
        verify(applyHomeJob, never()).fillMissingCoordinates();
    }

    @Test
    void applyHomeWithRemainingEnabledRunsAllThreeStages() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, lhJob, mock(LhPresubscriptionCollector.class), FIXED_CLOCK, DIRECT_EXECUTOR, true);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(11L, UUID.randomUUID());
        Set<Stage> applyHomeStages = Set.of(
            Stage.APPLYHOME_MAIN, Stage.APPLYHOME_REMAINING, Stage.APPLYHOME_OPTIONAL);
        when(queue.enqueue(Source.APPLYHOME, 1L, now)).thenReturn(Optional.of(11L));
        when(queue.start(11L, applyHomeStages, now)).thenReturn(Optional.of(run));

        service.request(1L, new SyncRequest(Source.APPLYHOME));

        verify(applyHomeJob).syncWithEvidence(eq(run), eq(Stage.APPLYHOME_MAIN), any(Scope.class), eq(List.of()));
        verify(applyHomeJob).syncWithEvidence(eq(run), eq(Stage.APPLYHOME_REMAINING), any(Scope.class), eq(List.of()));
        verify(applyHomeJob).syncWithEvidence(eq(run), eq(Stage.APPLYHOME_OPTIONAL), any(Scope.class), eq(List.of()));
        verify(queue).finish(run, now);
        verifyNoInteractions(lhJob);
    }

    @Test
    void myHomeEnqueuesWithLhStageAndRunsLhJob() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, lhJob, mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(20L, UUID.randomUUID());
        when(queue.enqueue(Source.MYHOME, 2L, now)).thenReturn(Optional.of(20L));
        when(queue.start(20L, Set.of(Stage.LH_NEW), now)).thenReturn(Optional.of(run));

        service.request(2L, new SyncRequest(Source.MYHOME));

        verify(lhJob).syncWithEvidence(eq(run), any(Scope.class), eq(List.of()));
        verify(queue).finish(run, now);
        verifyNoInteractions(applyHomeJob);
    }

    @Test
    void lhRunsOnlyLhJob() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        LhPresubscriptionCollector presubscriptionCollector = mock(LhPresubscriptionCollector.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, lhJob, presubscriptionCollector, FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(70L, UUID.randomUUID());
        when(queue.enqueue(Source.LH, 2L, now)).thenReturn(Optional.of(70L));
        when(queue.start(70L, Set.of(Stage.LH_NEW), now)).thenReturn(Optional.of(run));

        service.request(2L, new SyncRequest(Source.LH));

        verify(lhJob).syncWithEvidence(run, new Scope("수동-LH", null, null, Set.of("서울", "경기")), List.of());
        verify(queue).finish(run, now);
        verifyNoInteractions(applyHomeJob, presubscriptionCollector);
    }

    @Test
    void presubscriptionRunsOnlyPresubscriptionCollector() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        LhPresubscriptionCollector presubscriptionCollector = mock(LhPresubscriptionCollector.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, lhJob, presubscriptionCollector, FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(80L, UUID.randomUUID());
        when(queue.enqueue(Source.LH_PRESUBSCRIPTION, 2L, now)).thenReturn(Optional.of(80L));
        when(queue.start(80L, Set.of(Stage.LH_PRESUBSCRIPTION), now)).thenReturn(Optional.of(run));

        service.request(2L, new SyncRequest(Source.LH_PRESUBSCRIPTION));

        verify(presubscriptionCollector).syncWithEvidence(
            run, new Scope("수동-LH_PRESUBSCRIPTION", null, null, Set.of("서울", "경기")), List.of());
        verify(queue).finish(run, now);
        verifyNoInteractions(applyHomeJob, lhJob);
    }

    @Test
    void duplicateInProgressRequestThrowsConflict() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        when(queue.enqueue(eq(Source.APPLYHOME), eq(1L), any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
            () -> service.request(1L, new SyncRequest(Source.APPLYHOME)));
        assertEquals(HttpStatus.CONFLICT.value(), ex.status());
        verify(queue, never()).start(any(Long.class), any(), any());
        verifyNoInteractions(applyHomeJob);
    }

    @Test
    void startFailureThrowsConflictWithoutRunningJob() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        when(queue.enqueue(eq(Source.APPLYHOME), eq(1L), any())).thenReturn(Optional.of(10L));
        when(queue.start(eq(10L), any(), any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
            () -> service.request(1L, new SyncRequest(Source.APPLYHOME)));
        assertEquals(HttpStatus.CONFLICT.value(), ex.status());
        verifyNoInteractions(applyHomeJob);
    }

    @Test
    void jobExceptionMarksQueueFailedWithoutThrowingToCaller() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AnnouncementSyncJob applyHomeJob = mock(AnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, applyHomeJob, mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(30L, UUID.randomUUID());
        when(queue.enqueue(Source.APPLYHOME, 1L, now)).thenReturn(Optional.of(30L));
        when(queue.start(30L, Set.of(Stage.APPLYHOME_MAIN), now)).thenReturn(Optional.of(run));
        when(applyHomeJob.syncWithEvidence(eq(run), eq(Stage.APPLYHOME_MAIN), any(Scope.class), eq(List.of())))
            .thenThrow(new IllegalStateException("수집기 실패"));

        service.request(1L, new SyncRequest(Source.APPLYHOME));
        verify(queue).fail(30L, now);
        verify(queue, never()).finish(any(), any());
    }

    @Test
    void requestReturnsBeforeJobRunsOnExecutor() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        List<Runnable> tasks = new ArrayList<>();
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), lhJob, mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, tasks::add);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(20L, UUID.randomUUID());
        when(queue.enqueue(Source.MYHOME, 2L, now)).thenReturn(Optional.of(20L));
        when(queue.start(20L, Set.of(Stage.LH_NEW), now)).thenReturn(Optional.of(run));

        service.request(2L, new SyncRequest(Source.MYHOME));

        verifyNoInteractions(lhJob);
        assertEquals(1, tasks.size());

        tasks.getFirst().run();

        verify(lhJob).syncWithEvidence(eq(run), any(Scope.class), eq(List.of()));
        verify(queue).finish(run, now);
    }

    @Test
    void recoverQueuedStartsAndFinishesLeftBehindRequest() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), lhJob, mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(40L, UUID.randomUUID());
        when(queue.findQueued(10)).thenReturn(
            List.of(new AnnouncementSyncQueue.QueuedRequest(40L, Source.MYHOME)));
        when(queue.start(40L, Set.of(Stage.LH_NEW), now)).thenReturn(Optional.of(run));

        int recovered = service.recoverQueued();

        assertEquals(1, recovered);
        verify(lhJob).syncWithEvidence(eq(run), any(Scope.class), eq(List.of()));
        verify(queue).finish(run, now);
        verify(queue, never()).fail(any(Long.class), any());
    }

    /**
     * 큐가 모의 객체라 조회 조건의 {@code <}와 {@code <=}는 구분하지 못합니다. 시작 시각 경계는 통합 테스트
     * ({@code SkeletonPersistenceMappingTest}, {@code LhAnnouncementSyncIntegrationTest})가 확인합니다.
     */
    @Test
    void failStaleRunningMarksStuckRequestsFailed() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        when(queue.findRunningStartedBefore(now, 10)).thenReturn(List.of(50L, 51L));
        when(queue.fail(50L, now)).thenReturn(true);
        when(queue.fail(51L, now)).thenReturn(false);

        int failed = service.failStaleRunning();

        assertEquals(1, failed);
        verify(queue).fail(50L, now);
        verify(queue).fail(51L, now);
    }

    @Test
    void failStaleRunningUsesStartupTimeAsCutoffNotCurrentTime() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        AtomicReference<Instant> current = new AtomicReference<>(FIXED_INSTANT);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return current.get();
            }
        };
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            mutableClock, DIRECT_EXECUTOR);

        OffsetDateTime startupAt = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        Instant laterInstant = FIXED_INSTANT.plusSeconds(10);
        OffsetDateTime later = OffsetDateTime.ofInstant(laterInstant, ZoneOffset.UTC);
        current.set(laterInstant);

        when(queue.findRunningStartedBefore(startupAt, 10)).thenReturn(List.of(50L));
        when(queue.fail(50L, later)).thenReturn(true);

        assertEquals(1, service.failStaleRunning());
        verify(queue).findRunningStartedBefore(startupAt, 10);
        verify(queue, never()).findRunningStartedBefore(later, 10);
        verify(queue).fail(50L, later);
    }

    @Test
    void recoverQueuedOnStartupFailsStaleBeforeRecoveringQueued() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), lhJob, mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(40L, UUID.randomUUID());
        when(queue.findRunningStartedBefore(now, 10)).thenReturn(List.of(50L));
        when(queue.fail(50L, now)).thenReturn(true);
        when(queue.findQueued(10)).thenReturn(
            List.of(new AnnouncementSyncQueue.QueuedRequest(40L, Source.MYHOME)));
        when(queue.start(40L, Set.of(Stage.LH_NEW), now)).thenReturn(Optional.of(run));

        service.recoverQueuedOnStartup();

        var inOrder = inOrder(queue);
        inOrder.verify(queue).findRunningStartedBefore(now, 10);
        inOrder.verify(queue).fail(50L, now);
        inOrder.verify(queue).findQueued(10);
        verify(lhJob).syncWithEvidence(eq(run), any(Scope.class), eq(List.of()));
    }

    @Test
    void recoverQueuedOnStartupSwallowsExecutorRejection() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        Executor rejecting = task -> {
            throw new IllegalStateException("풀 가득 참");
        };
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, rejecting);

        service.recoverQueuedOnStartup();

        verifyNoInteractions(queue);
    }

    @Test
    void finishReturningEmptyDoesNotThrowAndLogsWarning() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        LhAnnouncementSyncJob lhJob = mock(LhAnnouncementSyncJob.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), lhJob, mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
        ManualImportRun run = new ManualImportRun(60L, UUID.randomUUID());
        when(queue.enqueue(Source.MYHOME, 2L, now)).thenReturn(Optional.of(60L));
        when(queue.start(60L, Set.of(Stage.LH_NEW), now)).thenReturn(Optional.of(run));
        when(queue.finish(run, now)).thenReturn(Optional.empty());

        Logger logger = (Logger) LoggerFactory.getLogger(ManualAnnouncementSyncService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service.request(2L, new SyncRequest(Source.MYHOME));
        } finally {
            logger.detachAppender(appender);
        }

        verify(lhJob).syncWithEvidence(eq(run), any(Scope.class), eq(List.of()));
        verify(queue).finish(run, now);
        verify(queue, never()).fail(any(Long.class), any());
        assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
            && event.getFormattedMessage().contains("종료 상태를 확정하지 못했습니다")
            && event.getFormattedMessage().contains("60")));
    }

    @Test
    void rejectsNullRequestOrNullSource() {
        AnnouncementSyncQueue queue = mock(AnnouncementSyncQueue.class);
        ManualAnnouncementSyncService service = new ManualAnnouncementSyncService(
            queue, mock(AnnouncementSyncJob.class), mock(LhAnnouncementSyncJob.class), mock(LhPresubscriptionCollector.class),
            FIXED_CLOCK, DIRECT_EXECUTOR);

        assertThrows(IllegalArgumentException.class, () -> service.request(1L, null));
        assertThrows(IllegalArgumentException.class, () -> service.request(1L, new SyncRequest(null)));
        verifyNoInteractions(queue);
    }
}
