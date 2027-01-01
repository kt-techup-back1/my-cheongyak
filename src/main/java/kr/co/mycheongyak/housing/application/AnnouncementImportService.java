package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ChangeCategory;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ConfirmedCorrection;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatch;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.ManualImportFence;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeMissingField;
import kr.co.mycheongyak.housing.persistence.NoticeQuantity;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSchedule;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupply;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 수집기가 정리해 넘긴 공고 묶음(batch)을 DB에 저장하고 공고 상태를 바꾸는 서비스입니다. 담당: 강영훈.
 * {@link #apply}의 실행 증거 저장·공고별 upsert 연결은 #64, 누락·취소 처리는 #65입니다.
 *
 * <h2>왜 수집기와 저장을 나눴나요?</h2>
 * <pre>
 *   [integration.cheongyakhome]                          [housing.application]
 *   CheongyakHomeClient(외부 API 호출)                    AnnouncementImportService.apply(batch)
 *     → CheongyakHomeMapper(원천 응답 → 정규화 record)  →   → 공고 단위 트랜잭션으로 저장·상태 전이
 *     → AnnouncementSyncJob(범위·페이지·완전성 증거)          → SyncResult(건수 요약)
 * </pre>
 * 외부 통신은 느리고 실패할 수 있습니다. 통신과 DB 쓰기를 한 트랜잭션에 섞으면 DB 연결을 오래 잡고, 일부 실패 시
 * 무엇이 저장됐는지 알기 어렵습니다. 그래서 수집기는 "검증된 입력 + 증거"만 만들고, 공고 도메인이 저장과 상태 전이를 책임집니다.
 *
 * <h2>공고 상태 전이 규칙(ERD 상태도)</h2>
 * <pre>
 *   (최초 수집 성공)            → ACTIVE
 *   ACTIVE → MISSING_UNCONFIRMED : 같은 조회 범위의 전체 페이지를 정상 수집했는데 이 공고만 빠짐
 *   MISSING_UNCONFIRMED → ACTIVE : 같은 원천 키로 다시 정상 수신(재등장)
 *   ACTIVE·MISSING → CANCELED_CONFIRMED : 공고 전체에 대한 공식 취소 근거를 확인
 *   부분 실패·수집 장애·범위 변경 → 상태를 바꾸지 않고 기존 데이터 유지
 * </pre>
 * <ul>
 *   <li><b>왜 "빠졌다"고 바로 지우지 않나요?</b> API 장애나 페이지 누락 때문에 안 보였을 수도 있습니다. 공고를 지우거나
 *       취소로 바꾸면 사용자가 신청 가능한 공고를 놓칩니다. 그래서 완전 수집 증거가 있을 때만 "미확인"으로 둡니다.</li>
 *   <li><b>왜 취소는 공식 근거가 있어야 하나요?</b> 근거 없는 취소 표시는 실제 접수 중인 공고를 숨기는 결과가 됩니다.
 *       DB도 V2 마이그레이션의 CHECK 제약으로 근거 없는 CANCELED_CONFIRMED 저장을 거부합니다.</li>
 *   <li><b>취소 후 단순 재등장</b>, <b>특정 공급만 취소</b>(entireNotice=false)는 공고 전체 상태를 바꾸지 않습니다.</li>
 * </ul>
 *
 * <h2>중복 수집과 버전</h2>
 * 같은 응답을 두 번 적용해도 ID와 revision이 그대로여야 합니다(멱등성). 이때는 last_seen_at만 갱신합니다.
 * 날짜 정정이나 상태 전이처럼 의미 있는 변경은 revision을 올리되 일정 ID는 유지합니다. 화면과 자격 분석은 revision 차이로 갱신 여부를 압니다.
 */
@Service
public class AnnouncementImportService {
    private static final Logger LOG = LoggerFactory.getLogger(AnnouncementImportService.class);

    /**
     * V2 announcement_confirmed_cancellation_evidence의 officialUrl 패턴과 동일함.
     * {@code ^https?://[^[:space:]]+$}(대소문자 무시). 무효 URL은 DB CHECK 전에 false로 건너뜀.
     */
    private static final Pattern OFFICIAL_CANCELLATION_URL =
            Pattern.compile("^https?://\\S+$", Pattern.CASE_INSENSITIVE);

    /** notice_complex.latitude·longitude numeric(9,6) 소수 자릿수(V3). */
    private static final int COORDINATE_SCALE = 6;

    /**
     * 신생아 특별공급 자동 등록을 허용하는 최초 모집공고일(ERD 2절).
     */
    private static final LocalDate NEWBORN_AUTO_REGISTER_FROM = LocalDate.of(2026, 6, 15);

    /**
     * 원천 수량 필드 → 공급 유형. YOUTH·ETC는 공식 대조 전 자동 등록하지 않음(ERD 2절).
     */
    private static final Map<String, String> SOURCE_FIELD_TO_SUPPLY_TYPE = Map.of(
        "SUPLY_HSHLDCO", "GENERAL",
        "LFE_FRST_HSHLDCO", "FIRST_TIME_BUYER",
        "NWWDS_HSHLDCO", "NEWLYWED",
        "MNYCH_HSHLDCO", "MULTI_CHILD",
        "OLD_PARNTS_SUPORT_HSHLDCO", "ELDERLY_PARENT_SUPPORT",
        "INSTT_RECOMEND_HSHLDCO", "INSTITUTION_RECOMMENDATION",
        "TRANSR_INSTT_ENFSN_HSHLDCO", "RELOCATED_INSTITUTION",
        "NWBB_HSHLDCO", "NEWBORN");

    /**
     * 신생아 검산에 쓰는 독립 특별공급 원천 필드.
     * 합이 {@code SPSPLY_HSHLDCO}(specialHouseholdTotal)와 같아야 NEWBORN을 등록함(ERD 2절).
     */
    private static final List<String> NEWBORN_AUDIT_FIELDS = List.of(
        "LFE_FRST_HSHLDCO",
        "NWWDS_HSHLDCO",
        "MNYCH_HSHLDCO",
        "OLD_PARNTS_SUPORT_HSHLDCO",
        "INSTT_RECOMEND_HSHLDCO",
        "TRANSR_INSTT_ENFSN_HSHLDCO",
        "NWBB_HSHLDCO");

    /**
     * event_key → 원천 날짜 필드. 파싱 실패로 슬롯이 빠진 경우 기존 일정을 지우지 않기 위해 씀.
     */
    /** 정정 사건으로 보는 접수 일정. 계약·당첨 발표는 제외합니다(#236). */
    private static final Set<String> RECEIPT_SCHEDULE_TYPES = Set.of(
            "RECEIPT", "SPECIAL_RECEIPT", "PRIORITY_1_RECEIPT", "PRIORITY_2_RECEIPT");

    private static final Map<String, List<String>> SCHEDULE_SOURCE_DATE_FIELDS = Map.ofEntries(
        Map.entry("RECEIPT", List.of("RCEPT_BGNDE", "RCEPT_ENDDE",
            "SUBSCRPT_RCEPT_BGNDE", "SUBSCRPT_RCEPT_ENDDE")),
        Map.entry("GENERAL_RECEIPT", List.of("GNRL_RCEPT_BGNDE", "GNRL_RCEPT_ENDDE")),
        Map.entry("SPECIAL_RECEIPT", List.of("SPSPLY_RCEPT_BGNDE", "SPSPLY_RCEPT_ENDDE")),
        Map.entry("GENERAL_RANK1_LOCAL", List.of("GNRL_RNK1_CRSPAREA_RCPTDE", "GNRL_RNK1_CRSPAREA_ENDDE")),
        Map.entry("GENERAL_RANK1_PROVINCE", List.of("GNRL_RNK1_ETC_GG_RCPTDE", "GNRL_RNK1_ETC_GG_ENDDE")),
        Map.entry("GENERAL_RANK1_OTHER_AREA", List.of("GNRL_RNK1_ETC_AREA_RCPTDE", "GNRL_RNK1_ETC_AREA_ENDDE")),
        Map.entry("GENERAL_RANK2_LOCAL", List.of("GNRL_RNK2_CRSPAREA_RCPTDE", "GNRL_RNK2_CRSPAREA_ENDDE")),
        Map.entry("GENERAL_RANK2_PROVINCE", List.of("GNRL_RNK2_ETC_GG_RCPTDE", "GNRL_RNK2_ETC_GG_ENDDE")),
        Map.entry("GENERAL_RANK2_OTHER_AREA", List.of("GNRL_RNK2_ETC_AREA_RCPTDE", "GNRL_RNK2_ETC_AREA_ENDDE")),
        Map.entry("WINNER", List.of("PRZWNER_PRESNATN_DE")),
        Map.entry("CONTRACT", List.of("CNTRCT_CNCLS_BGNDE", "CNTRCT_CNCLS_ENDDE")));

    private final AnnouncementRepository announcements;
    private final AnnouncementImportBatchRepository batches;
    private final NoticeComplexRepository complexes;
    private final NoticeHousingModelRepository models;
    private final NoticeSupplyRepository supplies;
    private final NoticeQuantityRepository quantities;
    private final NoticeScheduleRepository schedules;
    /**
     * 공고 단위 트랜잭션용. 같은 클래스 안에서 부르는 메서드의 {@code @Transactional}은 적용되지 않아 직접 감쌉니다.
     */
    private final TransactionTemplate transaction;
    private final ManualImportFence fence;
    private final CorrectionOutbox corrections;
    private final AnnouncementLineageRepository lineage;

    public AnnouncementImportService(AnnouncementRepository announcements, AnnouncementImportBatchRepository batches,
                                     NoticeComplexRepository complexes, NoticeHousingModelRepository models,
                                     NoticeSupplyRepository supplies, NoticeQuantityRepository quantities,
                                     NoticeScheduleRepository schedules, TransactionTemplate transaction) {
        this(announcements, batches, complexes, models, supplies, quantities, schedules, transaction, null, null, null);
    }

    @Autowired
    public AnnouncementImportService(AnnouncementRepository announcements, AnnouncementImportBatchRepository batches,
                                     NoticeComplexRepository complexes, NoticeHousingModelRepository models,
                                     NoticeSupplyRepository supplies, NoticeQuantityRepository quantities,
                                     NoticeScheduleRepository schedules, TransactionTemplate transaction,
                                     ManualImportFence fence, CorrectionOutbox corrections,
                                     AnnouncementLineageRepository lineage) {
        this.fence = fence;
        this.announcements = announcements;
        this.batches = batches;
        this.complexes = complexes;
        this.models = models;
        this.supplies = supplies;
        this.quantities = quantities;
        this.schedules = schedules;
        this.transaction = transaction;
        this.corrections = corrections;
        this.lineage = lineage;
    }

    /** 관리자가 공식 근거로 확인한 공고 전체 취소를 반영합니다. */
    public void confirmCancellation(long administratorId, long announcementId, CancellationConfirmation evidence) {
        if (evidence == null
                || !evidence.entireNotice()
                || !isOfficialCancellationUrl(evidence.officialUrl())
                || NoticeLinks.publicLink(evidence.officialUrl()) == null
                || evidence.publishedOn() == null
                || evidence.publishedOn().isAfter(LocalDate.now(ZoneId.of("Asia/Seoul")))) {
            throw ApiException.invalidRequest();
        }
        String source = announcements.findById(announcementId)
                .orElseThrow(ApiException::resourceNotFound)
                .source();
        Boolean changed = transaction.execute(status -> {
            if (fence != null) {
                fence.lockSource(source);
            }
            Announcement announcement = announcements.findById(announcementId)
                    .orElseThrow(ApiException::resourceNotFound);
            if (!source.equals(announcement.source()) || announcement.supersededByAnnouncementId() != null) {
                throw ApiException.stateConflict();
            }
            if ("CANCELED_CONFIRMED".equals(announcement.sourceStatus())) {
                return false;
            }
            Instant verifiedAt = Instant.now();
            Map<String, Object> evidenceMap = buildCancellationEvidence(
                    announcement, evidence.officialUrl(), evidence.publishedOn(), verifiedAt, administratorId);
            OffsetDateTime changedAt = OffsetDateTime.ofInstant(verifiedAt, ZoneOffset.UTC);
            announcement.applyState("CANCELED_CONFIRMED", evidenceMap, announcement.revision() + 1L, changedAt);
            announcements.save(announcement);
            return true;
        });
        if (Boolean.TRUE.equals(changed)) {
            LOG.info("관리자 공고 전체 취소 확정 announcementId={} administratorId={}", announcementId, administratorId);
        }
    }

    /**
     * 정규화된 공고 묶음을 저장하고 상태를 갱신합니다.
     *
     * <h2>구현 순서 가이드</h2>
     * <ol>
     *   <li>[수집 2] 공고마다 별도 트랜잭션으로 저장합니다. 원천 키(source, houseManageNo, noticeNo)로 기존 공고를 찾고,
     *       없으면 새로 만들고, 있으면 내용 지문(fingerprint)과 상태를 비교해 조회·분석에 의미 있는 변경이 있을 때만
     *       revision을 올립니다. S06 기대값처럼 누락·재등장·정정·공식 취소는 revision이 오르고, 같은 내용 반복·부분 실패는 그대로입니다.
     *       주택형은 model_key, 일정은 event_key로 찾아 기존 ID를 유지합니다(ID가 바뀌면 사용자의 링크·분석 결과가 깨짐).</li>
     *   <li>[수집 3] {@code evidence.outcome}이 COMPLETE이고 조회 범위가 같을 때만, 범위 안 기존 공고 중 이번에 오지 않은 것을
     *       MISSING_UNCONFIRMED로 바꿉니다. PARTIAL·FAILED면 누락 처리를 하지 않습니다.</li>
     *   <li>[수집 3] {@code cancellations} 중 {@code entireNotice=true}이고 근거(URL·공고일·확인 시각)가 있는 것만
     *       CANCELED_CONFIRMED로 바꾸고 cancellation_evidence에 저장합니다.</li>
     *   <li>처리 건수를 {@link SyncResult}로 돌려줍니다.</li>
     * </ol>
     *
     * <h2>작성할 테스트와 완료 기준</h2>
     * {@code AnnouncementSyncTest}(Testcontainers 통합 테스트)에서 {@code fixtures/s06.json}의 단계(최초 수집 → 반복 수집 → 부분 실패 →
     * 중복 → 범위 밖 → 완전 누락 → 재등장 → 날짜 정정 → 부분 취소 → 공식 취소 → 취소 후 재등장)를 순서대로 적용하고,
     * 단계마다 공고 ID·revision·상태·last_seen_at·일정 ID를 DB에서 확인합니다. 현재 기대값은 {@code GuidedFixtureContractTest}가 검사합니다.
     * 참고 문서: ERD 2~4절, {@code docs/TEAM_PREPARATION.md} 공고 수집 행과 S06.
     *
     * @param batch 수집기가 만든 정규화 공고 묶음과 수집 범위·완전성 증거
     * @return 신규·갱신·변경 없음·누락·취소 건수
     */
    public SyncResult apply(AnnouncementBatch batch) {
        return applyWithEvidence(batch).counts();
    }

    /** 정기 배치는 수동 실행에 귀속하지 않습니다. */
    public RecordedSync applyWithEvidence(AnnouncementBatch batch) {
        return applyWithEvidence(batch, null);
    }

    /** 원천 네트워크 호출이 끝난 정규화 배치만 이 진입점에 전달합니다. */
    @Transactional(propagation = Propagation.NEVER)
    public RecordedSync applyWithEvidence(ManualImportRun run, ManualImportRun.Stage stage, AnnouncementBatch batch) {
        UUID writeToken = UUID.randomUUID();
        var manual = new ManualStage(run, stage, writeToken);
        transaction.executeWithoutResult(status -> {
            lockExecution(run, stage, batch.source(), null);
            if (!fence.begin(run.requestId(), stage.name(), writeToken)) {
                throw new ExecutionLost();
            }
        });
        return applyWithEvidence(batch, manual);
    }

    /** 별도로 확인한 계보·승격·정정 근거 쓰기를 요청 실행권과 같은 트랜잭션에 묶습니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    <T> T withExecution(ManualImportRun run, ManualImportRun.Stage stage, String source, Supplier<T> operation) {
        lockExecution(run, stage, source, null);
        return operation.get();
    }

    private void lockExecution(ManualImportRun run, ManualImportRun.Stage stage, String source, UUID writeToken) {
        if (!stage.accepts(source) || !fence.lock(run.requestId(), run.token())
                || !fence.hasStage(run.requestId(), stage.name(), writeToken)) {
            throw new ExecutionLost();
        }
        fence.lockSource(source);
    }

    private <T> T write(AnnouncementBatch batch, ManualStage manual, Supplier<T> operation) {
        return transaction.execute(status -> {
            if (manual != null) {
                lockExecution(manual.run(), manual.stage(), batch.source(), manual.writeToken());
            } else if (fence != null) {
                fence.lockSource(batch.source());
            }
            return operation.get();
        });
    }

    private RecordedSync applyWithEvidence(AnnouncementBatch batch, ManualStage manual) {
        var notices = new ArrayList<RecordedNotice>();
        int inserted = 0;
        int revised = 0;
        int unchanged = 0;
        boolean failed = false;
        Outcome outcome = batch.evidence().outcome();
        for (Notice notice : collapseDuplicateKeys(batch.announcements())) {
            try {
                Outcome effective = outcome == Outcome.COMPLETE && hasSpecialTotalMismatch(notice)
                        ? Outcome.PARTIAL : outcome;
                RecordedNotice saved = write(batch, manual, () -> upsertNotice(
                        batch.source(), notice, batch.observedAt(), effective, outcome == Outcome.COMPLETE));
                notices.add(saved);
                switch (saved.change()) {
                    case INSERTED -> inserted++;
                    case REVISED -> revised++;
                    case UNCHANGED -> unchanged++;
                    case FAILED -> throw new IllegalStateException("실패한 쓰기 결과는 커밋할 수 없습니다.");
                }
            } catch (ExecutionLost ex) {
                throw ex;
            } catch (RuntimeException ex) {
                failed = true;
                notices.add(new RecordedNotice(notice.key(), null, null, Change.FAILED));
                LOG.warn("Skipping failed announcement upsert sourceKey={}", notice.key(), ex);
            }
        }

        int missing = 0;
        AnnouncementBatch recordedBatch = adjustedOutcome(batch, failed);
        try {
            Integer changed = write(batch, manual, () -> markMissing(recordedBatch));
            missing = changed == null ? 0 : changed;
        } catch (ExecutionLost ex) {
            throw ex;
        } catch (RuntimeException ex) {
            failed = true;
            LOG.warn("Skipping failed missing-announcement update source={}", batch.source(), ex);
        }

        int canceled = 0;
        for (Cancellation cancellation : batch.cancellations()) {
            try {
                Boolean changed = write(batch, manual, () -> applyCancellation(batch.source(), cancellation));
                if (Boolean.TRUE.equals(changed)) {
                    canceled++;
                }
            } catch (ExecutionLost ex) {
                throw ex;
            } catch (RuntimeException ex) {
                failed = true;
                LOG.warn("Skipping failed cancellation sourceKey={}", cancellation.key(), ex);
            }
        }
        // 누락·취소 포함 처리 완료 전에는 종료에 사용할 증거를 남기지 않습니다.
        AnnouncementBatch finalBatch = adjustedOutcome(batch, failed);
        Long evidenceId = write(batch, manual, () -> saveExecutionEvidence(finalBatch, manual));
        return new RecordedSync(evidenceId, finalBatch.evidence().outcome(),
                new SyncResult(inserted, revised, unchanged, missing, canceled), notices);
    }

    private static AnnouncementBatch adjustedOutcome(AnnouncementBatch batch, boolean failed) {
        Evidence evidence = batch.evidence();
        if (!failed || evidence.outcome() != Outcome.COMPLETE) {
            return batch;
        }
        return new AnnouncementBatch(batch.source(), batch.scope(), batch.observedAt(),
                new Evidence(Outcome.PARTIAL, evidence.receivedRows(), evidence.distinctKeys(), evidence.expectedRows(),
                        evidence.countBasis(), evidence.pages()), batch.announcements(), batch.cancellations());
    }

    private record ManualStage(ManualImportRun run, ManualImportRun.Stage stage, UUID writeToken) { }

    public static final class ExecutionLost extends IllegalStateException {
        private ExecutionLost() {
            super("수동 수집 실행권 또는 배치 범위가 일치하지 않습니다.");
        }
    }

    /**
     * 배치 안 동일 원천 키는 마지막 공고만 남김. 내용이 같아도·충돌해도 키당 1회만 upsert함.
     */
    private static List<Notice> collapseDuplicateKeys(List<Notice> notices) {
        Map<SourceKey, Notice> lastByKey = new LinkedHashMap<>();
        List<Notice> withoutKey = new ArrayList<>();
        for (Notice notice : notices) {
            SourceKey key = notice.key();
            if (key == null || key.houseManageNo() == null || key.noticeNo() == null) {
                withoutKey.add(notice);
                continue;
            }
            lastByKey.put(key, notice);
        }
        List<Notice> collapsed = new ArrayList<>(lastByKey.values());
        collapsed.addAll(withoutKey);
        return collapsed;
    }

    /**
     * 수집 실행 1회의 범위({@link Scope})와 완전성 증거({@link Evidence})를
     * {@code announcement_import_batch}에 저장함(ERD 2·4절).
     *
     * <p>한 번 기록한 증거는 바꾸지 않음({@link AnnouncementImportBatch}에 변경 메서드 없음).
     */
    private long saveExecutionEvidence(AnnouncementBatch batch, ManualStage manual) {
        Scope scope = batch.scope();
        Evidence evidence = batch.evidence();

        // query_scope: 실행 당시 절대 날짜 범위와 지역 필터. Map.of는 null을 거부해 LinkedHashMap을 씀.
        Map<String, Object> queryScope = new LinkedHashMap<>();
        queryScope.put("from", scope.from() == null ? null : scope.from().toString());
        queryScope.put("to", scope.to() == null ? null : scope.to().toString());
        queryScope.put("regions", List.copyOf(scope.regions()));

        // page_evidence: 페이지별 수신 행 수·성공 여부. COMPLETE/PARTIAL 판단 근거를 남김.
        List<Map<String, Object>> pageEvidence = evidence.pages().stream()
            .map(page -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("page", page.page());
                row.put("receivedRows", page.receivedRows());
                row.put("succeeded", page.succeeded());
                return row;
            })
            .toList();

        return batches.save(new AnnouncementImportBatch(
            batch.source(),
            scope.key(),
            queryScope,
            OffsetDateTime.ofInstant(batch.observedAt(), ZoneOffset.UTC),
            evidence.outcome().name(),
            new AnnouncementImportBatch.Counts(
                evidence.receivedRows(),
                evidence.distinctKeys(),
                evidence.expectedRows(),
                evidence.countBasis()),
            pageEvidence, manual == null ? null : manual.run().requestId(),
            manual == null ? null : manual.stage().name())).id();
    }

    /**
     * 정정공고 등으로 공고 내용이 바뀌었는지 판별하기 위한 내용 지문(SHA-256 16진수)을 생성함(ERD 2절).
     * 실제 정렬·정규화 및 해시 계산은 {@link NoticeFingerprint}에 위임함.
     * <p>
     * 원래라면 클래스명을 CreateFingerPrint 로 하고, 이걸 바로 쓰면 됨
     * 이 함수부터 만들어두고 나중에 쓴 다음, 리팩토링 하면 되기에 남겨둠
     *
     * @param notice 정규화된 공고 1건
     * @return 64자리 SHA-256 16진수 지문 문자열
     */
    String createFingerPrint(Notice notice) {
        return NoticeFingerprint.of(notice);
    }

    /**
     * 공고 1건과 하위 행을 저장함. 호출자가 연 트랜잭션 안에서 실행함(ERD 2절).
     *
     * <p>원천 키로 기존 공고를 찾고, 없으면 신규({@link Change#INSERTED}).
     * 있으면 지문·상태(MISSING 재등장)를 비교해 의미 있는 변경일 때만 revision을 올림({@link Change#REVISED}).
     * 내용·상태가 같으면 {@code last_seen_at}만 갱신함({@link Change#UNCHANGED}).
     * 주택형·일정·공급은 각각 model_key·event_key·type으로 찾아 기존 ID를 유지함.
     *
     * @param source     원천 이름(예: CHEONGYAKHOME)
     * @param notice     정규화된 공고 1건
     * @param observedAt 이번 수집 시각
     * @return 신규·개정·변경 없음 중 하나
     */
    Change upsert(String source, Notice notice, Instant observedAt, Outcome outcome) {
        return upsertNotice(source, notice, observedAt, outcome, outcome == Outcome.COMPLETE).change();
    }

    /**
     * 식별자 통일(#162) 이전 원천값으로 저장된 같은 공고 행을 찾습니다.
     * {@code CHEONGYAKHOME}과 {@code 청약홈}은 같은 원천으로 봅니다. 그 외 원천은 별칭이 없습니다.
     */
    private Optional<Announcement> findByAliasSource(String source, SourceKey key) {
        String alias = aliasSource(source);
        return alias == null
            ? Optional.empty()
            : announcements.findBySourceAndHouseManageNoAndNoticeNo(alias, key.houseManageNo(), key.noticeNo());
    }

    /** 별칭 원천이 있으면 그 값을, 없으면 {@code null}을 돌려줍니다(#162). */
    private static String aliasSource(String source) {
        if ("CHEONGYAKHOME".equals(source)) {
            return "청약홈";
        }
        if ("청약홈".equals(source)) {
            return "CHEONGYAKHOME";
        }
        return null;
    }

    /** 누락 판정 후보를 조회할 때 함께 봐야 하는 별칭 원천값입니다(#162). */
    private static List<String> sourceWithAliases(String source) {
        String alias = aliasSource(source);
        return alias == null ? List.of(source) : List.of(source, alias);
    }

    private RecordedNotice upsertNotice(String source, Notice notice, Instant observedAt, Outcome outcome,
                                        boolean authoritativeFacts) {
        // 지문·DB 저장 전에 지역·일정 type을 저장 계약에 맞춤. event_key는 유지함.
        notice = normalizeForStorage(notice);
        OffsetDateTime seenAt = OffsetDateTime.ofInstant(observedAt, ZoneOffset.UTC);
        SourceKey key = notice.key();

        // 원천 키(UQ)로 같은 공고를 찾음. 없으면 신규 저장.
        Optional<Announcement> existing = announcements.findBySourceAndHouseManageNoAndNoticeNo(
            source, key.houseManageNo(), key.noticeNo());
        if (existing.isEmpty()) {
            // 식별자 통일(#162) 이전 원천값으로 저장된 행도 같은 공고로 봅니다.
            existing = findByAliasSource(source, key);
        }
        // 이미 주 원천(청약홈 등)으로 승격된 LH 공고는 재수집 시 새 행을 만들지 않고 기존 공고를 유지함.
        if (existing.isEmpty() && "LH".equals(source)) {
            Optional<Announcement> promoted = findPromotedLh(notice);
            if (promoted.isPresent()) {
                return recordedNotice(key, promoted.get(), Change.UNCHANGED);
            }
        }
        // 더 최신 관측이 이미 있으면 오래된 배치가 내용을 덮지 않음(다중 인스턴스).
        // 누락 처리 때는 lastSeenAt이 갱신되지 않으므로, MISSING_UNCONFIRMED 상태에서는 updatedAt(누락 전이 시각)과도 비교합니다(#249).
        if (existing.isPresent()) {
            Announcement current = existing.get();
            boolean staleByLastSeen = current.lastSeenAt() != null && seenAt.isBefore(current.lastSeenAt());
            boolean staleByMissing = "MISSING_UNCONFIRMED".equals(current.sourceStatus())
                    && current.updatedAt() != null && seenAt.isBefore(current.updatedAt());
            if (staleByLastSeen || staleByMissing) {
                return recordedNotice(key, current, Change.UNCHANGED);
            }
        }
        if (outcome != Outcome.COMPLETE && existing.isPresent()) {
            notice = preserveKnownModelFacts(notice, existing.get().id());
        }
        notice = enrichDeferralMissingFields(notice);
        // PARTIAL·FAILED는 실제 보존되는 일정·주택형까지 지문에 넣어, 이후 COMPLETE 삭제가 unchanged에 막히지 않게 함.
        Notice fingerprintNotice = notice;
        if (outcome != Outcome.COMPLETE && existing.isPresent()) {
            fingerprintNotice = alignWithPreserved(notice, existing.get().id());
        }
        String fingerprint = NoticeFingerprint.of(fingerprintNotice);
        if (existing.isEmpty()) {
            Announcement created = new Announcement(source, key.houseManageNo(), key.noticeNo());
            applyContent(created, notice, fingerprint);
            recordRegulatedArea(created, notice.regulatedArea());
            created.applyState("ACTIVE", null, 1L, seenAt);
            created.markSeen(seenAt);
            Announcement saved = announcements.save(created);
            // 단지·주택형·공급·수량·일정은 공고 ID가 생긴 뒤에 연결함.
            syncChildren(saved, notice, outcome, authoritativeFacts);
            linkLineageCorrection(source, notice, saved, outcome);
            linkWaitingReplacements(source, saved, outcome);
            return recordedNotice(key, saved, Change.INSERTED);
        }

        Announcement announcement = existing.get();
        boolean contentChanged = !fingerprint.equals(announcement.noticeFingerprint());
        // MISSING_UNCONFIRMED → ACTIVE 재등장만 상태 전이로 봄. 취소 확정 공고는 단순 재등장으로 ACTIVE가 되지 않음(#65).
        boolean reappearedFromMissing = "MISSING_UNCONFIRMED".equals(announcement.sourceStatus());

        boolean regulatedAreaChanged = recordRegulatedArea(announcement, notice.regulatedArea());

        // 판정 지문이 같아도(재등장 포함) COMPLETE면 관계(빈 단지·0 수량·보존 일정 공급 연결)를 다시 맞추고,
        // 그 밖의 결과는 명시 단지만 반영함. 지문 밖 공개 단지·좌표 변경은 조회 revision만 올림(G4-CHATGPT-01·FINAL-01B).
        boolean publicComplexChanged = false;
        // TODO(강영훈, #236): 원천이 비워 둔 핵심 정보가 뒤늦게 채워지면 정정 사건으로 기록합니다.
        //   - MissingField에 SOURCE_OMITTED·COLLECTION_INCOMPLETE·UNPARSEABLE 종류를 추가한 뒤에만 채움을 구분합니다.
        //   - 최초 수집은 기준값입니다. 부분 수집·해석 실패로 비어 있던 값의 채움은 수집 보강이라 기록하지 않습니다.
        List<ChangeCategory> valueChanges = List.of();
        if (canRecordValueChange(announcement, outcome) && contentChanged) {
            valueChanges = detectValueChanges(announcement.id(), notice);
        }
        if (contentChanged) {
            applyContent(announcement, notice, fingerprint);
            syncChildren(announcement, notice, outcome, authoritativeFacts);
        } else if (outcome == Outcome.COMPLETE) {
            publicComplexChanged = syncChildren(announcement, notice, outcome, authoritativeFacts);
        } else if (notice.complexes() != null) {
            var changes = new ComplexChanges();
            syncExplicitComplexes(announcement.id(), notice.complexes(), changes);
            publicComplexChanged = changes.changed;
        }

        if (!contentChanged && !reappearedFromMissing && !publicComplexChanged && !regulatedAreaChanged) {
            announcement.markSeen(seenAt);
            announcements.save(announcement);
            linkLineageCorrection(source, notice, announcement, outcome);
            linkWaitingReplacements(source, announcement, outcome);
            return recordedNotice(key, announcement, Change.UNCHANGED);
        }

        // 내용·상태·공개 단지 정보·규제지역 값 중 하나라도 바뀌면 revision과 updated_at을 함께 올림.
        // 단순 좌표 보강은 정정 사건이 아닙니다. 확인된 일정·분양가·공급 세대수 변경만 Outbox에 기록합니다.
        String nextStatus = reappearedFromMissing ? "ACTIVE" : announcement.sourceStatus();
        announcement.applyState(nextStatus, announcement.cancellationEvidence(),
            announcement.revision() + 1L, seenAt);
        announcement.markSeen(seenAt);
        announcements.save(announcement);
        boolean lineageRecorded = linkLineageCorrection(source, notice, announcement, outcome);
        linkWaitingReplacements(source, announcement, outcome);
        if (!lineageRecorded) {
            recordValueChangeCorrection(announcement, valueChanges);
        }
        return recordedNotice(key, announcement, Change.REVISED);
    }

    /** 전체 수집에서 확인된 값이 바뀐 경우만 정정 사건 후보로 봅니다. */
    private static boolean canRecordValueChange(Announcement announcement, Outcome outcome) {
        return outcome == Outcome.COMPLETE
                && !"CANCELED_CONFIRMED".equals(announcement.sourceStatus())
                && announcement.supersededByAnnouncementId() == null;
    }

    /**
     * 덮어쓰기 전 DB 값과 이번 수집 값을 비교합니다. 이전에 확인된 값이 달라진 항목만 반환합니다.
     * 비어 있던 값이 채워지는 경우는 2단계(채움 기록)에서 다룹니다.
     */
    private List<ChangeCategory> detectValueChanges(long announcementId, Notice notice) {
        var categories = new ArrayList<ChangeCategory>();
        if (receiptScheduleChanged(announcementId, notice)) {
            categories.add(ChangeCategory.SCHEDULE);
        }
        if (confirmedPriceChanged(announcementId, notice)) {
            categories.add(ChangeCategory.PRICE);
        }
        if (confirmedSupplyVolumeChanged(announcementId, notice)) {
            categories.add(ChangeCategory.SUPPLY_VOLUME);
        }
        return List.copyOf(categories);
    }

    private boolean receiptScheduleChanged(long announcementId, Notice notice) {
        Map<String, NoticeSchedule> stored = new HashMap<>();
        for (NoticeSchedule schedule : schedules.findByAnnouncementId(announcementId)) {
            stored.put(schedule.eventKey(), schedule);
        }
        Set<String> incomingKeys = new LinkedHashSet<>();
        for (ScheduleSlot slot : notice.schedules()) {
            if (slot.key() == null || slot.key().isBlank() || !isReceiptSchedule(slot.type())) {
                continue;
            }
            incomingKeys.add(slot.key());
            NoticeSchedule previous = stored.get(slot.key());
            if (previous == null || !hasConfirmedSchedule(previous)) {
                continue;
            }
            if (!Objects.equals(previous.startsOn(), slot.startsOn())
                    || !Objects.equals(previous.endsOn(), slot.endsOn())) {
                return true;
            }
        }
        for (NoticeSchedule previous : stored.values()) {
            if (isReceiptSchedule(previous.type()) && hasConfirmedSchedule(previous)
                    && !incomingKeys.contains(previous.eventKey())
                    && !hasScheduleParseFailure(notice, previous.eventKey())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isReceiptSchedule(String type) {
        return type != null && RECEIPT_SCHEDULE_TYPES.contains(toStoredScheduleType(type));
    }

    private static boolean hasConfirmedSchedule(NoticeSchedule schedule) {
        return schedule.startsOn() != null || schedule.endsOn() != null;
    }

    private boolean confirmedPriceChanged(long announcementId, Notice notice) {
        Map<String, NoticeHousingModel> stored = new HashMap<>();
        for (NoticeHousingModel model : models.findByAnnouncementId(announcementId)) {
            stored.put(model.modelKey(), model);
        }
        for (Model model : notice.models()) {
            if (model.modelKey() == null || model.modelKey().isBlank()) {
                continue;
            }
            NoticeHousingModel previous = stored.get(model.modelKey());
            if (previous == null || previous.topPriceWon() == null) {
                continue;
            }
            if (!Objects.equals(previous.topPriceWon(), model.topPriceWon())) {
                return true;
            }
            stored.remove(model.modelKey());
        }
        for (NoticeHousingModel previous : stored.values()) {
            if (previous.topPriceWon() != null) {
                return true;
            }
        }
        return false;
    }

    private boolean confirmedSupplyVolumeChanged(long announcementId, Notice notice) {
        Map<String, Long> supplyIdsByType = new HashMap<>();
        for (NoticeSupply supply : supplies.findByAnnouncementId(announcementId)) {
            supplyIdsByType.put(supply.type(), supply.id());
        }
        Map<String, Long> modelIdsByKey = new HashMap<>();
        for (NoticeHousingModel model : models.findByAnnouncementId(announcementId)) {
            modelIdsByKey.put(model.modelKey(), model.id());
        }
        Map<NoticeQuantity.Key, NoticeQuantity> stored = new HashMap<>();
        for (NoticeQuantity quantity : quantities.findByAnnouncementId(announcementId)) {
            stored.put(new NoticeQuantity.Key(quantity.housingModelId(), quantity.supplyId()), quantity);
        }
        Set<NoticeQuantity.Key> compared = new LinkedHashSet<>();
        for (Model model : notice.models()) {
            Long modelId = model.modelKey() == null ? null : modelIdsByKey.get(model.modelKey());
            if (modelId == null) {
                continue;
            }
            for (Map.Entry<String, String> field : SOURCE_FIELD_TO_SUPPLY_TYPE.entrySet()) {
                Long supplyId = supplyIdsByType.get(field.getValue());
                if (supplyId == null) {
                    continue;
                }
                NoticeQuantity.Key quantityKey = new NoticeQuantity.Key(modelId, supplyId);
                NoticeQuantity previous = stored.get(quantityKey);
                if (previous == null || !"CONFIRMED".equals(previous.status()) || previous.householdCount() == null) {
                    continue;
                }
                compared.add(quantityKey);
                Integer incoming = model.sourceSupplyCounts().get(field.getKey());
                if (!Objects.equals(previous.householdCount(), incoming)) {
                    return true;
                }
            }
        }
        for (Map.Entry<NoticeQuantity.Key, NoticeQuantity> entry : stored.entrySet()) {
            NoticeQuantity previous = entry.getValue();
            if (!compared.contains(entry.getKey()) && "CONFIRMED".equals(previous.status())
                    && previous.householdCount() != null) {
                return true;
            }
        }
        return false;
    }

    private void recordValueChangeCorrection(Announcement announcement, List<ChangeCategory> categories) {
        if (corrections == null || categories.isEmpty()
                || "CANCELED_CONFIRMED".equals(announcement.sourceStatus())
                || announcement.supersededByAnnouncementId() != null) {
            return;
        }
        corrections.record(new ConfirmedCorrection(
                announcement.id(),
                announcement.revision(),
                false,
                announcement.source(),
                "value-change:" + announcement.id() + ":" + announcement.revision(),
                categories.contains(ChangeCategory.SCHEDULE),
                categories,
                null));
    }

    /**
     * 원천이 이전 공고 번호를 준 정정공고를 계보로 연결하고, 전체 수집이면 정정 사건을 남깁니다.
     * 원본이 아직 없으면 정정본만 저장하고 연결은 다음 수집으로 미룹니다.
     */
    private boolean linkLineageCorrection(String source, Notice notice, Announcement current, Outcome outcome) {
        if (lineage == null || outcome != Outcome.COMPLETE || notice.recruitment() == null
                || "CANCELED_CONFIRMED".equals(current.sourceStatus())
                || current.supersededByAnnouncementId() != null) {
            return false;
        }
        String before = notice.recruitment().beforeSourceNoticeNo();
        if (before == null || before.isBlank() || current.region() == null) {
            return false;
        }
        Optional<Announcement> previous = findPreviousNotice(source, before, notice.key().noticeNo(), current.region());
        if (previous.isEmpty() || previous.get().id().equals(current.id())) {
            return false;
        }
        return recordLinkedCorrection(previous.get(), current, before, notice);
    }

    /** 정정본이 먼저 저장된 뒤 원본이 들어오면, 원본 수집 시점에 기다리던 정정본을 연결합니다. */
    private void linkWaitingReplacements(String source, Announcement original, Outcome outcome) {
        if (lineage == null || outcome != Outcome.COMPLETE || original.region() == null
                || original.houseManageNo() == null) {
            return;
        }
        for (String candidate : sourceWithAliases(source)) {
            for (Announcement replacement : announcements.findBySource(candidate)) {
                String before = replacement.beforeSourceNoticeNo();
                if (before == null || before.isBlank() || replacement.id().equals(original.id())
                        || replacement.noticeNo() == null) {
                    continue;
                }
                Optional<Announcement> previous = findPreviousNotice(
                        source, before, replacement.noticeNo(), original.region());
                if (previous.isEmpty() || !previous.get().id().equals(original.id())) {
                    continue;
                }
                // 계보 연결은 JDBC로 저장되므로, 같은 트랜잭션의 JPA 원본 행은 대체 표시가 바로 보이지 않을 수 있습니다.
                if (recordLinkedCorrection(original, replacement, before, noticeFromStored(replacement))) {
                    return;
                }
            }
        }
    }

    private boolean recordLinkedCorrection(Announcement prior, Announcement current, String before, Notice replacementNotice) {
        if (!Objects.equals(prior.source(), current.source()) || !Objects.equals(prior.region(), current.region())
                || prior.supersededByAnnouncementId() != null
                || "CANCELED_CONFIRMED".equals(current.sourceStatus())
                || current.supersededByAnnouncementId() != null) {
            return false;
        }
        boolean linked = lineage.link(prior.source(), prior.region(), prior.id(), current.id());
        if (!linked || corrections == null) {
            return false;
        }
        List<ChangeCategory> categories = detectValueChanges(prior.id(), replacementNotice);
        corrections.record(new ConfirmedCorrection(
                current.id(),
                current.revision(),
                true,
                current.source(),
                "lineage:" + before + ":" + current.houseManageNo(),
                categories.contains(ChangeCategory.SCHEDULE),
                categories.isEmpty() ? null : categories,
                null));
        return true;
    }

    private Notice noticeFromStored(Announcement announcement) {
        Map<Long, String> supplyTypeById = new HashMap<>();
        for (NoticeSupply supply : supplies.findByAnnouncementId(announcement.id())) {
            supplyTypeById.put(supply.id(), supply.type());
        }
        Map<Long, String> complexKeys = new HashMap<>();
        for (NoticeComplex complex : complexes.findByAnnouncementId(announcement.id())) {
            complexKeys.put(complex.id(), complex.complexKey());
        }
        List<Model> storedModels = new ArrayList<>();
        for (NoticeHousingModel model : models.findByAnnouncementId(announcement.id())) {
            storedModels.add(toModel(model, complexKeys.get(model.noticeComplexId())));
        }
        List<ScheduleSlot> storedSchedules = new ArrayList<>();
        for (NoticeSchedule schedule : schedules.findByAnnouncementId(announcement.id())) {
            storedSchedules.add(toScheduleSlot(schedule, supplyTypeById));
        }
        List<MissingField> missing = announcement.missingFields() == null ? List.of()
                : announcement.missingFields().stream()
                .map(field -> new MissingField(field.field(), field.cause()))
                .toList();
        return new Notice(
                new SourceKey(announcement.houseManageNo(), announcement.noticeNo()),
                announcement.title(),
                announcement.region(),
                announcement.noticeDate(),
                announcement.officialUrl(),
                announcement.sourceAddress(),
                announcement.housingClassification(),
                announcement.housingAreaCodes(),
                storedModels,
                storedSchedules,
                missing);
    }

    private Optional<Announcement> findPreviousNotice(String source, String beforeSourceNoticeNo, String noticeNo,
                                                      String region) {
        for (String candidate : sourceWithAliases(source)) {
            Optional<Announcement> sameNoticeNo = announcements.findBySourceAndHouseManageNoAndNoticeNo(
                    candidate, beforeSourceNoticeNo, noticeNo);
            if (sameNoticeNo.isPresent() && region.equals(sameNoticeNo.get().region())) {
                return sameNoticeNo;
            }
            if (!beforeSourceNoticeNo.equals(noticeNo)) {
                Optional<Announcement> sameManageNo = announcements.findBySourceAndHouseManageNoAndNoticeNo(
                        candidate, beforeSourceNoticeNo, beforeSourceNoticeNo);
                if (sameManageNo.isPresent() && region.equals(sameManageNo.get().region())) {
                    return sameManageNo;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<Announcement> findPromotedLh(Notice notice) {
        if (notice.recruitment() == null || notice.recruitment().lhPanId() == null || notice.region() == null) {
            return Optional.empty();
        }
        return announcements.findByLhPanIdAndRegionAndSupersededByAnnouncementIdIsNullOrderById(
                notice.recruitment().lhPanId(), notice.region()).stream()
                .filter(row -> !"LH".equals(row.source()))
                .findFirst();
    }

    private static RecordedNotice recordedNotice(SourceKey key, Announcement row, Change change) {
        return new RecordedNotice(key, row.id(), row.revision(), change);
    }

    /**
     * 특별공급 총계 불일치·신생아 검산 보류 사유를 missingFields에 남김.
     * 총계 불일치는 민영·국민 모두, 신생아 사유는 민영 자동등록 대상만 적용함(ERD 2절).
     */
    private Notice enrichDeferralMissingFields(Notice notice) {
        List<MissingField> missing = new ArrayList<>(notice.missingFields());
        boolean added = false;
        for (Model model : notice.models()) {
            if (model.modelNo() == null || model.modelNo().isBlank()) {
                continue;
            }
            String path = "models[" + model.modelKey() + "]";
            if (hasSpecialTotalMismatch(model)) {
                if (addMissingIfAbsent(missing, path + ".SPSPLY_HSHLDCO",
                        "특별공급 총세대와 매핑된 세부 공급 합이 맞지 않아 확정하지 못함")) {
                    added = true;
                }
            }
        }
        if (isNewbornAnnouncementEligible(notice)) {
            for (Model model : notice.models()) {
                if (model.modelNo() == null || model.modelNo().isBlank()) {
                    continue;
                }
                if (!model.sourceSupplyCounts().containsKey("NWBB_HSHLDCO")) {
                    continue;
                }
                String path = "models[" + model.modelKey() + "]";
                boolean auditComplete = true;
                for (String field : NEWBORN_AUDIT_FIELDS) {
                    String fieldPath = path + "." + field;
                    if (!model.sourceSupplyCounts().containsKey(field)) {
                        if (addMissingIfAbsent(missing, fieldPath, "신생아 검산 필드가 없어 공급 수량을 확정하지 못함")) {
                            added = true;
                        }
                        auditComplete = false;
                        continue;
                    }
                    if (model.sourceSupplyCounts().get(field) == null) {
                        if (addMissingIfAbsent(missing, fieldPath, "신생아 검산 필드가 비어 있어 공급 수량을 확정하지 못함")) {
                            added = true;
                        }
                        auditComplete = false;
                    }
                }
                if (model.specialHouseholdTotal() == null) {
                    if (addMissingIfAbsent(missing, path + ".SPSPLY_HSHLDCO",
                            "신생아 검산용 특별공급 총세대가 없어 확정하지 못함")) {
                        added = true;
                    }
                    auditComplete = false;
                }
                Integer newbornCount = model.sourceSupplyCounts().get("NWBB_HSHLDCO");
                if (auditComplete && newbornCount != null && newbornCount >= 0
                        && !newbornSpecialSumMatches(model)) {
                    if (addMissingIfAbsent(missing, path + ".NWBB_HSHLDCO",
                            "신생아 검산 합계가 특별공급 총세대와 맞지 않아 확정하지 못함")) {
                        added = true;
                    }
                }
            }
        }
        if (!added) {
            return notice;
        }
        return new Notice(
            notice.key(),
            notice.title(),
            notice.region(),
            notice.noticeDate(),
            notice.officialUrl(),
            notice.sourceAddress(),
            notice.housingClassification(),
            notice.housingAreaCodes(),
            notice.models(),
            notice.schedules(),
            missing, notice.recruitment(), notice.complexes(), notice.regulatedArea());
    }

    /**
     * {@code SPSPLY_HSHLDCO}가 양수인데 매핑된 특별공급 세부 필드 합과 다르면 true.
     * 키 누락·null은 0으로 합산함(총계만 있는 신혼희망타운 등).
     */
    public static boolean hasSpecialTotalMismatch(Notice notice) {
        for (Model model : notice.models()) {
            if (hasSpecialTotalMismatch(model)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSpecialTotalMismatch(Model model) {
        Integer total = model.specialHouseholdTotal();
        if (total == null || total <= 0) {
            return false;
        }
        int sum = 0;
        for (String field : NEWBORN_AUDIT_FIELDS) {
            Integer value = model.sourceSupplyCounts().get(field);
            if (value != null) {
                sum += value;
            }
        }
        return sum != total;
    }

    private static boolean addMissingIfAbsent(List<MissingField> missing, String field, String cause) {
        boolean already = missing.stream().anyMatch(m -> field.equals(m.field()));
        if (already) {
            return false;
        }
        missing.add(new MissingField(field, cause));
        return true;
    }

    /**
     * Notice 필드를 Announcement.Content로 옮김. missingFields도 엔티티 JSON 형태로 변환함.
     */
    private void applyContent(Announcement target, Notice notice, String fingerprint) {
        target.applyContent(toAnnouncementContent(notice, fingerprint));
        if (notice.recruitment() != null) {
            var metadata = notice.recruitment();
            target.recordRecruitment(metadata.housingType().name(), metadata.recruitmentType().name(),
                    metadata.remainingSupplyKind() == null ? null : metadata.remainingSupplyKind().name());
            target.recordSourceLineage(metadata.beforeSourceNoticeNo(), metadata.lhPanId());
        }
    }

    /**
     * 규제지역 원문을 저장하고, 이미 있던 값이 다른 값으로 바뀌었으면 true를 돌려줍니다(#330).
     * 빠진 값은 저장된 값을 지우지 않습니다. 처음 채우는 것은 공고 정정이 아니라 수집 보강이므로 변경으로 보지 않습니다.
     */
    private static boolean recordRegulatedArea(Announcement target, RegulatedArea incoming) {
        String speculativeOverheated = prefer(incoming.speculativeOverheated(), target.speculativeOverheated());
        String adjustmentArea = prefer(incoming.adjustmentArea(), target.adjustmentArea());
        boolean changed = replacesKnown(target.speculativeOverheated(), speculativeOverheated)
                || replacesKnown(target.adjustmentArea(), adjustmentArea);
        target.recordRegulatedArea(speculativeOverheated, adjustmentArea);
        return changed;
    }

    private static boolean replacesKnown(String previous, String next) {
        return previous != null && !previous.equals(next);
    }

    private Announcement.Content toAnnouncementContent(Notice notice, String fingerprint) {
        List<NoticeMissingField> missing = notice.missingFields().stream()
            .map(field -> new NoticeMissingField(field.field(), field.cause()))
            .toList();
        String classification = notice.housingClassification() == null ? "UNKNOWN" : notice.housingClassification();
        return new Announcement.Content(
            notice.title(),
            notice.region(),
            notice.noticeDate(),
            notice.officialUrl(),
            notice.sourceAddress(),
            classification,
            notice.housingAreaCodes(),
            fingerprint,
            missing);
    }

    /**
     * 공고 하위 행(단지·주택형·공급·수량·일정)을 동기화함.
     * 공급은 삭제하지 않고, 주택형·일정은 COMPLETE 정정본에서만 빠진 항목을 제거함(ERD 2·4절).
     */
    private boolean syncChildren(Announcement announcement, Notice notice, Outcome outcome, boolean authoritativeFacts) {
        Long announcementId = announcement.id();
        var complexChanges = new ComplexChanges();
        Long defaultComplex = notice.complexes() == null ? syncComplex(announcementId, notice, complexChanges) : null;
        Map<String, Long> complexIds = notice.complexes() == null ? Map.of()
                : syncExplicitComplexes(announcementId, notice.complexes(), complexChanges);
        Map<String, Long> supplyIdsByType = syncSupplies(announcementId, notice);
        syncModelsAndQuantities(announcementId, defaultComplex, complexIds, notice, supplyIdsByType, outcome, authoritativeFacts);
        syncSchedules(announcementId, notice, supplyIdsByType, outcome);
        cleanupEmptyAutoComplexes(announcementId, outcome, notice.complexes(), complexChanges);
        return complexChanges.changed;
    }

    /**
     * 공개 조회(상세 단지·지도 핀·후보 단지)에 보이는 단지 정보가 실제로 바뀌었는지 모읍니다.
     * 검증 시각·좌표 출처만 바뀐 경우는 공개 응답이 같으므로 변경으로 보지 않습니다.
     */
    private static final class ComplexChanges {
        private boolean changed;
    }

    /** 이름·주소·연결 상태를 적용하고 공개 값이 바뀌었는지 기록합니다. 주소가 바뀌면 이전 주소로 검증한 좌표를 내립니다. */
    private static boolean applyComplex(NoticeComplex row, String name, String address, String association,
                                        ComplexChanges changes) {
        boolean addressChanged = row.id() != null && !Objects.equals(row.address(), address);
        if (row.id() == null || addressChanged || !Objects.equals(row.name(), name)
                || !Objects.equals(row.associationStatus(), association)) {
            changes.changed = true;
        }
        row.apply(name, address, association);
        return addressChanged;
    }

    /** 좌표는 DB 열(numeric(9,6))과 같은 정밀도로 맞춰 비교·저장해 같은 입력의 재수집을 멱등으로 둡니다. */
    private static void recordCoordinates(NoticeComplex row, VerifiedCoordinates point, ComplexChanges changes) {
        BigDecimal latitude = point.latitude().setScale(COORDINATE_SCALE, RoundingMode.HALF_UP);
        BigDecimal longitude = point.longitude().setScale(COORDINATE_SCALE, RoundingMode.HALF_UP);
        if (!sameNumber(row.latitude(), latitude) || !sameNumber(row.longitude(), longitude)) {
            changes.changed = true;
        }
        row.recordCoordinates(latitude, longitude, point.source(), point.verifiedAt());
    }

    private static void dropCoordinates(NoticeComplex row, ComplexChanges changes) {
        if (row.latitude() != null || row.longitude() != null) {
            changes.changed = true;
        }
        row.recordCoordinates(null, null, null, null);
    }

    private static boolean sameNumber(BigDecimal stored, BigDecimal next) {
        return stored != null && stored.compareTo(next) == 0;
    }

    /**
     * 청약홈 APT 단일 단지 묶음을 NOTICE_GROUP으로 유지함(ERD 2절).
     * 주택관리번호·공급주소가 있으면 complex_key=houseManageNo 로 단지를 만들고 주택형에 연결함.
     * 주소가 없으면 단지 소속을 추정하지 않고 null을 돌려 주택형의 notice_complex_id를 비움.
     *
     * @return 연결할 단지 ID, 없으면 null
     */
    private Long syncComplex(Long announcementId, Notice notice, ComplexChanges changes) {
        String complexKey = notice.key().houseManageNo();
        String address = notice.sourceAddress();
        if (complexKey == null || complexKey.isBlank() || address == null || address.isBlank()) {
            return null;
        }

        NoticeComplex complex = complexes.findByAnnouncementId(announcementId).stream()
            .filter(row -> complexKey.equals(row.complexKey()))
            .findFirst()
            .orElseGet(() -> new NoticeComplex(announcementId, complexKey));
        // 자동 수집은 NOTICE_GROUP. 이미 VERIFIED면 강등하지 않고 이름·주소만 갱신함.
        String association = "VERIFIED".equals(complex.associationStatus()) ? "VERIFIED" : "NOTICE_GROUP";
        if (applyComplex(complex, notice.title(), address, association, changes)) {
            dropCoordinates(complex, changes);
        }
        return complexes.save(complex).id();
    }

    private Map<String, Long> syncExplicitComplexes(long announcementId, List<ComplexInput> inputs,
                                                    ComplexChanges changes) {
        Map<String, NoticeComplex> byKey = new LinkedHashMap<>();
        for (NoticeComplex row : complexes.findByAnnouncementId(announcementId)) {
            byKey.put(row.complexKey(), row);
        }
        for (ComplexInput input : inputs) {
            NoticeComplex row = byKey.get(input.complexKey());
            if (row == null) {
                row = new NoticeComplex(announcementId, input.complexKey());
            }
            boolean verified = input.verified() || "VERIFIED".equals(row.associationStatus());
            boolean addressChanged = false;
            // 미검증 입력은 VERIFIED 단지를 강등하거나 덮어쓰지 않음.
            if (input.verified() || !"VERIFIED".equals(row.associationStatus())) {
                addressChanged = applyComplex(row, prefer(input.name(), row.name()), prefer(input.address(), row.address()),
                        verified ? "VERIFIED" : "NOTICE_GROUP", changes);
            }
            VerifiedCoordinates point = input.coordinates();
            // 이전 검증 시각보다 오래된 좌표는 무시하고, 좌표를 생략하면 기존 검증 좌표를 보존함.
            if (point != null && (row.coordinateVerifiedAt() == null || !point.verifiedAt().isBefore(row.coordinateVerifiedAt()))) {
                recordCoordinates(row, point, changes);
            } else if (addressChanged) {
                dropCoordinates(row, changes);
            }
            byKey.put(input.complexKey(), complexes.save(row));
        }
        Map<String, Long> result = new LinkedHashMap<>();
        byKey.forEach((key, row) -> result.put(key, row.id()));
        return result;
    }

    /**
     * COMPLETE에서 주소가 사라져 비게 된 자동 생성(NOTICE_GROUP) 단지만 제거함. VERIFIED는 보존함.
     */
    private void cleanupEmptyAutoComplexes(Long announcementId, Outcome outcome, List<ComplexInput> explicit,
                                           ComplexChanges changes) {
        if (outcome != Outcome.COMPLETE) {
            return;
        }
        Set<Long> usedComplexIds = new LinkedHashSet<>();
        for (NoticeHousingModel model : models.findByAnnouncementId(announcementId)) {
            if (model.noticeComplexId() != null) {
                usedComplexIds.add(model.noticeComplexId());
            }
        }
        for (NoticeComplex complex : complexes.findByAnnouncementId(announcementId)) {
            if (!"NOTICE_GROUP".equals(complex.associationStatus())) {
                continue;
            }
            if (!usedComplexIds.contains(complex.id()) && (explicit == null
                    || explicit.stream().noneMatch(input -> input.complexKey().equals(complex.complexKey())))) {
                complexes.delete(complex);
                changes.changed = true;
            }
        }
    }

    /**
     * 양수 물량이 확인된 공급 유형만 새로 등록함(ERD 2절).
     * 이미 있는 유형은 ID를 유지하고 수량 갱신 대상에 포함함(0·null·키 누락 정정 포함).
     * 일정에만 있는 유형은 등록 근거로 쓰지 않음. NEWBORN은 신생아 검산을 통과한 경우에만 등록함.
     *
     * @return 공급 유형 → announcement_supply.id (신규·기존 포함)
     */
    private Map<String, Long> syncSupplies(Long announcementId, Notice notice) {
        Set<String> typesToRegister = resolveSupplyTypes(notice);

        Map<String, NoticeSupply> existingByType = new HashMap<>();
        for (NoticeSupply supply : supplies.findByAnnouncementId(announcementId)) {
            existingByType.put(supply.type(), supply);
        }

        Map<String, Long> supplyIdsByType = new LinkedHashMap<>();
        for (String type : typesToRegister) {
            NoticeSupply supply = existingByType.get(type);
            if (supply == null) {
                supply = supplies.save(new NoticeSupply(announcementId, type));
                existingByType.put(type, supply);
            }
            supplyIdsByType.put(type, supply.id());
        }
        // 원천에서 0·null·누락으로 바뀌어도 기존 공급 ID로 수량을 갱신함.
        for (Map.Entry<String, NoticeSupply> entry : existingByType.entrySet()) {
            supplyIdsByType.putIfAbsent(entry.getKey(), entry.getValue().id());
        }
        return supplyIdsByType;
    }

    /**
     * 주택형별 원천 수량에서 새로 등록할 공급 유형을 고름.
     * 양수일 때만 새 유형 근거로 인정하고, 0·null·키 누락만으로는 새로 만들지 않음(ERD 2절).
     */
    private Set<String> resolveSupplyTypes(Notice notice) {
        Set<String> types = new LinkedHashSet<>();
        boolean newbornAllowed = isNewbornAnnouncementEligible(notice);
        for (Model model : notice.models()) {
            for (Map.Entry<String, Integer> entry : model.sourceSupplyCounts().entrySet()) {
                String supplyType = SOURCE_FIELD_TO_SUPPLY_TYPE.get(entry.getKey());
                if (supplyType == null) {
                    // YGMN·ETC 등은 공식 대조 전 자동 등록하지 않음.
                    continue;
                }
                Integer count = entry.getValue();
                if (count == null || count <= 0) {
                    continue;
                }
                if ("NEWBORN".equals(supplyType)) {
                    if (newbornAllowed && passesNewbornAudit(model)) {
                        types.add(supplyType);
                    }
                    continue;
                }
                types.add(supplyType);
            }
        }
        return types;
    }

    /**
     * 신생아 자동 등록의 공고 단위 조건: 민영이고 모집공고일이 2026-06-15 이후(ERD 2절).
     */
    private boolean isNewbornAnnouncementEligible(Notice notice) {
        if (!"PRIVATE".equals(notice.housingClassification())) {
            return false;
        }
        LocalDate noticeDate = notice.noticeDate();
        return noticeDate != null && !noticeDate.isBefore(NEWBORN_AUTO_REGISTER_FROM);
    }

    /**
     * 신규 NEWBORN 등록 검산: NWBB 양수이고 독립 특별공급 원천 합이 specialHouseholdTotal과 같음.
     * 필수 필드 누락·null은 0으로 맞추지 않고 실패 처리함(ERD 2절).
     */
    private boolean passesNewbornAudit(Model model) {
        Integer newbornCount = model.sourceSupplyCounts().get("NWBB_HSHLDCO");
        if (newbornCount == null || newbornCount <= 0 || model.specialHouseholdTotal() == null) {
            return false;
        }
        return newbornSpecialSumMatches(model);
    }

    /**
     * 기존 NEWBORN 수량 갱신 검산: 명시적 0을 허용하고, 합계만 specialHouseholdTotal과 같으면 통과.
     */
    private boolean passesNewbornQuantityAudit(Model model) {
        Integer newbornCount = model.sourceSupplyCounts().get("NWBB_HSHLDCO");
        if (newbornCount == null || newbornCount < 0 || model.specialHouseholdTotal() == null) {
            return false;
        }
        return newbornSpecialSumMatches(model);
    }

    private boolean newbornSpecialSumMatches(Model model) {
        int sum = 0;
        for (String field : NEWBORN_AUDIT_FIELDS) {
            if (!model.sourceSupplyCounts().containsKey(field)) {
                return false;
            }
            Integer value = model.sourceSupplyCounts().get(field);
            if (value == null) {
                return false;
            }
            sum += value;
        }
        return sum == model.specialHouseholdTotal();
    }

    /**
     * 주택형을 model_key(MODEL_NO)로 찾아 ID를 유지하고, 등록된 공급 유형별 수량을 갱신함.
     * COMPLETE에서는 정정본에 없는 주택형·수량을 삭제함.
     */
    private void syncModelsAndQuantities(Long announcementId, Long defaultComplex, Map<String, Long> complexIds, Notice notice,
                                         Map<String, Long> supplyIdsByType, Outcome outcome, boolean authoritativeFacts) {
        Map<String, NoticeHousingModel> existingByKey = new HashMap<>();
        for (NoticeHousingModel model : models.findByAnnouncementId(announcementId)) {
            existingByKey.put(model.modelKey(), model);
        }
        Map<NoticeQuantity.Key, NoticeQuantity> existingQuantities = new HashMap<>();
        for (NoticeQuantity quantity : quantities.findByAnnouncementId(announcementId)) {
            existingQuantities.put(new NoticeQuantity.Key(quantity.housingModelId(), quantity.supplyId()), quantity);
        }

        Set<String> seenModelKeys = new LinkedHashSet<>();
        for (Model model : notice.models()) {
            if (model.modelNo() == null || model.modelNo().isBlank()) {
                // model_key가 없으면 같은 행을 다시 찾을 수 없어 건너뜀.
                continue;
            }
            seenModelKeys.add(model.modelKey());
            NoticeHousingModel row = existingByKey.get(model.modelKey());
            if (row == null) {
                row = new NoticeHousingModel(announcementId, model.modelKey(), model.modelNo());
            }
            Long complexId = defaultComplex;
            if (notice.complexes() != null) {
                complexId = model.complexKey() == null ? null : complexIds.get(model.complexKey());
                if (model.complexKey() != null && complexId == null) {
                    throw new IllegalArgumentException("주택형과 단지는 같은 공고에 속해야 합니다.");
                }
            }
            row.recordModelNo(model.modelNo());
            row.apply(new NoticeHousingModel.Content(
                complexId,
                model.name(),
                model.exclusiveAreaM2(),
                model.topPriceWon(),
                model.specialHouseholdTotal(),
                toObjectCounts(model.sourceSupplyCounts())));
            NoticeHousingModel savedModel = models.save(row);
            syncQuantitiesForModel(announcementId, savedModel, model, notice, supplyIdsByType, existingQuantities, authoritativeFacts);
        }

        if (outcome != Outcome.COMPLETE) {
            return;
        }
        for (Map.Entry<String, NoticeHousingModel> entry : existingByKey.entrySet()) {
            if (seenModelKeys.contains(entry.getKey())) {
                continue;
            }
            NoticeHousingModel dropped = entry.getValue();
            List<NoticeQuantity> droppedQuantities = new ArrayList<>();
            for (NoticeQuantity quantity : existingQuantities.values()) {
                if (dropped.id().equals(quantity.housingModelId())) {
                    droppedQuantities.add(quantity);
                }
            }
            for (NoticeQuantity quantity : droppedQuantities) {
                quantities.delete(quantity);
                existingQuantities.remove(new NoticeQuantity.Key(quantity.housingModelId(), quantity.supplyId()));
            }
            models.delete(dropped);
        }
    }

    /**
     * 주택형 × 등록된 공급 유형마다 수량 행을 만들거나 갱신함.
     * 값이 있으면 CONFIRMED, 키가 있는데 값이 null이면 SOURCE_EMPTY, 키 누락이면 UNVERIFIED_MAPPING(ERD 2절).
     */
    private void syncQuantitiesForModel(Long announcementId, NoticeHousingModel savedModel, Model model,
                                        Notice notice, Map<String, Long> supplyIdsByType,
                                        Map<NoticeQuantity.Key, NoticeQuantity> existingQuantities, boolean authoritativeFacts) {
        for (Map.Entry<String, Long> supplyEntry : supplyIdsByType.entrySet()) {
            String supplyType = supplyEntry.getKey();
            Long supplyId = supplyEntry.getValue();
            String sourceField = sourceFieldForSupplyType(supplyType);
            Integer count = sourceField == null ? null : model.sourceSupplyCounts().get(sourceField);
            boolean keyPresent = sourceField != null && model.sourceSupplyCounts().containsKey(sourceField);

            String status;
            Integer householdCount;
            if ("NEWBORN".equals(supplyType)) {
                // 신규 등록(양수)과 기존 수량 갱신(명시적 0 포함)을 구분함.
                if (!isNewbornAnnouncementEligible(notice)) {
                    status = "UNVERIFIED_MAPPING";
                    householdCount = null;
                } else if (!keyPresent) {
                    status = "UNVERIFIED_MAPPING";
                    householdCount = null;
                } else if (count == null) {
                    status = "SOURCE_EMPTY";
                    householdCount = null;
                } else if (passesNewbornQuantityAudit(model)) {
                    status = "CONFIRMED";
                    householdCount = count;
                } else {
                    status = "UNVERIFIED_MAPPING";
                    householdCount = null;
                }
            } else if (keyPresent && count != null) {
                status = "CONFIRMED";
                householdCount = count;
            } else if (keyPresent) {
                status = "SOURCE_EMPTY";
                householdCount = null;
            } else {
                status = "UNVERIFIED_MAPPING";
                householdCount = null;
            }

            NoticeQuantity.Key quantityKey = new NoticeQuantity.Key(savedModel.id(), supplyId);
            NoticeQuantity quantity = existingQuantities.get(quantityKey);
            if (quantity == null) {
                quantity = new NoticeQuantity(announcementId, savedModel.id(), supplyId);
            } else if (!authoritativeFacts && "CONFIRMED".equals(quantity.status()) && householdCount == null) {
                continue;
            }
            quantity.apply(householdCount, status);
            quantities.save(quantity);
        }
    }

    /**
     * 공급 유형에 대응하는 원천 수량 필드명을 찾음.
     */
    private String sourceFieldForSupplyType(String supplyType) {
        for (Map.Entry<String, String> entry : SOURCE_FIELD_TO_SUPPLY_TYPE.entrySet()) {
            if (entry.getValue().equals(supplyType)) {
                return entry.getKey();
            }
        }
        return null;
    }

    /**
     * Integer 맵을 JSON 저장용 Object 맵으로 바꿈. 명시적 null 값을 유지함.
     */
    private Map<String, Object> toObjectCounts(Map<String, Integer> sourceSupplyCounts) {
        Map<String, Object> counts = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : sourceSupplyCounts.entrySet()) {
            counts.put(entry.getKey(), entry.getValue());
        }
        return counts;
    }

    /**
     * 일정을 event_key로 찾아 ID를 유지한 채 날짜·공급 연결을 갱신함.
     * COMPLETE에서만 빠진 슬롯을 삭제하고, PARTIAL·FAILED는 기존 일정·날짜를 보존함(ERD 2·4절).
     */
    private void syncSchedules(Long announcementId, Notice notice, Map<String, Long> supplyIdsByType,
                               Outcome outcome) {
        Map<String, NoticeSchedule> existingByKey = new HashMap<>();
        for (NoticeSchedule schedule : schedules.findByAnnouncementId(announcementId)) {
            existingByKey.put(schedule.eventKey(), schedule);
        }

        boolean schedulesAuthoritative = outcome == Outcome.COMPLETE;
        Set<String> incomingKeys = new LinkedHashSet<>();
        for (ScheduleSlot slot : notice.schedules()) {
            if (slot.key() == null || slot.key().isBlank()) {
                continue;
            }
            incomingKeys.add(slot.key());
            NoticeSchedule schedule = existingByKey.get(slot.key());
            boolean existingRow = schedule != null;
            if (schedule == null) {
                schedule = new NoticeSchedule(announcementId, slot.key());
            }
            Long supplyId = null;
            if (slot.supplyType() != null && !slot.supplyType().isBlank()) {
                supplyId = supplyIdsByType.get(slot.supplyType());
            }
            ScheduleSlot effective = effectiveScheduleSlot(slot, existingRow ? schedule : null, schedulesAuthoritative);
            schedule.apply(new NoticeSchedule.Content(
                supplyId,
                effective.type(),
                effective.startsOn(),
                effective.endsOn(),
                effective.area()));
            schedules.save(schedule);
        }

        if (!schedulesAuthoritative) {
            // 빠진 슬롯은 보존하되, 새로 등록된 공급 유형과는 연결을 갱신함(자격 분석 입력용).
            for (Map.Entry<String, NoticeSchedule> entry : existingByKey.entrySet()) {
                if (incomingKeys.contains(entry.getKey())) {
                    continue;
                }
                refreshPreservedScheduleSupply(entry.getValue(), supplyIdsByType);
            }
            return;
        }
        for (Map.Entry<String, NoticeSchedule> entry : existingByKey.entrySet()) {
            if (incomingKeys.contains(entry.getKey())) {
                continue;
            }
            NoticeSchedule schedule = entry.getValue();
            // 파싱 실패·형식 오류로 슬롯이 빠진 경우에는 기존 일정을 지우지 않고 공급 연결만 갱신함.
            if (hasScheduleParseFailure(notice, entry.getKey())) {
                refreshPreservedScheduleSupply(schedule, supplyIdsByType);
                continue;
            }
            schedules.delete(schedule);
        }
    }

    /**
     * 보존 일정의 공급 연결. event_key 관례로 유형을 추론해 등록된 공급 ID를 연결함.
     */
    private Long resolveSupplyIdForPreservedSchedule(NoticeSchedule schedule,
                                                     Map<String, Long> supplyIdsByType) {
        String inferred = inferredSupplyTypeFromEventKey(schedule.eventKey());
        if (inferred != null) {
            Long linked = supplyIdsByType.get(inferred);
            if (linked != null) {
                return linked;
            }
        }
        return schedule.supplyId();
    }

    private void refreshPreservedScheduleSupply(NoticeSchedule schedule,
                                                Map<String, Long> supplyIdsByType) {
        Long supplyId = resolveSupplyIdForPreservedSchedule(schedule, supplyIdsByType);
        if (Objects.equals(supplyId, schedule.supplyId())) {
            return;
        }
        schedule.apply(new NoticeSchedule.Content(
            supplyId,
            schedule.type(),
            schedule.startsOn(),
            schedule.endsOn(),
            schedule.area()));
        schedules.save(schedule);
    }

    /**
     * PARTIAL·FAILED에서 실제로 남는 일정·주택형(보존분 포함)을 Notice에 맞춰 지문과 DB 상태를 같게 함.
     */
    private Notice alignWithPreserved(Notice notice, Long announcementId) {
        Map<String, NoticeSchedule> existingByKey = new HashMap<>();
        for (NoticeSchedule schedule : schedules.findByAnnouncementId(announcementId)) {
            existingByKey.put(schedule.eventKey(), schedule);
        }
        Map<Long, String> supplyTypeById = new HashMap<>();
        for (NoticeSupply supply : supplies.findByAnnouncementId(announcementId)) {
            supplyTypeById.put(supply.id(), supply.type());
        }

        List<ScheduleSlot> alignedSchedules = new ArrayList<>();
        Set<String> seenScheduleKeys = new LinkedHashSet<>();
        for (ScheduleSlot slot : notice.schedules()) {
            if (slot.key() == null || slot.key().isBlank()) {
                continue;
            }
            seenScheduleKeys.add(slot.key());
            alignedSchedules.add(effectiveScheduleSlot(slot, existingByKey.get(slot.key()), false));
        }
        for (Map.Entry<String, NoticeSchedule> entry : existingByKey.entrySet()) {
            if (seenScheduleKeys.contains(entry.getKey())) {
                continue;
            }
            alignedSchedules.add(toScheduleSlot(entry.getValue(), supplyTypeById));
        }

        Map<String, NoticeHousingModel> existingModels = new HashMap<>();
        for (NoticeHousingModel model : models.findByAnnouncementId(announcementId)) {
            existingModels.put(model.modelKey(), model);
        }
        Map<Long, String> complexKeys = complexKeys(announcementId, notice);
        List<Model> alignedModels = new ArrayList<>();
        Set<String> seenModelKeys = new LinkedHashSet<>();
        for (Model model : notice.models()) {
            if (model.modelNo() == null || model.modelNo().isBlank()) {
                continue;
            }
            if (!seenModelKeys.add(model.modelKey())) {
                continue;
            }
            alignedModels.add(model);
        }
        for (Map.Entry<String, NoticeHousingModel> entry : existingModels.entrySet()) {
            if (seenModelKeys.contains(entry.getKey())) {
                continue;
            }
            alignedModels.add(toModel(entry.getValue(), complexKeys.get(entry.getValue().noticeComplexId())));
        }

        return new Notice(
            notice.key(),
            notice.title(),
            notice.region(),
            notice.noticeDate(),
            notice.officialUrl(),
            notice.sourceAddress(),
            notice.housingClassification(),
            notice.housingAreaCodes(),
            alignedModels,
            alignedSchedules,
            notice.missingFields(), notice.recruitment(), notice.complexes(), notice.regulatedArea());
    }

    private Notice preserveKnownModelFacts(Notice notice, long announcementId) {
        Map<String, NoticeHousingModel> stored = new HashMap<>();
        for (NoticeHousingModel row : models.findByAnnouncementId(announcementId)) {
            stored.put(row.modelKey(), row);
        }
        Map<Long, String> complexKeys = complexKeys(announcementId, notice);
        List<Model> merged = notice.models().stream().map(model -> {
            var row = stored.get(model.modelKey());
            if (row == null) {
                return model;
            }
            var prior = toModel(row, complexKeys.get(row.noticeComplexId()));
            Map<String, Integer> counts = new LinkedHashMap<>(prior.sourceSupplyCounts());
            model.sourceSupplyCounts().forEach((key, count) -> {
                Integer known = counts.get(key);
                if (known == null && (count != null || !counts.containsKey(key))) {
                    counts.put(key, count);
                }
            });
            return new Model(model.modelKey(), model.modelNo(), prefer(model.complexKey(), prior.complexKey()),
                    prefer(model.name(), prior.name()), prefer(model.exclusiveAreaM2(), prior.exclusiveAreaM2()),
                    prefer(prior.topPriceWon(), model.topPriceWon()),
                    prefer(model.specialHouseholdTotal(), prior.specialHouseholdTotal()), counts);
        }).toList();
        return new Notice(notice.key(), notice.title(), notice.region(), notice.noticeDate(), notice.officialUrl(),
                notice.sourceAddress(), notice.housingClassification(), notice.housingAreaCodes(), merged,
                notice.schedules(), notice.missingFields(), notice.recruitment(), notice.complexes(), notice.regulatedArea());
    }

    private Map<Long, String> complexKeys(long id, Notice notice) {
        Map<Long, String> keys = new HashMap<>();
        if (notice.complexes() != null) {
            for (NoticeComplex complex : complexes.findByAnnouncementId(id)) {
                keys.put(complex.id(), complex.complexKey());
            }
        }
        return keys;
    }

    private static <T> T prefer(T value, T previous) {
        return value == null ? previous : value;
    }

    /**
     * PARTIAL·FAILED는 이미 확인된 날짜와 불완전 기간을 기존 날짜 쌍으로 유지함.
     * 비어 있던 일정에 완전한 기간이 들어오면 수집 보강으로 반영함.
     */
    private static ScheduleSlot effectiveScheduleSlot(ScheduleSlot slot, NoticeSchedule existing,
                                                      boolean schedulesAuthoritative) {
        if (schedulesAuthoritative || existing == null) {
            return slot;
        }
        if (existing.startsOn() != null || existing.endsOn() != null
                || slot.startsOn() == null || slot.endsOn() == null) {
            return new ScheduleSlot(
                slot.key(),
                slot.supplyType(),
                slot.type(),
                slot.area(),
                existing.startsOn(),
                existing.endsOn());
        }
        return slot;
    }

    private static ScheduleSlot toScheduleSlot(NoticeSchedule row, Map<Long, String> supplyTypeById) {
        String supplyType = row.supplyId() == null ? null : supplyTypeById.get(row.supplyId());
        if (supplyType == null) {
            supplyType = inferredSupplyTypeFromEventKey(row.eventKey());
        }
        return new ScheduleSlot(
            row.eventKey(),
            supplyType,
            row.type(),
            row.area(),
            row.startsOn(),
            row.endsOn());
    }

    private static String inferredSupplyTypeFromEventKey(String eventKey) {
        if (eventKey != null && eventKey.startsWith("GENERAL_")) {
            return "GENERAL";
        }
        return null;
    }

    private static Model toModel(NoticeHousingModel row, String complexKey) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Object> sourceCounts = row.sourceSupplyCounts();
        if (sourceCounts != null) {
            for (Map.Entry<String, Object> entry : sourceCounts.entrySet()) {
                Object value = entry.getValue();
                if (value == null) {
                    counts.put(entry.getKey(), null);
                } else if (value instanceof Number number) {
                    counts.put(entry.getKey(), number.intValue());
                } else {
                    counts.put(entry.getKey(), Integer.parseInt(value.toString()));
                }
            }
        }
        return new Model(
            row.modelKey(),
            row.modelNo(),
            complexKey,
            row.name(),
            row.exclusiveAreaM2(),
            row.topPriceWon(),
            row.specialHouseholdTotal(),
            counts);
    }

    /**
     * 해당 event_key의 원천 날짜 필드가 missingFields에 있으면 파싱 실패로 보고 삭제를 보류함.
     */
    private boolean hasScheduleParseFailure(Notice notice, String eventKey) {
        List<String> sourceFields = SCHEDULE_SOURCE_DATE_FIELDS.get(eventKey);
        if (sourceFields == null) {
            return false;
        }
        for (MissingField missing : notice.missingFields()) {
            String field = missing.field();
            if (field == null) {
                continue;
            }
            for (String sourceField : sourceFields) {
                if (field.equals(sourceField) || field.startsWith(sourceField + "/")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 저장·지문 전에 지역·일정 type을 DB CHECK/API 계약 값으로 맞춤. event_key는 바꾸지 않음.
     */
    private Notice normalizeForStorage(Notice notice) {
        String region = toStoredRegion(notice.region());
        List<ScheduleSlot> schedules = notice.schedules().stream()
            .map(slot -> new ScheduleSlot(
                slot.key(),
                slot.supplyType(),
                toStoredScheduleType(slot.type()),
                slot.area(),
                slot.startsOn(),
                slot.endsOn()))
            .toList();
        if (regionEquals(region, notice.region()) && schedulesEqual(notice.schedules(), schedules)) {
            return notice;
        }
        return new Notice(
            notice.key(),
            notice.title(),
            region,
            notice.noticeDate(),
            notice.officialUrl(),
            notice.sourceAddress(),
            notice.housingClassification(),
            notice.housingAreaCodes(),
            notice.models(),
            schedules,
            notice.missingFields(), notice.recruitment(), notice.complexes(), notice.regulatedArea());
    }

    private static boolean regionEquals(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private static boolean schedulesEqual(List<ScheduleSlot> left, List<ScheduleSlot> right) {
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (!left.get(i).equals(right.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static String toStoredRegion(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw) {
            case "서울", "SEOUL" -> "SEOUL";
            case "경기", "GYEONGGI" -> "GYEONGGI";
            default -> raw;
        };
    }

    private static String toStoredScheduleType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case "RANK1_RECEIPT", "PRIORITY_1_RECEIPT" -> "PRIORITY_1_RECEIPT";
            case "RANK2_RECEIPT", "PRIORITY_2_RECEIPT" -> "PRIORITY_2_RECEIPT";
            default -> type;
        };
    }

    /**
     * 완전 수집 범위에서 빠진 기존 공고를 미확인으로 바꾸고 그 건수를 돌려줌(ERD 4절).
     *
     * <p>{@code evidence.outcome}이 COMPLETE일 때만 동작함. PARTIAL·FAILED면 0을 반환하고 상태를 바꾸지 않음.
     * 날짜 창·지역 필터에 속함이 입증된 ACTIVE 공고 중, 이번 배치에 없는 것만 MISSING_UNCONFIRMED로 바꿈.
     * 이미 미확인·취소 확정인 공고와 범위 밖·공고일 null(입증 불가)은 그대로 둠.
     */
    int markMissing(AnnouncementBatch batch) {
        if (batch.evidence().outcome() != Outcome.COMPLETE) {
            return 0;
        }

        Set<String> receivedKeys = new LinkedHashSet<>();
        for (Notice notice : batch.announcements()) {
            if (notice.key() == null) {
                continue;
            }
            receivedKeys.add(sourceIdentity(notice.key().houseManageNo(), notice.key().noticeNo()));
        }

        OffsetDateTime changedAt = OffsetDateTime.ofInstant(batch.observedAt(), ZoneOffset.UTC);
        int missing = 0;
        // 식별자 통일(#162) 이전 원천값 행도 같은 원천으로 누락 판정합니다.
        List<Announcement> candidates = new ArrayList<>();
        for (String candidateSource : sourceWithAliases(batch.source())) {
            candidates.addAll(announcements.findBySource(candidateSource));
        }
        for (Announcement existing : candidates) {
            if (!"ACTIVE".equals(existing.sourceStatus()) || existing.supersededByAnnouncementId() != null) {
                continue;
            }
            if (receivedKeys.contains(sourceIdentity(existing.houseManageNo(), existing.noticeNo()))) {
                continue;
            }
            if (!isInQueryScope(existing, batch.scope())) {
                continue;
            }
            // upsert와 같이, 이미 더 최근 last_seen_at이 있으면 지연 COMPLETE 배치로 누락 처리하지 않음.
            if (existing.lastSeenAt() != null && changedAt.isBefore(existing.lastSeenAt())) {
                continue;
            }
            existing.applyState("MISSING_UNCONFIRMED", existing.cancellationEvidence(),
                    existing.revision() + 1L, changedAt);
            announcements.save(existing);
            missing++;
        }
        return missing;
    }

    /**
     * 기존 공고가 이번 조회 범위(날짜 창·지역)에 속하는지 확인함.
     * 공고일이 null이거나 지역 매칭이 안 되면 포함을 입증할 수 없어 false(상태 유지).
     */
    private boolean isInQueryScope(Announcement announcement, Scope scope) {
        LocalDate from = scope.from();
        LocalDate to = scope.to();
        if (from != null || to != null) {
            LocalDate noticeDate = announcement.noticeDate();
            if (noticeDate == null) {
                return false;
            }
            if (from != null && noticeDate.isBefore(from)) {
                return false;
            }
            if (to != null && noticeDate.isAfter(to)) {
                return false;
            }
        }
        if (!scope.regions().isEmpty()) {
            String announcementRegion = toStoredRegion(announcement.region());
            boolean matched = false;
            for (String scopeRegion : scope.regions()) {
                if (announcementRegion != null && announcementRegion.equals(toStoredRegion(scopeRegion))) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    private static String sourceIdentity(String houseManageNo, String noticeNo) {
        return houseManageNo + '\0' + noticeNo;
    }

    /**
     * 검토된 취소 근거 1건을 반영함. 공고 전체 상태를 바꿨으면 true(ERD 4절, V2 CHECK).
     *
     * <p>{@code entireNotice=true}이고 URL·공고일·확인 시각·원천 키가 있을 때만 CANCELED_CONFIRMED로 바꿈.
     * officialUrl은 V2 CHECK와 같은 HTTP(S) 패턴만 허용해, 무효 URL이 DB 예외로 뒤 취소를 막지 않게 함.
     * 부분 취소와 대상 공고 없음·이미 취소 확정은 false(상태 유지).
     * 취소 확정 공고는 이후 단순 재등장(upsert)만으로 ACTIVE가 되지 않음.
     */
    boolean applyCancellation(String source, Cancellation cancellation) {
        if (cancellation == null || !cancellation.entireNotice()) {
            return false;
        }
        if (cancellation.key() == null
                || isBlank(cancellation.key().houseManageNo())
                || isBlank(cancellation.key().noticeNo())
                || !isOfficialCancellationUrl(cancellation.officialUrl())
                || cancellation.publishedOn() == null
                || cancellation.verifiedAt() == null) {
            return false;
        }

        Optional<Announcement> found = announcements.findBySourceAndHouseManageNoAndNoticeNo(
                source, cancellation.key().houseManageNo(), cancellation.key().noticeNo());
        if (found.isEmpty()) {
            // 식별자 통일(#162) 이전 원천값으로 저장된 행도 같은 공고로 취소를 적용합니다.
            found = findByAliasSource(source, cancellation.key());
        }
        if (found.isEmpty()) {
            return false;
        }

        Announcement announcement = found.get();
        if ("CANCELED_CONFIRMED".equals(announcement.sourceStatus())) {
            return false;
        }

        Map<String, Object> evidence = buildCancellationEvidence(
                announcement, cancellation.officialUrl(), cancellation.publishedOn(), cancellation.verifiedAt(), null);

        OffsetDateTime changedAt = OffsetDateTime.ofInstant(cancellation.verifiedAt(), ZoneOffset.UTC);
        announcement.applyState("CANCELED_CONFIRMED", evidence, announcement.revision() + 1L, changedAt);
        announcements.save(announcement);
        return true;
    }

    private static Map<String, Object> buildCancellationEvidence(
            Announcement announcement,
            String officialUrl,
            LocalDate publishedOn,
            Instant verifiedAt,
            Long confirmedByAdministratorId) {
        Map<String, Object> key = new LinkedHashMap<>();
        key.put("houseManageNo", announcement.houseManageNo());
        key.put("noticeNo", announcement.noticeNo());
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("key", key);
        evidence.put("officialUrl", officialUrl);
        evidence.put("publishedOn", publishedOn.toString());
        evidence.put("verifiedAt", verifiedAt.toString());
        evidence.put("entireNotice", true);
        if (confirmedByAdministratorId != null) {
            evidence.put("confirmedByAdministratorId", confirmedByAdministratorId);
        }
        return evidence;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** V2 officialUrl CHECK와 동일한 HTTP(S)·비공백 경로 검사. */
    private static boolean isOfficialCancellationUrl(String url) {
        return url != null && OFFICIAL_CANCELLATION_URL.matcher(url).matches();
    }

    /**
     * upsert 한 건의 결과.
     */
    public enum Change {INSERTED, REVISED, UNCHANGED, FAILED}

    /**
     * 한 번의 수집 실행 결과. {@code source}는 원천 이름(예: 청약홈), {@code observedAt}은 수집 시각입니다.
     * compact 생성자에서 목록을 방어 복사해, 넘겨준 뒤 원본 목록이 바뀌어도 영향이 없게 합니다.
     */
    public record AnnouncementBatch(String source, Scope scope, Instant observedAt, Evidence evidence,
                                    List<Notice> announcements, List<Cancellation> cancellations) {
        public AnnouncementBatch {
            announcements = List.copyOf(announcements);
            cancellations = List.copyOf(cancellations);
        }
    }

    /**
     * 조회 범위(기간·지역). 범위가 다른 두 수집 결과를 비교해 누락으로 판단하면 안 됩니다.
     */
    public record Scope(String key, LocalDate from, LocalDate to, Set<String> regions) {
        public Scope {
            regions = Set.copyOf(regions);
        }
    }

    /**
     * 완전 수집 증거. 받은 행 수·고유 키 수·기대 행 수·페이지별 성공 여부로 "전부 받았음"을 입증합니다.
     */
    public record Evidence(Outcome outcome, int receivedRows, int distinctKeys, Integer expectedRows,
                           String countBasis, List<PageEvidence> pages) {
        public Evidence {
            pages = List.copyOf(pages);
        }
    }

    /**
     * COMPLETE만 누락 처리 근거가 됩니다. PARTIAL·FAILED는 기존 상태를 유지합니다.
     */
    public enum Outcome {COMPLETE, PARTIAL, FAILED}

    public record PageEvidence(int page, int receivedRows, boolean succeeded) {
    }

    /**
     * 원천 공고 식별 키. DB의 UNIQUE(source, house_manage_no, notice_no)와 대응합니다.
     */
    public record SourceKey(String houseManageNo, String noticeNo) {
    }

    /**
     * 정규화된 공고 1건. sourceAddress는 원천 공급주소 원문으로, 단지 연결과 별개로 보존합니다.
     * housingAreaCodes는 검증된 주택건설지역 코드이며, 원천에 없으면 빈 목록이 아니라 null입니다.
     */
    public record Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                         String sourceAddress, String housingClassification, List<String> housingAreaCodes,
                         List<Model> models, List<ScheduleSlot> schedules, List<MissingField> missingFields,
                         RecruitmentMetadata recruitment, List<ComplexInput> complexes, RegulatedArea regulatedArea) {
        /** 규제지역 정보를 주지 않는 원천(LH·잔여세대·임의공급 등)용. "규제 아님"이 아니라 값 없음으로 둡니다. */
        public Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                      String sourceAddress, String housingClassification, List<String> housingAreaCodes,
                      List<Model> models, List<ScheduleSlot> schedules, List<MissingField> missingFields,
                      RecruitmentMetadata recruitment, List<ComplexInput> complexes) {
            this(key, title, region, noticeDate, officialUrl, sourceAddress, housingClassification, housingAreaCodes,
                    models, schedules, missingFields, recruitment, complexes, null);
        }

        public Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                      String sourceAddress, String housingClassification, List<String> housingAreaCodes,
                      List<Model> models, List<ScheduleSlot> schedules, List<MissingField> missingFields,
                      RecruitmentMetadata recruitment) {
            this(key, title, region, noticeDate, officialUrl, sourceAddress, housingClassification, housingAreaCodes,
                    models, schedules, missingFields, recruitment, null);
        }

        public Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                      String sourceAddress, String housingClassification, List<String> housingAreaCodes,
                      List<Model> models, List<ScheduleSlot> schedules, List<MissingField> missingFields) {
            this(key, title, region, noticeDate, officialUrl, sourceAddress, housingClassification, housingAreaCodes,
                    models, schedules, missingFields, null);
        }

        public Notice {
            housingAreaCodes = housingAreaCodes == null ? null : List.copyOf(housingAreaCodes);
            models = distinctModels(models);
            if (complexes == null && models.stream().anyMatch(model ->
                    model.complexKey() != null || !Objects.equals(model.modelKey(), model.modelNo()))) {
                complexes = List.of();
            }
            complexes = complexes == null ? null : List.copyOf(complexes);
            if (complexes != null && complexes.stream().map(ComplexInput::complexKey).distinct().count() != complexes.size()) {
                throw new IllegalArgumentException("중복 단지 키입니다.");
            }
            schedules = List.copyOf(schedules);
            missingFields = List.copyOf(missingFields);
            regulatedArea = regulatedArea == null ? new RegulatedArea(null, null) : regulatedArea;
        }
    }

    /**
     * 청약홈 APT 상세의 규제지역 원문(투기과열지구 SPECLT_RDN_EARTH_AT, 조정대상지역 MDAT_TRGET_AREA_SECD).
     * 원천에 값이 없으면 null이며 "규제 아님"과 다릅니다. 모르는 코드도 원문 그대로 두고 해석은
     * {@link EligibilitySource.RegulationStatus#fromSource}에서만 합니다.
     */
    public record RegulatedArea(String speculativeOverheated, String adjustmentArea) {
        public RegulatedArea {
            speculativeOverheated = isBlank(speculativeOverheated) ? null : speculativeOverheated.strip();
            adjustmentArea = isBlank(adjustmentArea) ? null : adjustmentArea.strip();
        }
    }

    private static List<Model> distinctModels(List<Model> models) {
        Map<String, Model> known = new LinkedHashMap<>();
        List<Model> result = new ArrayList<>();
        for (Model model : models) {
            if (model.modelKey() == null || model.modelKey().isBlank()) {
                result.add(model);
                continue;
            }
            Model previous = known.putIfAbsent(model.modelKey(), model);
            if (previous == null) {
                result.add(model);
            } else if (!previous.equals(model)) {
                throw new IllegalArgumentException("하나의 주택형 키에 서로 다른 원천 값이 있습니다.");
            }
        }
        return List.copyOf(result);
    }

    /** 원천 근거로 단지와 좌표를 확인한 경우만 명시 계약으로 전달합니다. */
    public record ComplexInput(String complexKey, String name, String address, boolean verified, VerifiedCoordinates coordinates) {
        public ComplexInput {
            if (complexKey == null || complexKey.isBlank() || (coordinates != null && !verified)) {
                throw new IllegalArgumentException("검증한 단지에만 확인 좌표를 저장할 수 있습니다.");
            }
        }
    }

    public record VerifiedCoordinates(BigDecimal latitude, BigDecimal longitude, String source, OffsetDateTime verifiedAt) {
        public VerifiedCoordinates {
            if (latitude == null || longitude == null || source == null || source.isBlank() || verifiedAt == null
                    || latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0
                    || longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
                throw new IllegalArgumentException("검증한 좌표와 원천이 필요합니다.");
            }
        }
    }

    public record RecruitmentMetadata(HousingType housingType, RecruitmentType recruitmentType,
                                      RemainingSupplyKind remainingSupplyKind, String beforeSourceNoticeNo, String lhPanId) {
        public RecruitmentMetadata {
            java.util.Objects.requireNonNull(housingType);
            java.util.Objects.requireNonNull(recruitmentType);
            if ((recruitmentType == RecruitmentType.REMAINING) != (remainingSupplyKind != null)
                    || (lhPanId != null && lhPanId.isBlank())) {
                throw new IllegalArgumentException("공고 모집 유형과 원천 식별자를 확인해야 합니다.");
            }
        }
    }

    public enum HousingType {
        PRIVATE_APT, PUBLIC_SALE, HAPPY_RENTAL, NATIONAL_RENTAL, PURCHASE_RENTAL, OFFICETEL_URBAN, JEONSE_RENTAL, UNKNOWN
    }

    public enum RecruitmentType { MAIN, REMAINING, UNKNOWN }

    public enum RemainingSupplyKind { POST_UNRANKED, OPTIONAL_SUPPLY, ILLEGAL_RESUPPLY, UNKNOWN }

    /**
     * 원천 주택형. sourceSupplyCounts는 원천의 공급 유형별 세대 수 원문이며 값이 null인 항목도 보존합니다.
     * 면적·가격·특별공급 총계는 확인하지 못하면 null입니다(ERD 2절).
     */
    public record Model(String modelKey, String modelNo, String complexKey, String name, BigDecimal exclusiveAreaM2,
                        Long topPriceWon, Integer specialHouseholdTotal, Map<String, Integer> sourceSupplyCounts) {
        public Model(String modelNo, String name, BigDecimal exclusiveAreaM2, Long topPriceWon,
                     Integer specialHouseholdTotal, Map<String, Integer> sourceSupplyCounts) {
            this(modelNo, modelNo, null, name, exclusiveAreaM2, topPriceWon, specialHouseholdTotal, sourceSupplyCounts);
        }

        public Model {
            if (modelNo != null && !modelNo.isBlank() && (modelKey == null || modelKey.isBlank())) {
                throw new IllegalArgumentException("주택형 원천 번호를 보존할 안정 키가 필요합니다.");
            }
            // Map.copyOf는 원천의 명시적 null 수량을 거부합니다.
            sourceSupplyCounts = Collections.unmodifiableMap(new LinkedHashMap<>(sourceSupplyCounts));
        }
    }

    /**
     * 원천에서 확인하지 못한 상세 응답 경로와 사유.
     */
    public record MissingField(String field, String cause) {
    }

    /**
     * 일정 슬롯. key가 같으면 같은 일정으로 보고 ID를 유지합니다(날짜 정정 시 ID 유지).
     */
    public record ScheduleSlot(String key, String supplyType, String type, String area,
                               LocalDate startsOn, LocalDate endsOn) {
    }

    /**
     * 공식 취소 근거. entireNotice=true일 때만 공고 전체 취소로 처리합니다.
     */
    public record Cancellation(SourceKey key, String officialUrl, LocalDate publishedOn, Instant verifiedAt,
                               boolean entireNotice) {
    }

    public record CancellationConfirmation(String officialUrl, LocalDate publishedOn, boolean entireNotice) {
    }

    public record RecordedSync(long importBatchId, Outcome outcome, SyncResult counts, List<RecordedNotice> notices) {
        public RecordedSync(long importBatchId, Outcome outcome, SyncResult counts) {
            this(importBatchId, outcome, counts, List.of());
        }

        public RecordedSync {
            notices = List.copyOf(notices);
        }
    }

    public record RecordedNotice(SourceKey key, Long announcementId, Long revision, Change change) { }


    public record SyncResult(int inserted, int revised, int unchanged, int missing, int canceled) {
    }
}
