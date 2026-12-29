package kr.co.mycheongyak.integration.sync.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.lh.LhAnnouncementSyncJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 관리자 수동 수집 요청과 원천 실행의 시작점입니다.
 *
 * <h2>왜 필요한가</h2>
 * 정기 수집 외에 관리자가 원천별 공고 수집을 즉시 실행할 수 있어야 하며,
 * 같은 원천의 중복 실행을 막고 실행 증거를 남기기 위함입니다(07 MVP 구현명세 §1·§4, #189).
 *
 * <h2>책임과 하지 않는 일</h2>
 * {@code ManualAnnouncementSyncController}의 요청을 받아 {@link AnnouncementSyncQueue}에
 * 요청을 등록·커밋하고 실행권을 얻은 뒤, 수집 Job은 별도 스레드에서 실행해 접수 응답이
 * 수집 완료까지 기다리지 않게 하고 종료 상태를 기록합니다. 프로세스 종료로 {@code QUEUED}에
 * 남은 요청은 재시작 때 복구합니다({@link #recoverQueued()}).
 * 외부 HTTP 통신 중에는 DB 트랜잭션을 열지 않으며(각 큐 메서드가 독립 트랜잭션으로 커밋),
 * 실제 페이지 조회·변환·DB 저장은 각 원천의 SyncJob과 {@code AnnouncementImportService}가 맡습니다.
 *
 * <h2>원천별 처리</h2>
 * <ul>
 *   <li>{@link Source#APPLYHOME}: 큐에 등록 후 {@link Stage#APPLYHOME_MAIN} 실행권으로 청약홈 수집 Job 실행</li>
 *   <li>{@link Source#LH}: 큐에 등록 후 {@link Stage#LH_NEW} 실행권으로 LH 일반 수집 Job 실행</li>
 *   <li>{@link Source#LH_PRESUBSCRIPTION}: 큐에 등록 후 {@link Stage#LH_PRESUBSCRIPTION} 실행권으로 LH 사전청약 수집 Job 실행</li>
 *   <li>{@link Source#MYHOME}: 마이홈 주 수집기 연결 전까지 {@link Source#LH}와 같은 수집을 실행하는 기존 요청 호환용</li>
 * </ul>
 *
 * <h2>주의</h2>
 * {@link Source#MYHOME}과 {@link Source#LH}는 같은 수집이라 둘 중 하나가 진행 중이면 다른 하나도 409입니다.
 * DB 부분 유니크 인덱스가 두 원천을 한 자리로 봅니다(V8). 마이홈 주 수집기를 연결하면 이 제한을 함께 다시 정합니다.
 */
@Service
public class ManualAnnouncementSyncService {
    private static final Logger LOG = LoggerFactory.getLogger(ManualAnnouncementSyncService.class);
    private static final Set<String> DEFAULT_REGIONS = Set.of("서울", "경기");
    private static final Set<Stage> APPLYHOME_STAGES = Set.of(
        Stage.APPLYHOME_MAIN, Stage.APPLYHOME_REMAINING, Stage.APPLYHOME_OPTIONAL);

    private final AnnouncementSyncQueue queue;
    private final AnnouncementSyncJob cheongyakHomeSyncJob;
    private final LhAnnouncementSyncJob lhSyncJob;
    private final LhPresubscriptionCollector lhPresubscriptionCollector;
    private final Clock clock;
    private final Executor executor;
    private final OffsetDateTime startupAt;
    private final boolean remainingSyncEnabled;

    /**
     * 테스트에서 기본 설정(잔여세대·임의공급 비활성)으로 사용하는 생성자입니다.
     */
    public ManualAnnouncementSyncService(AnnouncementSyncQueue queue,
                                         AnnouncementSyncJob cheongyakHomeSyncJob,
                                         LhAnnouncementSyncJob lhSyncJob,
                                         LhPresubscriptionCollector lhPresubscriptionCollector,
                                         Clock clock,
                                         Executor executor) {
        this(queue, cheongyakHomeSyncJob, lhSyncJob, lhPresubscriptionCollector, clock, executor, false);
    }

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     *
     * @param queue                수동 수집 요청 큐
     * @param cheongyakHomeSyncJob 청약홈 수집 Job
     * @param lhSyncJob            LH 일반 공고 수집 Job
     * @param lhPresubscriptionCollector LH 사전청약 공고 수집기
     * @param clock                요청·종료 시각 기준 시계
     * @param executor             수집을 실행할 스레드 풀
     * @param remainingSyncEnabled 잔여세대·임의공급 단계 활성화 여부(#215 판정 가드 병합 전 기본 false)
     */
    @Autowired
    public ManualAnnouncementSyncService(AnnouncementSyncQueue queue,
                                         AnnouncementSyncJob cheongyakHomeSyncJob,
                                         LhAnnouncementSyncJob lhSyncJob,
                                         LhPresubscriptionCollector lhPresubscriptionCollector,
                                         Clock clock,
                                         @Qualifier("announcementSyncExecutor") Executor executor,
                                         @Value("${my-cheongyak.cheongyakhome.remaining-enabled:false}")
                                         boolean remainingSyncEnabled) {
        this.queue = queue;
        this.cheongyakHomeSyncJob = cheongyakHomeSyncJob;
        this.lhSyncJob = lhSyncJob;
        this.lhPresubscriptionCollector = lhPresubscriptionCollector;
        this.clock = clock;
        this.executor = executor;
        this.startupAt = OffsetDateTime.now(clock);
        this.remainingSyncEnabled = remainingSyncEnabled;
    }

    /**
     * 관리자 수동 수집 요청을 접수하고 해당 원천 수집기를 실행합니다.
     *
     * <p>같은 원천의 진행 중인 요청이 있으면 409({@link ApiException#stateConflict()})로 거절합니다.
     * {@link Source#MYHOME}과 {@link Source#LH}는 서로도 같은 원천으로 봅니다. 요청 등록이 커밋된 뒤 실행권을 받아
     * 수집은 전용 스레드에서 진행하므로, 이 메서드는 등록·실행권 획득까지만 수행하고
     * 정상 종료 시 {@code finish}, 예외 발생 시 {@code fail}로 상태를 마감합니다.
     *
     * @param administratorId 요청한 관리자 회원 ID
     * @param request         수집 대상 원천이 담긴 요청
     * @throws IllegalArgumentException {@code request} 또는 {@code request.source()}가 null일 때
     * @throws ApiException             같은 원천의 수집 요청이 이미 진행 중일 때(409)
     */
    public void request(long administratorId, SyncRequest request) {
        if (request == null || request.source() == null) {
            throw new IllegalArgumentException("수집 원천이 필요합니다.");
        }
        runQueued(request.source(), administratorId);
    }

    /** 원천이 이번 실행에서 수행할 단계입니다. 접수와 기동 복구가 함께 씁니다. */
    private Set<Stage> stagesOf(Source source) {
        return switch (source) {
            case APPLYHOME -> remainingSyncEnabled ? APPLYHOME_STAGES : Set.of(Stage.APPLYHOME_MAIN);
            case MYHOME, LH -> Set.of(Stage.LH_NEW);
            case LH_PRESUBSCRIPTION -> Set.of(Stage.LH_PRESUBSCRIPTION);
        };
    }

    /** 발급받은 실행권으로 원천의 수집 Job을 실행합니다. */
    private void collect(Source source, ManualImportRun run) {
        Scope scope = new Scope("수동-" + source.name(), null, null, DEFAULT_REGIONS);
        switch (source) {
            case APPLYHOME -> runApplyHome(run, scope);
            case MYHOME, LH -> lhSyncJob.syncWithEvidence(run, scope, List.of());
            case LH_PRESUBSCRIPTION -> lhPresubscriptionCollector.syncWithEvidence(run, scope, List.of());
        }
    }

    /**
     * 큐에 요청을 등록·커밋하고 실행권을 얻은 뒤 수집은 전용 스레드에 맡깁니다.
     *
     * <p>등록이나 실행권 획득에 실패하면 409({@link ApiException#stateConflict()})를 던집니다.
     * 수집 실행 중 예외가 발생하면 실행 스레드가 {@code queue.fail}로 실패를 기록합니다.
     *
     * @param source          큐에 등록할 원천
     * @param administratorId 요청한 관리자 회원 ID
     * @throws ApiException 같은 원천의 요청이 이미 진행 중이거나 실행권을 얻지 못했을 때(409)
     */
    private void runQueued(Source source, long administratorId) {
        OffsetDateTime startedAt = OffsetDateTime.now(clock);
        long requestId = queue.enqueue(source, administratorId, startedAt)
            .orElseThrow(ApiException::stateConflict);
        ManualImportRun run = queue.start(requestId, stagesOf(source), startedAt)
            .orElseThrow(ApiException::stateConflict);
        try {
            executor.execute(() -> runAndFinish(requestId, run, source));
        } catch (RuntimeException ex) {
            queue.fail(requestId, OffsetDateTime.now(clock));
            throw ex;
        }
    }

    /** 수집 실행권으로 수집을 수행하고 종료 상태를 기록합니다. 예외는 실패 기록 뒤에 남깁니다. */
    private void runAndFinish(long requestId, ManualImportRun run, Source source) {
        try {
            collect(source, run);
            finishOrWarn(requestId, run);
        } catch (RuntimeException ex) {
            queue.fail(requestId, OffsetDateTime.now(clock));
            LOG.error("수동 수집 실패 requestId={}", requestId, ex);
            return;
        }
        fillMissingCoordinates(source);
    }

    /** 종료 상태를 기록한 뒤에 실행해 좌표 변환의 지연이나 실패가 수집 결과를 바꾸지 않게 합니다(#256). */
    private void fillMissingCoordinates(Source source) {
        if (source == Source.APPLYHOME) {
            cheongyakHomeSyncJob.fillMissingCoordinates();
        }
    }

    private void finishOrWarn(long requestId, ManualImportRun run) {
        if (queue.finish(run, OffsetDateTime.now(clock)).isEmpty()) {
            LOG.warn("수동 수집 종료 상태를 확정하지 못했습니다. requestId={}", requestId);
        }
    }

    /**
     * 이전 인스턴스의 강제 종료 등으로 {@code RUNNING}에 고착된 요청을 {@code FAILED}로 정리합니다.
     * 이 인스턴스가 기동된 시점보다 먼저 시작한 요청만 정리하므로, 기동 이후에 시작한 요청
     * (다른 인스턴스가 정상 실행 중일 수 있음)은 건드리지 않습니다.
     * 현재 배포는 단일 인스턴스를 전제합니다. 다중 인스턴스(롤링 배포)에서는 그보다 먼저 시작해
     * 아직 실행 중인 다른 인스턴스의 요청이나 시계가 느린 노드의 새 요청이 정리될 수 있습니다.
     *
     * @return 이번 정리로 실패 처리한 요청 수
     */
    public int failStaleRunning() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        int failed = 0;
        for (Long requestId : queue.findRunningStartedBefore(startupAt, 10)) {
            if (queue.fail(requestId, now)) {
                LOG.warn("이전 실행에서 RUNNING으로 남은 수동 수집 요청을 FAILED로 정리했습니다. requestId={}", requestId);
                failed++;
            }
        }
        return failed;
    }

    /**
     * 프로세스 종료 등으로 {@code QUEUED}에 남은 요청을 다시 실행합니다.
     * 실행권은 기존 {@code QUEUED} 행을 조건부로 {@code RUNNING}으로 바꾸는 {@code start}로 얻으며,
     * 이미 다른 경로가 시작한 요청은 건너뜁니다.
     *
     * @return 이번 복구로 실행한 요청 수
     */
    public int recoverQueued() {
        int recovered = 0;
        for (var queued : queue.findQueued(10)) {
            ManualImportRun run = queue.start(queued.requestId(), stagesOf(queued.source()), OffsetDateTime.now(clock))
                .orElse(null);
            if (run == null) {
                continue;
            }
            try {
                collect(queued.source(), run);
                finishOrWarn(queued.requestId(), run);
                recovered++;
            } catch (RuntimeException ex) {
                queue.fail(queued.requestId(), OffsetDateTime.now(clock));
                LOG.error("대기 중이던 수동 수집 복구 실패 requestId={}", queued.requestId(), ex);
                continue;
            }
            fillMissingCoordinates(queued.source());
        }
        return recovered;
    }

    private void runApplyHome(ManualImportRun run, Scope scope) {
        cheongyakHomeSyncJob.syncWithEvidence(run, Stage.APPLYHOME_MAIN, scope, List.of());
        if (remainingSyncEnabled) {
            cheongyakHomeSyncJob.syncWithEvidence(run, Stage.APPLYHOME_REMAINING, scope, List.of());
            cheongyakHomeSyncJob.syncWithEvidence(run, Stage.APPLYHOME_OPTIONAL, scope, List.of());
        }
    }

    /** 재시작 직후 이전 인스턴스가 남긴 {@code RUNNING}을 정리하고 남은 {@code QUEUED} 요청을 복구합니다. */
    @EventListener(ApplicationReadyEvent.class)
    void recoverQueuedOnStartup() {
        try {
            executor.execute(() -> {
                failStaleRunning();
                recoverQueued();
            });
        } catch (RuntimeException ex) {
            LOG.warn("기동 시 대기 요청 복구를 맡기지 못했습니다.", ex);
        }
    }

    /**
     * 수동 수집 요청 DTO입니다.
     *
     * @param source 수집 대상 원천
     */
    public record SyncRequest(Source source) {
    }

    /**
     * 수동 수집 대상 원천입니다.
     */
    public enum Source {
        APPLYHOME, MYHOME, LH, LH_PRESUBSCRIPTION
    }
}
