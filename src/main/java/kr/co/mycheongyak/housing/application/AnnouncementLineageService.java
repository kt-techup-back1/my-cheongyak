package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.CorrectionIncidentKey;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

import java.util.List;

// TODO(김한욱, #295): 정정 공고 추적의 실패·경계 분기 테스트를 보강합니다.
@Service
public class AnnouncementLineageService {
    private final AnnouncementLineageRepository lineage;

    private final AnnouncementRepository announcements;
    private final CorrectionOutbox outbox;
    private final AnnouncementImportService imports;

    AnnouncementLineageService(AnnouncementLineageRepository lineage, AnnouncementRepository announcements,
                               CorrectionOutbox outbox, AnnouncementImportService imports) {
        this.lineage = lineage;
        this.announcements = announcements;
        this.outbox = outbox;
        this.imports = imports;
    }

    public boolean link(String source, String region, long previousId, long replacementId) {
        try {
            return lineage.link(source, region, previousId, replacementId);
        } catch (AnnouncementLineageRepository.LineageConflictException ex) {
            throw ApiException.stateConflict();
        }
    }

    /** 수동 수집의 계보 쓰기를 요청 실행권과 같은 트랜잭션에서 검증합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean link(ManualImportRun run, ManualImportRun.Stage stage, String source,
                        String region, long previousId, long replacementId) {
        return imports.withExecution(run, stage, source, () -> link(source, region, previousId, replacementId));
    }

    public List<Long> findAncestry(long announcementId) {
        return List.copyOf(lineage.findAncestry(announcementId));
    }

    /** 원천 동일성을 확인한 호출자는 대상 ID를 유지하며 보강과 키 승격을 같은 트랜잭션에서 수행합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void promoteConfirmedLh(long announcementId, String region, String panId, PrimarySource source,
                                   AnnouncementImportService.SourceKey key) {
        lineage.lockPromotion(announcementId);
        for (String alias : source.aliases()) {
            var match = announcements.findBySourceAndHouseManageNoAndNoticeNo(alias, key.houseManageNo(), key.noticeNo());
            if (match.isPresent() && match.get().id() != announcementId) {
                throw ApiException.stateConflict();
            }
        }
        if (announcements.promoteLh(announcementId, region, panId, source.persistedName(), key.houseManageNo(), key.noticeNo()) == 1) {
            return;
        }
        var existing = announcements.findBySourceAndHouseManageNoAndNoticeNo(source.persistedName(), key.houseManageNo(), key.noticeNo());
        if (existing.isEmpty() || existing.get().id() != announcementId
                || !region.equals(existing.get().region()) || !panId.equals(existing.get().lhPanId())) {
            throw ApiException.stateConflict();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void promoteConfirmedLh(ManualImportRun run, ManualImportRun.Stage stage, long announcementId,
                                   String region, String panId, PrimarySource source, AnnouncementImportService.SourceKey key) {
        imports.withExecution(run, stage, source.persistedName(), () -> {
            promoteConfirmedLh(announcementId, region, panId, source, key);
            return null;
        });
    }

    /** 수집기는 수집과 같은 트랜잭션에서 확정 근거를 저장합니다. 소비자는 커밋 이후 별도 저장을 시작합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publishConfirmedCorrection(ConfirmedCorrection correction) {
        recordCorrection(correction, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishConfirmedCorrection(ManualImportRun run, ManualImportRun.Stage stage, String source,
                                           ConfirmedCorrection correction) {
        imports.withExecution(run, stage, source, () -> {
            recordCorrection(correction, source);
            return null;
        });
    }

    private void recordCorrection(ConfirmedCorrection correction, String source) {
        var current = announcements.lockCurrentForCorrection(correction.announcementId()).orElseThrow(ApiException::resourceNotFound);
        if ((source != null && !source.equals(current.source())) || current.revision() != correction.revision()
                || current.supersededByAnnouncementId() != null) {
            throw ApiException.stateConflict();
        }
        outbox.record(correction);
    }

    public record ConfirmedCorrection(long announcementId, long revision, boolean lineageLinked,
                                      String evidenceAuthority, String evidenceReference,
                                      boolean scheduleChanged, List<ChangeCategory> categories, String summary) {
        public ConfirmedCorrection {
            CorrectionIncidentKey.requireCanonical(evidenceAuthority);
            CorrectionIncidentKey.requireCanonical(evidenceReference);
            categories = categories == null ? null : List.copyOf(categories);
        }
    }

    public enum ChangeCategory { SCHEDULE, PRICE, SUPPLY_VOLUME, ELIGIBILITY, OTHER }

    // TODO(강영훈, #162): 청약홈 원천 식별자를 하나로 정한 뒤 "청약홈"·"CHEONGYAKHOME" 별칭 방어를 정리합니다.
    public enum PrimarySource {
        APPLYHOME("청약홈"), CHEONGYAKHOME("CHEONGYAKHOME"), MYHOME("MYHOME");

        private final String persistedName;

        PrimarySource(String persistedName) {
            this.persistedName = persistedName;
        }

        public String persistedName() {
            return persistedName;
        }

        private List<String> aliases() {
            return this == MYHOME ? List.of(persistedName) : List.of("청약홈", "CHEONGYAKHOME");
        }
    }
}
