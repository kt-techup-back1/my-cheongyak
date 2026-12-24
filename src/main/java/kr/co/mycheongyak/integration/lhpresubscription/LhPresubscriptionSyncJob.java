package kr.co.mycheongyak.integration.lhpresubscription;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
import kr.co.mycheongyak.integration.lh.LhMapperSupport;
import kr.co.mycheongyak.integration.lh.SyncJobSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * LH <strong>사전청약</strong> 공고 수집 1회를 진행합니다: 목록·상세·공급 조회 → 변환 → 완전성 증거 작성 → 저장 요청.
 *
 * <h2>왜 필요한가</h2>
 * 일반 LH 공고와 분리된 사전청약 API({@code lhLeaseNoticeBfh*})를 청약홈과 같은 주기로 수집하기 위함입니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * 외부 HTTP 통신({@link LhPresubscriptionClient})과 변환({@link LhPresubscriptionMapper}), 완전성 판정,
 * 중복 실행 방지까지만 맡습니다. 실제 DB 저장은 외부 통신이 끝난 뒤 {@link AnnouncementImportService}에 위임하며,
 * 통신 중에는 DB 트랜잭션을 열지 않습니다. 일반 LH 공고 수집은 {@code integration.lh.LhAnnouncementSyncJob}이 담당합니다.
 *
 * <h2>정기 수집 주기</h2>
 * 청약홈({@code AnnouncementSyncJob})과 동일하게 최근 공고는 기본 1시간마다 최근 60일, 전체 공고는 기본 24시간마다 실행합니다.
 * 기본값은 {@code my-cheongyak.lh-presubscription.sync-enabled=false}로 꺼져 있습니다.
 *
 * <h2>합의 필요 · 주의</h2>
 * MVP(#189) 승인 범위는 일반 LH 3종입니다. 사전청약의 정기 수집 활성화 여부, 저장 {@code source} 이름
 * (현재 {@code LH_PRESUBSCRIPTION}), 전체 수집 시 필수 게시 기간 창(현재 기본 365일)은 담당자와 합의 필요합니다.
 * 동시 실행은 {@code running} 플래그로 막으며, 중복 호출 시 {@link IllegalStateException}을 던집니다.
 */
@Component
public class LhPresubscriptionSyncJob {
    private static final String SOURCE_NAME = "LH_PRESUBSCRIPTION";
    private static final String COUNT_BASIS = "TOTALCOUNT";
    private static final int MAX_PAGES = 100;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final LhPresubscriptionClient client;
    private final LhPresubscriptionMapper mapper;
    private final AnnouncementImportService importService;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Value("${my-cheongyak.lh-presubscription.sync-enabled:false}")
    private boolean syncEnabled;

    @Value("${my-cheongyak.lh-presubscription.sync-window-days:60}")
    private int syncWindowDays;

    @Value("${my-cheongyak.lh-presubscription.full-sync-window-days:365}")
    private int fullSyncWindowDays;

    @Value("${my-cheongyak.lh-presubscription.sync-regions:서울,경기}")
    private String syncRegions;

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     *
     * @param client        LH 사전청약 공고 API 클라이언트
     * @param mapper        LH 사전청약 공고 원천 변환기
     * @param importService 공고 저장 서비스
     * @param clock         수집 기준 시각 시계
     */
    @Autowired
    public LhPresubscriptionSyncJob(LhPresubscriptionClient client, LhPresubscriptionMapper mapper,
                                    AnnouncementImportService importService, Clock clock) {
        this.client = client;
        this.mapper = mapper;
        this.importService = importService;
        this.clock = clock;
    }

    LhPresubscriptionSyncJob(LhPresubscriptionClient client, LhPresubscriptionMapper mapper,
                             AnnouncementImportService importService) {
        this(client, mapper, importService, Clock.systemUTC());
    }

    /**
     * 최근 사전청약 공고 정기 수집입니다. {@code sync-enabled=false}이면 아무 작업도 하지 않습니다.
     * 한국 날짜 기준 최근 {@code sync-window-days}일(기본 60일)을 {@code sync-delay}(기본 1시간) 간격으로 수집합니다.
     */
    @Scheduled(fixedDelayString = "${my-cheongyak.lh-presubscription.sync-delay:PT1H}")
    public void syncScheduled() {
        SyncJobSupport.runIfEnabled(syncEnabled, () -> sync(SyncJobSupport.recentScope(
            "LH사전청약-최근", clock, syncWindowDays, SyncJobSupport.parseRegions(syncRegions)), List.of()));
    }

    /**
     * 전체 사전청약 공고 정기 수집입니다. {@code sync-enabled=false}이면 아무 작업도 하지 않습니다.
     * 사전청약 목록 API는 게시 기간이 필수이므로 기본 {@code full-sync-window-days}일(365일) 창으로
     * {@code full-sync-delay}(기본 24시간) 간격으로 수집합니다.
     */
    @Scheduled(fixedDelayString = "${my-cheongyak.lh-presubscription.full-sync-delay:PT24H}")
    public void syncFullScheduled() {
        SyncJobSupport.runIfEnabled(syncEnabled, () -> sync(SyncJobSupport.windowScope(
            "LH사전청약-전체", clock, fullSyncWindowDays, SyncJobSupport.parseRegions(syncRegions)), List.of()));
    }

    /**
     * 지정한 범위의 LH 사전청약 공고를 수집해 저장합니다.
     *
     * @param scope                 조회 범위(기간·지역)
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 저장 결과 건수
     * @throws IllegalStateException 이미 다른 LH 사전청약 수집이 실행 중일 때
     */
    public SyncResult sync(Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations, importService::apply);
    }

    /**
     * 지정한 범위의 LH 사전청약 공고를 수집하고 배치 증거와 함께 저장합니다.
     *
     * @param scope                 조회 범위(기간·지역)
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 기록된 배치 증거와 저장 건수
     * @throws IllegalStateException 이미 다른 LH 사전청약 수집이 실행 중일 때
     */
    public RecordedSync syncWithEvidence(Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations, importService::applyWithEvidence);
    }

    /**
     * 관리자 수동 수집 실행권 아래에서 LH 사전청약 공고를 수집하고 저장합니다.
     *
     * @param run                   수동 수집 실행권
     * @param scope                 조회 범위(기간·지역). 기간이 없으면 최근 {@code full-sync-window-days}일
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 기록된 배치 증거와 저장 건수
     * @throws IllegalStateException 이미 다른 LH 사전청약 수집이 실행 중일 때
     */
    public RecordedSync syncWithEvidence(ManualImportRun run, Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations,
            batch -> importService.applyWithEvidence(run, ManualImportRun.Stage.LH_PRESUBSCRIPTION, batch));
    }

    private <T> T sync(Scope scope, List<Cancellation> reviewedCancellations,
                       Function<AnnouncementBatch, T> persist) {
        return SyncJobSupport.sync(running, "LH 사전청약 공고 수집이 이미 실행 중입니다.",
            () -> fetchBatch(scope, reviewedCancellations), persist);
    }

    private AnnouncementBatch fetchBatch(Scope scope, List<Cancellation> reviewedCancellations) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        LocalDate from = scope.from() != null ? scope.from() : today.minusDays(fullSyncWindowDays);
        LocalDate to = scope.to() != null ? scope.to() : today;
        Set<String> allowedRegions = normalizeRegions(scope.regions());

        List<PageEvidence> pageEvidences = new java.util.ArrayList<>();
        List<Notice> notices = new java.util.ArrayList<>();
        Set<SourceKey> seenKeys = new HashSet<>();

        int totalReceivedRows = 0;
        Integer expectedRows = null;
        boolean allPagesSucceeded = true;
        boolean allEnrichmentsSucceeded = true;
        boolean expectedCountKnown = true;
        boolean countDrifted = false;
        boolean hasDuplicateKey = false;
        boolean hasMappingFailure = false;
        int page = 1;

        while (true) {
            if (page > MAX_PAGES) {
                allPagesSucceeded = false;
                break;
            }
            RawPage rawPage = client.fetchAnnouncements(from, to, page);
            pageEvidences.add(new PageEvidence(rawPage.page(), rawPage.rows().size(), rawPage.succeeded()));
            if (!rawPage.succeeded()) {
                allPagesSucceeded = false;
                break;
            }

            if (rawPage.allCount() == null) {
                expectedCountKnown = false;
            } else if (expectedRows == null) {
                expectedRows = rawPage.allCount();
            } else if (!expectedRows.equals(rawPage.allCount())) {
                countDrifted = true;
            }

            for (JsonNode row : rawPage.rows()) {
                try {
                    String panId = LhMapperSupport.textOrNull(row, "PAN_ID");
                    if (panId == null) {
                        hasMappingFailure = true;
                        continue;
                    }
                    RawResponse detail = client.fetchDetail(panId);
                    RawResponse supply = client.fetchSupply(panId);
                    if (!detail.succeeded() || !supply.succeeded()) {
                        allEnrichmentsSucceeded = false;
                    }
                    Notice notice = mapper.toNotice(row, detail.body(), supply.body());
                    if (!allowedRegions.isEmpty() && !allowedRegions.contains(notice.region())) {
                        continue;
                    }
                    notices.add(notice);
                    if (!seenKeys.add(notice.key())) {
                        hasDuplicateKey = true;
                    }
                } catch (RuntimeException ex) {
                    hasMappingFailure = true;
                }
            }

            totalReceivedRows += rawPage.rows().size();
            if (rawPage.rows().isEmpty() || (expectedRows != null && totalReceivedRows >= expectedRows)) {
                break;
            }
            page++;
        }

        Outcome outcome = SyncJobSupport.determineOutcome(
            allPagesSucceeded, allEnrichmentsSucceeded, expectedCountKnown,
            countDrifted, hasDuplicateKey, hasMappingFailure, expectedRows, totalReceivedRows);

        // 기간이 없던 요청도 실제 조회한 기간을 남깁니다. 비워 두면 조회하지 않은 옛 공고까지 누락 처리됩니다.
        Scope queriedScope = new Scope(scope.key(), from, to, scope.regions());
        return SyncJobSupport.buildBatch(SOURCE_NAME, COUNT_BASIS, queriedScope, clock, outcome,
            totalReceivedRows, seenKeys.size(), expectedRows, pageEvidences, notices, reviewedCancellations);
    }

    private static Set<String> normalizeRegions(Set<String> rawRegions) {
        Set<String> normalized = new LinkedHashSet<>();
        for (String region : rawRegions) {
            String stored = LhPresubscriptionMapper.toStoredRegion(region == null ? null : region.trim());
            if (stored != null && !stored.isBlank()) {
                normalized.add(stored);
            }
        }
        return normalized;
    }

}
