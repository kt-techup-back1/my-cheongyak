package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatch;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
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
import java.time.Clock;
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
import java.util.stream.Collectors;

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
    private final Clock clock;

    public AnnouncementImportService(AnnouncementRepository announcements, AnnouncementImportBatchRepository batches,
                                     NoticeComplexRepository complexes, NoticeHousingModelRepository models,
                                     NoticeSupplyRepository supplies, NoticeQuantityRepository quantities,
                                     NoticeScheduleRepository schedules, TransactionTemplate transaction,
                                     Clock clock) {
        this(announcements, batches, complexes, models, supplies, quantities, schedules, transaction, null, clock);
    }

    @Autowired
    public AnnouncementImportService(AnnouncementRepository announcements, AnnouncementImportBatchRepository batches,
                                     NoticeComplexRepository complexes, NoticeHousingModelRepository models,
                                     NoticeSupplyRepository supplies, NoticeQuantityRepository quantities,
                                     NoticeScheduleRepository schedules, TransactionTemplate transaction,
                                     ManualImportFence fence, Clock clock) {
        this.fence = fence;
        this.announcements = announcements;
        this.batches = batches;
        this.complexes = complexes;
        this.models = models;
        this.supplies = supplies;
        this.quantities = quantities;
        this.schedules = schedules;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** 관리자가 공식 근거로 확인한 공고 전체 취소를 반영합니다. */
    public void confirmCancellation(long administratorId, long announcementId, CancellationConfirmation evidence) {
        if (evidence == null
                || !evidence.entireNotice()
                || !isOfficialCancellationUrl(evidence.officialUrl())
                || NoticeLinks.publicLink(evidence.officialUrl()) == null
                || evidence.publishedOn() == null
                || evidence.publishedOn().isAfter(LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul"))))) {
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
            Instant verifiedAt = clock.instant();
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
     *       MISSING_UNCONFIRMED로 바꿉니다. PARTIAL·FAILED면 누락 처리를 하지 않습니다.
     *       기존 공고가 있는 범위나 요청 지역에서 0건이 오면 COMPLETE여도 PARTIAL로 낮춰 기록하고 누락 처리를 보류합니다(#418).</li>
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
        try {
            if (Boolean.TRUE.equals(write(batch, manual, () -> holdsMissingForEmptyResponse(batch)))) {
                failed = true;
            }
            AnnouncementBatch recordedBatch = adjustedOutcome(batch, failed);
            Integer changed = write(batch, manual, () -> markMissing(recordedBatch));
            missing = changed == null ? 0 : changed;
            if (missing > 0) {
                LOG.warn("이번 수집에 없는 공고를 누락 처리했습니다. source={} scope={} receivedRows={} missing={}",
                        batch.source(), batch.scope().key(), batch.evidence().receivedRows(), missing);
            }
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
                        evidence.countBasis(), evidence.pages(), evidence.emptyRegions()),
                batch.announcements(), batch.cancellations());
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
        if (!authoritativeFacts && existing.isPresent()) {
            notice = preserveKnownModelFacts(notice, existing.get().id());
        }
        boolean reviseMainPrivateApt = existing.isPresent()
                && canReviseConfirmedMainPrivateApt(existing.get(), notice, outcome);
        if (existing.isPresent()) {
            notice = preserveConfirmedClassificationAndRecruitmentType(
                    notice, existing.get(), reviseMainPrivateApt);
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
            recordHousingType(created, notice, false);
            recordRegulatedArea(created, notice.regulatedArea());
            created.applyState("ACTIVE", null, 1L, seenAt);
            created.markSeen(seenAt);
            Announcement saved = announcements.save(created);
            // 단지·주택형·공급·수량·일정은 공고 ID가 생긴 뒤에 연결함.
            syncChildren(saved, notice, outcome, authoritativeFacts);
            return recordedNotice(key, saved, Change.INSERTED);
        }

        Announcement announcement = existing.get();
        boolean contentChanged = !fingerprint.equals(announcement.noticeFingerprint());
        // MISSING_UNCONFIRMED → ACTIVE 재등장만 상태 전이로 봄. 취소 확정 공고는 단순 재등장으로 ACTIVE가 되지 않음(#65).
        boolean reappearedFromMissing = "MISSING_UNCONFIRMED".equals(announcement.sourceStatus());

        boolean housingTypeChanged = recordHousingType(announcement, notice, reviseMainPrivateApt);
        boolean regulatedAreaChanged = recordRegulatedArea(announcement, notice.regulatedArea());

        // 판정 지문이 같아도(재등장 포함) COMPLETE면 관계(빈 단지·0 수량·보존 일정 공급 연결)를 다시 맞추고,
        // 그 밖의 결과는 명시 단지만 반영함. 지문 밖 공개 단지·좌표 변경은 조회 revision만 올림(G4-CHATGPT-01·FINAL-01B).
        boolean publicComplexChanged = false;
        Set<String> coordinateGaps = announcement.coordinateGaps();
        // TODO(강영훈, #236): 청약 신청에 영향을 주는 값이 바뀌면 정정 사건을 기록합니다.
        //   - 대상은 전체 수집에서 확인된 일정·분양가·공급 세대수 변경이며, 같은 트랜잭션에서 정정 Outbox에 남깁니다.
        //   - 부분 수집은 기록하지 않습니다. 오탈자뿐인지는 현재 데이터로 판별할 수 없으므로 이를 추론하는 필터를 두지 않습니다(07 구현 명세 "오탈자 판별의 한계").
        //   - 원천의 정정 근거 없이 지문만 바뀐 수집(제목·주소 등)은 기록하지 않습니다(07 구현 명세).
        //   - 사건 근거는 evidenceAuthority=원천 구분, evidenceReference=`value-change:{공고ID}:{새 revision}`입니다. revision을 올린 같은 트랜잭션에서 한 건만 기록합니다(07 구현 명세 "정정 사건 식별 기준").
        //   - 수집 배치 증거 ID는 공고별 쓰기가 끝난 뒤에 생겨 쓰지 않습니다.
        //   - 값이 있던 항목의 변경과, 원천이 비워 둔 것으로 기록된 항목의 채움(최초 수집 제외)을 기록합니다. 먼저 MissingField에 구조화된 종류(SOURCE_OMITTED 등)를 추가해야 채움을 구분할 수 있습니다.
        //   - 수집 보강(부분 수집·해석 불가였던 항목)과 원천 근거 없는 지문 변경은 기록하지 않습니다.
        //   - 취소가 확정된(CANCELED_CONFIRMED) 공고에는 정정 사건을 만들지 않습니다(#235·#187 기준).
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
        keepOpenCoordinateGaps(announcement, coordinateGaps);

        if (!contentChanged && !reappearedFromMissing && !publicComplexChanged
                && !regulatedAreaChanged && !housingTypeChanged) {
            announcement.markSeen(seenAt);
            announcements.save(announcement);
            return recordedNotice(key, announcement, Change.UNCHANGED);
        }

        // 내용·상태·공개 단지 정보·규제지역·주택 유형 중 하나라도 바뀌면 revision과 updated_at을 함께 올림.
        // 단순 좌표 보강은 정정 사건이 아니며, 정정 Outbox는 확정 근거가 있을 때 AnnouncementLineageService만 기록함.
        String nextStatus = reappearedFromMissing ? "ACTIVE" : announcement.sourceStatus();
        announcement.applyState(nextStatus, announcement.cancellationEvidence(),
            announcement.revision() + 1L, seenAt);
        announcement.markSeen(seenAt);
        announcements.save(announcement);
        return recordedNotice(key, announcement, Change.REVISED);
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
            missing, notice.recruitment(), notice.complexes(), notice.regulatedArea(), notice.housingType());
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
     * 저장된 지문이 {@code fixture:}로 시작하는 초기 표본인지 판별합니다(#404).
     * 공식 재수집으로 지문이 바뀐 뒤에는 일반 수집 공고와 같게 처리합니다.
     */
    private static boolean isFixtureSample(Announcement existing) {
        return existing.noticeFingerprint() != null && existing.noticeFingerprint().startsWith("fixture:");
    }

    /**
     * 본청약(MAIN)으로 확인된 PRIVATE_APT 공고를 이번 배치가 비분양(UNKNOWN)으로 정정할 수 있는지 판별합니다(#404).
     * COMPLETE 배치의 명시적 반증(UNKNOWN)이면서 fixture 표본이 아닐 때만 정정을 허용합니다.
     */
    private static boolean canReviseConfirmedMainPrivateApt(Announcement existing, Notice notice, Outcome outcome) {
        return outcome == Outcome.COMPLETE
                && !isFixtureSample(existing)
                && notice.recruitment() == null
                && "PRIVATE_APT".equals(existing.housingType())
                && "MAIN".equals(existing.recruitmentType())
                && notice.housingType() == HousingType.UNKNOWN;
    }

    /**
     * 유형 정정이 허용되지 않는 배치·코드 누락·fixture 표본·LH 후속 수집에서 이미 확인된 주택 분류와 모집 주택 유형을 보존합니다(#404).
     */
    private static Notice preserveConfirmedClassificationAndRecruitmentType(Notice notice, Announcement existing,
                                                                            boolean reviseMainPrivateApt) {
        String classification = notice.housingClassification();
        String existingClassification = existing.housingClassification();
        boolean hasConfirmedClassification = existingClassification != null && !"UNKNOWN".equals(existingClassification);
        boolean confirmedMainPrivateApt = notice.recruitment() == null
                && "PRIVATE_APT".equals(existing.housingType())
                && "MAIN".equals(existing.recruitmentType());
        if (hasConfirmedClassification) {
            if (confirmedMainPrivateApt) {
                if (!reviseMainPrivateApt) {
                    classification = existingClassification;
                }
            } else if (classification == null || "UNKNOWN".equals(classification)) {
                classification = existingClassification;
            }
        }

        RecruitmentMetadata recruitment = notice.recruitment();
        if (recruitment != null && recruitment.housingType() == HousingType.UNKNOWN
                && existing.housingType() != null && !"UNKNOWN".equals(existing.housingType())) {
            recruitment = new RecruitmentMetadata(
                    HousingType.valueOf(existing.housingType()),
                    recruitment.recruitmentType(),
                    recruitment.remainingSupplyKind(),
                    recruitment.beforeSourceNoticeNo(),
                    recruitment.lhPanId());
        }

        if (Objects.equals(classification, notice.housingClassification()) && recruitment == notice.recruitment()) {
            return notice;
        }
        return new Notice(
                notice.key(),
                notice.title(),
                notice.region(),
                notice.noticeDate(),
                notice.officialUrl(),
                notice.sourceAddress(),
                classification,
                notice.housingAreaCodes(),
                notice.models(),
                notice.schedules(),
                notice.missingFields(),
                recruitment,
                notice.complexes(),
                notice.regulatedArea(),
                notice.housingType());
    }

    /**
     * Notice 필드를 Announcement.Content로 옮김. missingFields도 엔티티 JSON 형태로 변환함.
     */
    private void applyContent(Announcement target, Notice notice, String fingerprint) {
        target.applyContent(toAnnouncementContent(notice, fingerprint));
        if (notice.recruitment() != null) {
            var metadata = notice.recruitment();
            String resolvedHousingType = metadata.housingType().name();
            if (metadata.housingType() == HousingType.UNKNOWN
                    && target.housingType() != null && !"UNKNOWN".equals(target.housingType())) {
                resolvedHousingType = target.housingType();
            }
            target.recordRecruitment(resolvedHousingType, metadata.recruitmentType().name(),
                    metadata.remainingSupplyKind() == null ? null : metadata.remainingSupplyKind().name());
            target.recordSourceLineage(metadata.beforeSourceNoticeNo(), metadata.lhPanId());
        }
    }

    /**
     * 지문 밖 본청약 주택 유형을 저장하고, 이미 확인된 값이 바뀌었으면 true를 돌려줍니다(#404).
     * 코드 누락·미등록(null)은 기존 확인 값을 보존하며, UNKNOWN에서 처음 채우는 것은 수집 보강이므로 revision을 올리지 않습니다.
     * {@link #canReviseConfirmedMainPrivateApt}가 허용한 경우에만 기존 PRIVATE_APT를 UNKNOWN으로 되돌리고 revision을 올립니다.
     */
    private static boolean recordHousingType(Announcement target, Notice notice, boolean reviseMainPrivateApt) {
        if (notice.recruitment() != null || notice.housingType() == null) {
            return false;
        }
        String current = target.housingType();
        HousingType incoming = notice.housingType();
        if (incoming == HousingType.UNKNOWN) {
            if (reviseMainPrivateApt) {
                target.recordHousingType(HousingType.UNKNOWN.name());
                return true;
            }
            return false;
        }
        String next = incoming.name();
        if (next.equals(current)) {
            return false;
        }
        target.recordHousingType(next);
        return !"UNKNOWN".equals(current);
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

    /** 내용이 바뀌면 누락 기록을 새로 쓰므로, 아직 좌표가 없는 단지의 기록만 남깁니다(#256). */
    private void keepOpenCoordinateGaps(Announcement announcement, Set<String> gaps) {
        if (gaps.isEmpty()) {
            return;
        }
        Set<String> withoutCoordinates = complexes.findByAnnouncementId(announcement.id()).stream()
            .filter(row -> !row.coordinatesVerified())
            .map(NoticeComplex::complexKey)
            .collect(Collectors.toSet());
        gaps.retainAll(withoutCoordinates);
        announcement.recordCoordinateGaps(gaps);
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
            if (point != null && (!row.coordinatesVerified() || !point.verifiedAt().isBefore(row.coordinateVerifiedAt()))) {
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
            notice.missingFields(), notice.recruitment(), notice.complexes(), notice.regulatedArea(), notice.housingType());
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
                if (count != null || !counts.containsKey(key)) {
                    counts.put(key, count);
                }
            });
            return new Model(model.modelKey(), model.modelNo(), prefer(model.complexKey(), prior.complexKey()),
                    prefer(model.name(), prior.name()), prefer(model.exclusiveAreaM2(), prior.exclusiveAreaM2()),
                    prefer(model.topPriceWon(), prior.topPriceWon()),
                    prefer(model.specialHouseholdTotal(), prior.specialHouseholdTotal()), counts);
        }).toList();
        return new Notice(notice.key(), notice.title(), notice.region(), notice.noticeDate(), notice.officialUrl(),
                notice.sourceAddress(), notice.housingClassification(), notice.housingAreaCodes(), merged,
                notice.schedules(), notice.missingFields(), notice.recruitment(), notice.complexes(),
                notice.regulatedArea(), notice.housingType());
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
     * 불완전 기간(시작·종료 한쪽만 있음)은 필드 단위로 합치지 않고 기존 날짜 쌍을 통째로 유지함.
     */
    private static ScheduleSlot effectiveScheduleSlot(ScheduleSlot slot, NoticeSchedule existing,
                                                      boolean schedulesAuthoritative) {
        if (schedulesAuthoritative || existing == null) {
            return slot;
        }
        boolean incompletePeriod = slot.startsOn() == null || slot.endsOn() == null;
        if (incompletePeriod) {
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
            notice.missingFields(), notice.recruitment(), notice.complexes(), notice.regulatedArea(), notice.housingType());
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

        OffsetDateTime changedAt = OffsetDateTime.ofInstant(batch.observedAt(), ZoneOffset.UTC);
        List<Announcement> absent = findAbsent(batch);
        for (Announcement existing : absent) {
            existing.applyState("MISSING_UNCONFIRMED", existing.cancellationEvidence(),
                    existing.revision() + 1L, changedAt);
            announcements.save(existing);
        }
        return absent.size();
    }

    /**
     * 기존 ACTIVE 공고가 있는데 원천이 정상 응답으로 0건을 줬는지 확인함(#418).
     *
     * <p>공고가 한꺼번에 모두 사라지는 일보다 원천의 일시적인 빈 응답일 가능성이 커서 누락의 근거로 쓰지 않음.
     * 지역별로 따로 요청하는 수집은 한 지역만 비어도 같은 상황으로 봄.
     */
    private boolean holdsMissingForEmptyResponse(AnnouncementBatch batch) {
        Evidence evidence = batch.evidence();
        boolean allEmpty = evidence.receivedRows() == 0;
        if (evidence.outcome() != Outcome.COMPLETE || (!allEmpty && evidence.emptyRegions().isEmpty())) {
            return false;
        }
        Set<String> emptyRegions = evidence.emptyRegions().stream()
                .map(AnnouncementImportService::toStoredRegion).collect(Collectors.toSet());
        long held = findAbsent(batch).stream()
                .filter(existing -> allEmpty || emptyRegions.contains(toStoredRegion(existing.region())))
                .count();
        if (held == 0) {
            return false;
        }
        LOG.warn("기존 공고가 있는 범위에서 0건을 받아 누락 처리를 보류합니다. "
                        + "source={} scope={} receivedRows={} emptyRegions={} heldNotices={}",
                batch.source(), batch.scope().key(), evidence.receivedRows(), evidence.emptyRegions(), held);
        return true;
    }

    /** 조회 범위에 속하는 ACTIVE 공고 중 이번 배치에 없는 공고. */
    private List<Announcement> findAbsent(AnnouncementBatch batch) {
        Set<String> receivedKeys = new LinkedHashSet<>();
        for (Notice notice : batch.announcements()) {
            if (notice.key() == null) {
                continue;
            }
            receivedKeys.add(sourceIdentity(notice.key().houseManageNo(), notice.key().noticeNo()));
        }

        OffsetDateTime changedAt = OffsetDateTime.ofInstant(batch.observedAt(), ZoneOffset.UTC);
        List<Announcement> absent = new ArrayList<>();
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
            absent.add(existing);
        }
        return absent;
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
     * {@code emptyRegions}는 지역별로 따로 요청했을 때 0건이 온 지역이며, 누락 판정 보류에만 쓰고 저장하지 않습니다(#418).
     */
    public record Evidence(Outcome outcome, int receivedRows, int distinctKeys, Integer expectedRows,
                           String countBasis, List<PageEvidence> pages, Set<String> emptyRegions) {
        public Evidence {
            pages = List.copyOf(pages);
            emptyRegions = Set.copyOf(emptyRegions);
        }

        public Evidence(Outcome outcome, int receivedRows, int distinctKeys, Integer expectedRows,
                        String countBasis, List<PageEvidence> pages) {
            this(outcome, receivedRows, distinctKeys, expectedRows, countBasis, pages, Set.of());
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
                         RecruitmentMetadata recruitment, List<ComplexInput> complexes, RegulatedArea regulatedArea,
                         HousingType housingType) {
        /** 본청약 주택 유형을 별도로 넘기지 않는 기존 호출부용. 기존 확인 값을 덮어쓰지 않습니다. */
        public Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                      String sourceAddress, String housingClassification, List<String> housingAreaCodes,
                      List<Model> models, List<ScheduleSlot> schedules, List<MissingField> missingFields,
                      RecruitmentMetadata recruitment, List<ComplexInput> complexes, RegulatedArea regulatedArea) {
            this(key, title, region, noticeDate, officialUrl, sourceAddress, housingClassification, housingAreaCodes,
                    models, schedules, missingFields, recruitment, complexes, regulatedArea, null);
        }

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
