package kr.co.mycheongyak.integration.sync.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.cheongyakhome.AnnouncementSyncJob;
import kr.co.mycheongyak.integration.lh.LhAnnouncementSyncJob;
import kr.co.mycheongyak.integration.lhpresubscription.LhPresubscriptionSyncJob;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

/**
 * 관리자 수동 수집 요청과 원천 실행의 시작점입니다.
 *
 * <h2>왜 필요한가</h2>
 * 정기 수집 외에 관리자가 원천별 공고 수집을 즉시 실행할 수 있어야 하며,
 * 같은 원천의 중복 실행을 막고 실행 증거를 남기기 위함입니다(07 MVP 구현명세 §1·§4, #189).
 *
 * <h2>책임과 하지 않는 일</h2>
 * {@code ManualAnnouncementSyncController}의 요청을 받아 {@link AnnouncementSyncQueue}에
 * 요청을 등록·커밋한 뒤 해당 원천의 수집 Job을 실행하고 종료 상태를 기록합니다.
 * 외부 HTTP 통신 중에는 DB 트랜잭션을 열지 않으며(각 큐 메서드가 독립 트랜잭션으로 커밋),
 * 실제 페이지 조회·변환·DB 저장은 각 원천의 SyncJob과 {@code AnnouncementImportService}가 맡습니다.
 *
 * <h2>원천별 처리</h2>
 * <ul>
 *   <li>{@link Source#APPLYHOME}: 큐에 등록 후 {@link Stage#APPLYHOME_MAIN} 실행권으로 청약홈 수집 Job 실행</li>
 *   <li>{@link Source#MYHOME}: 큐에 등록 후 {@link Stage#MYHOME_MAIN}·{@link Stage#LH_NEW} 실행권으로 LH 수집 Job 실행</li>
 *   <li>{@link Source#LH}: LH 일반 공고 수집 Job 직접 실행</li>
 *   <li>{@link Source#LH_PRESUBSCRIPTION}: LH 사전청약 공고 수집 Job 직접 실행</li>
 * </ul>
 *
 * <h2>합의 필요 · 주의</h2>
 * 현재 DB {@code announcement_sync_request.source} 제약은 {@code APPLYHOME}·{@code MYHOME}만 허용합니다.
 * {@link Source#LH}와 {@link Source#LH_PRESUBSCRIPTION}을 큐로 관리하려면 DB 스키마·OpenAPI 계약 변경을
 * 담당자와 합의해야 합니다. 또한 마이홈 주 수집기 연결 전까지 {@link Source#MYHOME} 실행은 LH 단계만 수행합니다.
 */
@Service
public class ManualAnnouncementSyncService {
    private static final Set<String> DEFAULT_REGIONS = Set.of("서울", "경기");

    private final AnnouncementSyncQueue queue;
    private final AnnouncementSyncJob cheongyakHomeSyncJob;
    private final LhAnnouncementSyncJob lhSyncJob;
    private final LhPresubscriptionSyncJob lhPresubscriptionSyncJob;
    private final Clock clock;

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     *
     * @param queue                    수동 수집 요청 큐
     * @param cheongyakHomeSyncJob     청약홈 수집 Job
     * @param lhSyncJob                LH 일반 공고 수집 Job
     * @param lhPresubscriptionSyncJob LH 사전청약 공고 수집 Job
     * @param clock                    요청·종료 시각 기준 시계
     */
    @Autowired
    public ManualAnnouncementSyncService(AnnouncementSyncQueue queue,
                                         AnnouncementSyncJob cheongyakHomeSyncJob,
                                         LhAnnouncementSyncJob lhSyncJob,
                                         LhPresubscriptionSyncJob lhPresubscriptionSyncJob,
                                         Clock clock) {
        this.queue = queue;
        this.cheongyakHomeSyncJob = cheongyakHomeSyncJob;
        this.lhSyncJob = lhSyncJob;
        this.lhPresubscriptionSyncJob = lhPresubscriptionSyncJob;
        this.clock = clock;
    }

    /**
     * 관리자 수동 수집 요청을 접수하고 해당 원천 수집기를 실행합니다.
     *
     * <p>큐를 쓰는 원천({@link Source#APPLYHOME}, {@link Source#MYHOME})은 진행 중인 요청이 있으면
     * 409({@link ApiException#stateConflict()})로 거절합니다. 요청 등록이 커밋된 뒤 실행권을 받아
     * 수집기를 실행하고, 정상 종료 시 {@code finish}, 예외 발생 시 {@code fail}로 상태를 마감합니다.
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
        Source source = request.source();
        Scope scope = new Scope("수동-" + source.name(), null, null, DEFAULT_REGIONS);
        switch (source) {
            case APPLYHOME -> runQueued(source, administratorId, Set.of(Stage.APPLYHOME_MAIN),
                run -> cheongyakHomeSyncJob.syncWithEvidence(run, scope, List.of()));
            case MYHOME -> runQueued(source, administratorId, Set.of(Stage.MYHOME_MAIN, Stage.LH_NEW),
                run -> lhSyncJob.syncWithEvidence(run, scope, List.of()));
            case LH -> lhSyncJob.syncWithEvidence(scope, List.of());
            case LH_PRESUBSCRIPTION -> lhPresubscriptionSyncJob.syncWithEvidence(scope, List.of());
        }
    }

    /**
     * 큐에 요청을 등록·커밋하고 실행권을 얻어 수집기를 실행한 뒤 종료 상태를 기록합니다.
     *
     * <p>등록이나 실행권 획득에 실패하면 409({@link ApiException#stateConflict()})를 던지며,
     * 수집기 실행 중 런타임 예외가 발생하면 {@code queue.fail}로 실패를 기록한 뒤 예외를 그대로 전파합니다.
     *
     * @param source          큐에 등록할 원천
     * @param administratorId 요청한 관리자 회원 ID
     * @param stages          이번 실행에 포함할 단계 집합
     * @param runner          발급받은 실행권으로 실제 수집을 수행할 함수
     * @throws ApiException 같은 원천의 요청이 이미 진행 중이거나 실행권을 얻지 못했을 때(409)
     */
    private void runQueued(Source source, long administratorId, Set<Stage> stages,
                           java.util.function.Consumer<ManualImportRun> runner) {
        OffsetDateTime startedAt = OffsetDateTime.now(clock);
        long requestId = queue.enqueue(source, administratorId, startedAt)
            .orElseThrow(ApiException::stateConflict);
        ManualImportRun run = queue.start(requestId, stages, startedAt)
            .orElseThrow(ApiException::stateConflict);
        try {
            runner.accept(run);
            queue.finish(run, OffsetDateTime.now(clock));
        } catch (RuntimeException ex) {
            queue.fail(requestId, OffsetDateTime.now(clock));
            throw ex;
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
        APPLYHOME, LH, LH_PRESUBSCRIPTION, MYHOME
    }
}
