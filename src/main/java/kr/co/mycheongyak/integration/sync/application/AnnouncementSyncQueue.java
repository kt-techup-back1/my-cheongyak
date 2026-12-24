package kr.co.mycheongyak.integration.sync.application;

import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.ManualImportRun.Stage;
import kr.co.mycheongyak.integration.sync.persistence.AnnouncementSyncRequest;
import kr.co.mycheongyak.integration.sync.persistence.AnnouncementSyncRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class AnnouncementSyncQueue {
    private final AnnouncementSyncRequestRepository requests;

    AnnouncementSyncQueue(AnnouncementSyncRequestRepository requests) {
        this.requests = requests;
    }

    /** 재시작 뒤에도 대기 요청을 찾습니다. 실제 실행권은 start의 조건부 갱신으로 얻습니다. */
    public List<QueuedRequest> findQueued(int limit) {
        return requests.findQueued(PageRequest.ofSize(limit)).stream()
                .map(row -> new QueuedRequest(row.id(), ManualAnnouncementSyncService.Source.valueOf(row.source().name())))
                .toList();
    }

    public record QueuedRequest(long requestId, ManualAnnouncementSyncService.Source source) { }

    /** 오래 걸리는 작업을 운영자가 확인할 수 있게 합니다. 시간 초과만으로 실행권을 넘기지 않습니다. */
    public List<Long> findLongRunning(OffsetDateTime cutoff, int limit) {
        return requests.findLongRunning(cutoff, PageRequest.ofSize(limit));
    }

    /** 기동 정리 전용입니다. 이 인스턴스가 기동되기 전에 시작한 RUNNING만 조회합니다. */
    public List<Long> findRunningStartedBefore(OffsetDateTime cutoff, int limit) {
        return requests.findRunningStartedBefore(cutoff, PageRequest.ofSize(limit));
    }

    @Transactional
    public Optional<Long> enqueue(ManualAnnouncementSyncService.Source source, long administratorId, OffsetDateTime at) {
        return requests.enqueue(AnnouncementSyncRequest.Source.valueOf(source.name()), administratorId, at);
    }

    @Transactional
    public Optional<ManualImportRun> start(long requestId, Set<Stage> stages, OffsetDateTime at) {
        var request = requests.findById(requestId);
        if (request.isEmpty()) {
            return Optional.empty();
        }
        Set<Stage> manifest = Set.copyOf(stages);
        if (!accepts(request.get().source(), manifest)) {
            throw new IllegalArgumentException("요청 원천과 수집 범위가 일치해야 합니다.");
        }
        UUID token = UUID.randomUUID();
        if (requests.start(requestId, at, token) != 1) {
            return Optional.empty();
        }
        for (Stage stage : manifest) {
            requests.addStage(requestId, stage.name());
        }
        return Optional.of(new ManualImportRun(requestId, token));
    }

    /** 원천의 주 단계가 있고 다른 원천의 단계가 섞이지 않아야 합니다. */
    private static boolean accepts(AnnouncementSyncRequest.Source source, Set<Stage> manifest) {
        return switch (source) {
            case APPLYHOME -> manifest.contains(Stage.APPLYHOME_MAIN)
                    && Set.of(Stage.APPLYHOME_MAIN, Stage.APPLYHOME_REMAINING, Stage.APPLYHOME_OPTIONAL)
                            .containsAll(manifest);
            // 마이홈 본 수집이 보류 중인 동안 MYHOME 요청은 LH_NEW만으로 시작할 수 있습니다.
            case MYHOME -> (manifest.contains(Stage.MYHOME_MAIN) || manifest.contains(Stage.LH_NEW))
                    && Set.of(Stage.MYHOME_MAIN, Stage.LH_NEW, Stage.LH_DETAIL, Stage.LH_SUPPLY)
                            .containsAll(manifest);
            case LH -> manifest.contains(Stage.LH_NEW)
                    && Set.of(Stage.LH_NEW, Stage.LH_DETAIL, Stage.LH_SUPPLY).containsAll(manifest);
            case LH_PRESUBSCRIPTION -> manifest.equals(Set.of(Stage.LH_PRESUBSCRIPTION));
        };
    }

    /** 호출자는 계획된 실행의 종료를 선언합니다. 실행 중 또는 보강의 증거 미확정이면 종료를 유보합니다. */
    @Transactional
    public Optional<Completion> finish(ManualImportRun run, OffsetDateTime at) {
        if (requests.lockRunning(run.requestId(), run.token(), at).isEmpty()) {
            return Optional.empty();
        }
        var stages = requests.findStageEvidence(run.requestId()).stream()
                .map(row -> new StageResult(Stage.valueOf(row.getStage()), row.getStarted(), row.getOutcome())).toList();
        if (stages.isEmpty() || stages.stream().anyMatch(row ->
                row.outcome() == null && (row.started() || !row.stage().required()))) {
            return Optional.empty();
        }
        Completion status = stages.stream().anyMatch(row -> row.stage().required() && !"COMPLETE".equals(row.outcome()))
                ? Completion.FAILED : Completion.COMPLETED;
        return requests.finish(run.requestId(), run.token(), status.name(), at) == 1
                ? Optional.of(status) : Optional.empty();
    }

    public enum Completion { COMPLETED, FAILED }

    private record StageResult(Stage stage, boolean started, String outcome) { }

    /** 장애 복구에는 기존 워커 종료 확인이 필요합니다. 같은 요청 ID를 재사용하지 않습니다. */
    @Transactional
    public boolean fail(long requestId, OffsetDateTime at) {
        return requests.fail(requestId, at) == 1;
    }
}
