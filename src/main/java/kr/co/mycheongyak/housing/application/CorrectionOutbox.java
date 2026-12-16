package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.CorrectionIncidentKey;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ChangeCategory;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ConfirmedCorrection;
import kr.co.mycheongyak.housing.persistence.CorrectionIncidentOutboxRepository;
import kr.co.mycheongyak.housing.persistence.CorrectionIncidentOutboxRepository.Entry;
import kr.co.mycheongyak.housing.persistence.CorrectionIncidentOutboxRepository.Payload;
import kr.co.mycheongyak.housing.persistence.CorrectionIncidentOutboxRepository.State;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

/** 정정 작업을 저장하고 사건 버전과 임대 토큰으로 소비자 실행권을 확인합니다. */
@Service
public class CorrectionOutbox {
    private final CorrectionIncidentOutboxRepository repository;

    CorrectionOutbox(CorrectionIncidentOutboxRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ConfirmedCorrection event) {
        List<String> categories = event.categories() == null ? null : event.categories().stream()
                .map(Enum::name).distinct().sorted().toList();
        var incoming = new Payload(event.announcementId(), event.revision(), event.evidenceAuthority(),
                event.evidenceReference(), event.lineageLinked(), event.scheduleChanged(), categories, event.summary());
        String key = CorrectionIncidentKey.fromEvidence(incoming.authority(), incoming.reference());
        if (repository.insert(key, incoming)) {
            return;
        }

        Entry current = repository.lockByKey(key);
        if (current.state() == State.CONFLICT) {
            return;
        }
        Payload stored = current.payload();
        if (stored.announcementId() != incoming.announcementId()) {
            repository.markConflict(current.id());
            return;
        }
        Payload enriched = enrich(stored, incoming);
        if (!enriched.equals(stored)) {
            repository.replace(current, enriched);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claimNextPending(Duration lease) {
        long millis = lease.toMillis();
        if (millis <= 0) {
            throw new IllegalArgumentException("정정 작업 임대 시간이 0보다 커야 합니다.");
        }
        return repository.claim(UUID.randomUUID(), millis).map(row ->
                new Claim(row.id(), row.revisionSeq(), row.leaseToken(), row.leaseUntil(), event(row.payload())));
    }

    /** 호출자의 회원별 쓰기 트랜잭션이 끝날 때까지 잠금을 유지합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ConfirmedCorrection> lockClaim(Claim claim) {
        return lockCurrent(claim).map(row -> event(row.payload()));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean completeIfUnchanged(Claim claim) {
        var current = lockCurrent(claim);
        if (current.isEmpty()) {
            return false;
        }
        repository.markProcessed(current.get().id());
        return true;
    }

    private Optional<Entry> lockCurrent(Claim claim) {
        // 잠금 대기 중 만료된 토큰의 쓰기도 막도록 시간을 잠근 다음 읽습니다.
        return repository.lockById(claim.id()).filter(row ->
                row.state() == State.PROCESSING && row.revisionSeq() == claim.revisionSeq()
                        && row.leaseToken().equals(claim.leaseToken())
                        && row.leaseUntil().isAfter(repository.databaseNow()));
    }

    private static Payload enrich(Payload stored, Payload incoming) {
        String summary = stored.summary();
        if (incoming.summary() != null && (summary == null
                || incoming.announcementRevision() > stored.announcementRevision()
                || (incoming.announcementRevision() == stored.announcementRevision()
                    && incoming.lineageLinked() && !stored.lineageLinked()))) {
            summary = incoming.summary();
        }
        return new Payload(stored.announcementId(), Math.max(stored.announcementRevision(), incoming.announcementRevision()),
                stored.authority(), stored.reference(), stored.lineageLinked() || incoming.lineageLinked(),
                stored.scheduleChanged() || incoming.scheduleChanged(), union(stored.categories(), incoming.categories()), summary);
    }

    private static List<String> union(List<String> first, List<String> second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        var names = new TreeSet<>(first);
        names.addAll(second);
        return List.copyOf(names);
    }

    private static ConfirmedCorrection event(Payload value) {
        return new ConfirmedCorrection(value.announcementId(), value.announcementRevision(), value.lineageLinked(),
                value.authority(), value.reference(), value.scheduleChanged(), value.categories() == null ? null
                        : value.categories().stream().map(ChangeCategory::valueOf).toList(), value.summary());
    }

    public record Claim(long id, long revisionSeq, UUID leaseToken, OffsetDateTime leaseUntil, ConfirmedCorrection event) {
    }
}
