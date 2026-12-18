package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.integration.lh.LhClient.NoticeKey;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
import kr.co.mycheongyak.integration.lh.LhClient.RegionCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * LH <strong>일반</strong> 공고 수집 1회를 진행합니다: 목록·상세·공급 조회 → 변환 → 완전성 증거 작성 → 저장 요청.
 *
 * <h2>왜 필요한가</h2>
 * 청약홈과 같은 주기로 LH 주거 공고를 정기 수집하고, 수동 수집 요청에서도 같은 실행 흐름을 재사용하기 위함입니다
 * (07 MVP 구현명세 §4, #189).
 *
 * <h2>책임과 하지 않는 일</h2>
 * 외부 HTTP 통신({@link LhClient})과 변환({@link LhMapper}), 완전성 판정, 중복 실행 방지까지만 맡습니다.
 * 실제 DB 저장은 외부 통신이 끝난 뒤 {@link AnnouncementImportService}에 위임하며, 통신 중에는 DB 트랜잭션을 열지 않습니다.
 * 비주거 공고({@code UPP_AIS_TP_CD}가 {@code 05·06·13} 밖이거나 {@code 가정어린이집})는 저장 목록에서 제외합니다(#189).
 * 사전청약 수집은 {@code integration.lhpresubscription.LhPresubscriptionSyncJob}이 담당합니다.
 *
 * <h2>정기 수집 주기</h2>
 * 청약홈({@code AnnouncementSyncJob})과 동일하게 최근 공고는 기본 1시간마다 최근 60일, 전체 공고는 기본 24시간마다 실행합니다.
 * 기본값은 {@code my-cheongyak.lh.sync-enabled=false}로 꺼져 있습니다.
 *
 * <h2>합의 필요 · 주의</h2>
 * 정기 수집 주기와 LH 상세·공급 호출 간격(초당 상한·백오프) 운영 값은 일일 트래픽 한도 실측 후 담당자와 합의 필요합니다.
 * 동시 실행은 {@code running} 플래그로 막으며, 중복 호출 시 {@link IllegalStateException}을 던집니다.
 */
@Component
public class LhAnnouncementSyncJob {
    private static final String SOURCE_NAME = "LH";
    private static final String COUNT_BASIS = "ALL_CNT";
    private static final int MAX_PAGES = 100;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> RESIDENTIAL_UPPER_TYPES = Set.of("05", "06", "13");

    private final LhClient client;
    private final LhMapper mapper;
    private final AnnouncementImportService importService;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Value("${my-cheongyak.lh.sync-enabled:false}")
    private boolean syncEnabled;

    @Value("${my-cheongyak.lh.sync-window-days:60}")
    private int syncWindowDays;

    @Value("${my-cheongyak.lh.sync-regions:서울,경기}")
    private String syncRegions;

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     *
     * @param client        LH 일반 공고 API 클라이언트
     * @param mapper        LH 일반 공고 원천 변환기
     * @param importService 공고 저장 서비스
     * @param clock         수집 기준 시각 시계
     */
    @Autowired
    public LhAnnouncementSyncJob(LhClient client, LhMapper mapper,
                                 AnnouncementImportService importService, Clock clock) {
        this.client = client;
        this.mapper = mapper;
        this.importService = importService;
        this.clock = clock;
    }

    LhAnnouncementSyncJob(LhClient client, LhMapper mapper, AnnouncementImportService importService) {
        this(client, mapper, importService, Clock.systemUTC());
    }

    /**
     * 최근 공고 정기 수집입니다. {@code sync-enabled=false}이면 아무 작업도 하지 않습니다.
     * 한국 날짜 기준 최근 {@code sync-window-days}일(기본 60일)을 {@code sync-delay}(기본 1시간) 간격으로 수집합니다.
     */
    @Scheduled(fixedDelayString = "${my-cheongyak.lh.sync-delay:PT1H}")
    public void syncScheduled() {
        if (!syncEnabled) {
            return;
        }
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        Scope scope = new Scope(
            "LH-최근" + syncWindowDays + "일", today.minusDays(syncWindowDays), today, parseRegions());
        sync(scope, List.of());
    }

    /**
     * 전체 공고 정기 수집입니다. {@code sync-enabled=false}이면 아무 작업도 하지 않습니다.
     * 날짜 제한 없이 대상 지역의 전체 공고를 {@code full-sync-delay}(기본 24시간) 간격으로 수집합니다.
     */
    @Scheduled(fixedDelayString = "${my-cheongyak.lh.full-sync-delay:PT24H}")
    public void syncFullScheduled() {
        if (!syncEnabled) {
            return;
        }
        Scope scope = new Scope("LH-전체", null, null, parseRegions());
        sync(scope, List.of());
    }

    /**
     * 지정한 범위의 LH 일반 공고를 수집해 저장합니다.
     *
     * @param scope                 조회 범위(기간·지역)
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 저장 결과 건수
     * @throws IllegalStateException 이미 다른 LH 일반 수집이 실행 중일 때
     */
    public SyncResult sync(Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations, importService::apply);
    }

    /**
     * 지정한 범위의 LH 일반 공고를 수집하고 배치 증거와 함께 저장합니다.
     *
     * @param scope                 조회 범위(기간·지역)
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 기록된 배치 증거와 저장 건수
     * @throws IllegalStateException 이미 다른 LH 일반 수집이 실행 중일 때
     */
    public RecordedSync syncWithEvidence(Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations, importService::applyWithEvidence);
    }

    /**
     * 관리자 수동 수집 실행권 아래에서 LH 일반 공고를 수집하고 저장합니다.
     *
     * @param run                   수동 수집 실행권
     * @param scope                 조회 범위(기간·지역)
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 기록된 배치 증거와 저장 건수
     * @throws IllegalStateException 이미 다른 LH 일반 수집이 실행 중일 때
     */
    public RecordedSync syncWithEvidence(ManualImportRun run, Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations,
            batch -> importService.applyWithEvidence(run, ManualImportRun.Stage.LH_NEW, batch));
    }

    private <T> T sync(Scope scope, List<Cancellation> reviewedCancellations,
                       Function<AnnouncementBatch, T> persist) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("LH 일반 공고 수집이 이미 실행 중입니다.");
        }
        try {
            return persist.apply(fetchBatch(scope, reviewedCancellations));
        } finally {
            running.set(false);
        }
    }

    private AnnouncementBatch fetchBatch(Scope scope, List<Cancellation> reviewedCancellations) {
        List<String> regions = scope.regions().isEmpty() ? List.of("") : new ArrayList<>(scope.regions());
        List<PageEvidence> pageEvidences = new ArrayList<>();
        List<Notice> notices = new ArrayList<>();
        Set<SourceKey> seenKeys = new HashSet<>();

        int totalReceivedRows = 0;
        int totalExpectedRows = 0;
        boolean allPagesSucceeded = true;
        boolean allEnrichmentsSucceeded = true;
        boolean expectedCountKnown = true;
        boolean countDrifted = false;
        boolean hasDuplicateKey = false;
        boolean hasMappingFailure = false;
        boolean allRegionCountsMatched = true;

        for (String region : regions) {
            RegionCode regionCode = toRegionCode(region);
            Integer regionExpected = null;
            int regionReceived = 0;
            int page = 1;

            while (true) {
                if (page > MAX_PAGES) {
                    allPagesSucceeded = false;
                    break;
                }
                RawPage rawPage = client.fetchAnnouncements(
                    null, regionCode, null, scope.from(), scope.to(), page);
                pageEvidences.add(new PageEvidence(rawPage.page(), rawPage.rows().size(), rawPage.succeeded()));
                if (!rawPage.succeeded()) {
                    allPagesSucceeded = false;
                    break;
                }

                if (rawPage.allCount() == null) {
                    expectedCountKnown = false;
                } else if (regionExpected == null) {
                    regionExpected = rawPage.allCount();
                } else if (!regionExpected.equals(rawPage.allCount())) {
                    countDrifted = true;
                }

                for (JsonNode row : rawPage.rows()) {
                    if (!isResidential(row)) {
                        continue;
                    }
                    try {
                        NoticeKey noticeKey = mapper.toNoticeKey(row);
                        RawResponse detail = client.fetchDetail(noticeKey);
                        RawResponse supply = client.fetchSupply(noticeKey);
                        if (!detail.succeeded() || !supply.succeeded()) {
                            allEnrichmentsSucceeded = false;
                        }
                        Notice notice = mapper.toNotice(row, detail.body(), supply.body());
                        notices.add(notice);
                        if (!seenKeys.add(notice.key())) {
                            hasDuplicateKey = true;
                        }
                    } catch (RuntimeException ex) {
                        hasMappingFailure = true;
                    }
                }

                regionReceived += rawPage.rows().size();
                totalReceivedRows += rawPage.rows().size();

                if (rawPage.rows().isEmpty() || (regionExpected != null && regionReceived >= regionExpected)) {
                    break;
                }
                page++;
            }

            if (regionExpected != null) {
                if (regionReceived != regionExpected) {
                    allRegionCountsMatched = false;
                }
                totalExpectedRows += regionExpected;
            }
        }

        Integer expectedRows = expectedCountKnown ? totalExpectedRows : null;
        Outcome outcome = determineOutcome(
            allPagesSucceeded && allRegionCountsMatched, allEnrichmentsSucceeded, expectedCountKnown,
            countDrifted, hasDuplicateKey, hasMappingFailure, expectedRows, totalReceivedRows);

        Evidence evidence = new Evidence(
            outcome, totalReceivedRows, seenKeys.size(), expectedRows, COUNT_BASIS, pageEvidences);
        List<Cancellation> cancellations = reviewedCancellations == null ? List.of() : reviewedCancellations;
        return new AnnouncementBatch(SOURCE_NAME, scope, clock.instant(), evidence, notices, cancellations);
    }

    /**
     * 비주거 이중 필터(#189, 07 §4): 상위 유형 코드가 05·06·13이고 가정어린이집이 아닌 공고만 남깁니다.
     */
    private static boolean isResidential(JsonNode row) {
        if (row == null || !row.isObject()) {
            return false;
        }
        String upperType = textOrNull(row, "UPP_AIS_TP_CD");
        if (upperType == null || !RESIDENTIAL_UPPER_TYPES.contains(upperType)) {
            return false;
        }
        String detailTypeName = textOrNull(row, "AIS_TP_CD_NM");
        return detailTypeName == null || !detailTypeName.contains("가정어린이집");
    }

    private static RegionCode toRegionCode(String region) {
        if (region == null || region.isBlank()) {
            return null;
        }
        return switch (region.trim()) {
            case "서울", "서울특별시", "SEOUL" -> RegionCode.SEOUL;
            case "경기", "경기도", "GYEONGGI" -> RegionCode.GYEONGGI;
            default -> null;
        };
    }

    private static Outcome determineOutcome(boolean allPagesSucceeded, boolean allEnrichmentsSucceeded,
                                            boolean expectedCountKnown, boolean countDrifted,
                                            boolean hasDuplicateKey, boolean hasMappingFailure,
                                            Integer expectedRows, int totalReceivedRows) {
        if (allPagesSucceeded && allEnrichmentsSucceeded && expectedCountKnown && !countDrifted
            && !hasDuplicateKey && !hasMappingFailure
            && expectedRows != null && expectedRows == totalReceivedRows) {
            return Outcome.COMPLETE;
        }
        if (!allPagesSucceeded && totalReceivedRows == 0) {
            return Outcome.FAILED;
        }
        return Outcome.PARTIAL;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return null;
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private Set<String> parseRegions() {
        return Arrays.stream(syncRegions.split(","))
            .map(String::trim)
            .filter(region -> !region.isEmpty())
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
