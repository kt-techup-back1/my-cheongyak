package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.housing.application.AnnouncementLineageService.PrimarySource;
import kr.co.mycheongyak.housing.application.ComplexGeocodingService;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import kr.co.mycheongyak.integration.cheongyakhome.CheongyakHomeClient.RawPage;
import kr.co.mycheongyak.integration.lh.SyncJobSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 수집 1회를 진행합니다: 페이지 조회 → 변환 → 완전성 증거 작성 → 저장 요청. 담당: 강영훈(공고 수집).
 *
 * <p>외부 통신을 모두 끝낸 뒤 {@code AnnouncementImportService.apply}를 부릅니다. 통신 중에는 DB 트랜잭션을 열지 않습니다.
 * 수동 수집 API는 후속 MVP이므로 만들지 않습니다.
 */
@Component
public class AnnouncementSyncJob {
    private static final String SOURCE_NAME = PrimarySource.CHEONGYAKHOME.persistedName();
    private static final Logger LOG = LoggerFactory.getLogger(AnnouncementSyncJob.class);
    private static final String COUNT_BASIS = "matchCount";
    /** 임시 상한. 공고 페이지와 주택형 페이지 각각 이 수를 넘기면 실패로 처리함. */
    private static final int MAX_PAGES = 100;
    /** 청약홈 전국 조회에서 정상 필터링 대상으로 인정하는 광역 지역명(표준 17개 시·도 + 저장 코드). */
    private static final Set<String> KNOWN_REGIONS = Set.of(
        "서울", "경기", "인천", "부산", "대구", "광주", "대전", "울산", "세종",
        "강원", "충북", "충남", "전북", "전남", "경북", "경남", "제주",
        "SEOUL", "GYEONGGI"
    );

    private final CheongyakHomeClient client;
    private final CheongyakHomeMapper mapper;
    private final AnnouncementImportService importService;
    private final Clock clock;
    private final Runnable fillMissingCoordinates;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Value("${my-cheongyak.cheongyakhome.sync-enabled:false}")
    private boolean syncEnabled;

    @Value("${my-cheongyak.cheongyakhome.sync-window-days:60}")
    private int syncWindowDays;

    @Value("${my-cheongyak.cheongyakhome.sync-regions:서울,경기}")
    private String syncRegions;

    @Autowired
    public AnnouncementSyncJob(CheongyakHomeClient client, CheongyakHomeMapper mapper,
                               AnnouncementImportService importService, Clock clock,
                               ComplexGeocodingService geocoding) {
        this(client, mapper, importService, clock, geocoding::fillMissing);
    }

    /** 좌표 변환 없이 수집만 확인하는 테스트에서 사용합니다. */
    public AnnouncementSyncJob(CheongyakHomeClient client, CheongyakHomeMapper mapper,
                               AnnouncementImportService importService, Clock clock) {
        this(client, mapper, importService, clock, () -> { });
    }

    private AnnouncementSyncJob(CheongyakHomeClient client, CheongyakHomeMapper mapper,
                                AnnouncementImportService importService, Clock clock,
                                Runnable fillMissingCoordinates) {
        this.client = client;
        this.mapper = mapper;
        this.importService = importService;
        this.clock = clock;
        this.fillMissingCoordinates = fillMissingCoordinates;
    }

    AnnouncementSyncJob(CheongyakHomeClient client, CheongyakHomeMapper mapper,
                        AnnouncementImportService importService) {
        this(client, mapper, importService, Clock.systemUTC());
    }

    /**
     * 최근 공고 정기 수집. 꺼져 있으면(sync-enabled=false) 아무 작업도 하지 않음.
     * 조회 범위는 한국 날짜 기준 최근 sync-window-days일(기본 60일), 지역은 sync-regions.
     * 주기는 sync-delay(기본 PT1H, 1시간)이며, 이전 실행이 끝난 뒤부터 셈.
     */
    @Scheduled(fixedDelayString = "${my-cheongyak.cheongyakhome.sync-delay:PT1H}")
    public void syncScheduled() {
        // TODO: 정기 수집에 잔여세대·임의공급 단계를 포함합니다(#297). #215 판정 가드 병합 뒤에 켭니다.
        if (!syncEnabled) {
            return;
        }
        sync(SyncJobSupport.recentScope("청약홈-최근", clock, syncWindowDays,
            SyncJobSupport.parseRegions(syncRegions)), List.of());
        fillMissingCoordinates();
    }

    /**
     * 전체 공고 정기 수집. 꺼져 있으면(sync-enabled=false) 아무 작업도 하지 않음.
     * 날짜 제한 없이 sync-regions 지역의 전체 공고를 조회함.
     * 주기는 full-sync-delay(기본 PT24H, 24시간)이며, 이전 실행이 끝난 뒤부터 셈.
     */
    @Scheduled(fixedDelayString = "${my-cheongyak.cheongyakhome.full-sync-delay:PT24H}")
    public void syncFullScheduled() {
        if (!syncEnabled) {
            return;
        }
        sync(SyncJobSupport.fullScope("청약홈-전체", SyncJobSupport.parseRegions(syncRegions)), List.of());
        fillMissingCoordinates();
    }

    /** 저장된 공고에서 좌표가 없는 단지를 채웁니다. 수집 저장과 종료 기록을 마친 뒤에 부릅니다(#256). */
    public void fillMissingCoordinates() {
        fillMissingCoordinates.run();
    }

    /**
     * @param scope 이번 실행의 조회 범위
     * @param reviewedCancellations 사람이 검토한 공식 취소 근거(첫 통합은 내부 입력으로 받음)
     * @return 저장 결과 건수
     */
    public SyncResult sync(Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations, importService::apply);
    }

    public RecordedSync syncWithEvidence(Scope scope, List<Cancellation> reviewedCancellations) {
        return sync(scope, reviewedCancellations, importService::applyWithEvidence);
    }

    public RecordedSync syncWithEvidence(ManualImportRun run, Scope scope, List<Cancellation> reviewedCancellations) {
        return syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_MAIN, scope, reviewedCancellations);
    }

    public RecordedSync syncWithEvidence(ManualImportRun run, ManualImportRun.Stage stage,
                                         Scope scope, List<Cancellation> reviewedCancellations) {
        FetchKind kind = switch (stage) {
            case APPLYHOME_MAIN -> FetchKind.MAIN;
            case APPLYHOME_REMAINING -> FetchKind.REMAINING;
            case APPLYHOME_OPTIONAL -> FetchKind.OPTIONAL;
            default -> throw new IllegalArgumentException("청약홈 수집에서 지원하지 않는 단계입니다: " + stage);
        };
        return sync(kind, scope, reviewedCancellations,
                batch -> importService.applyWithEvidence(run, stage, batch));
    }

    private <T> T sync(Scope scope, List<Cancellation> reviewedCancellations,
                       java.util.function.Function<AnnouncementBatch, T> persist) {
        return sync(FetchKind.MAIN, scope, reviewedCancellations, persist);
    }

    private <T> T sync(FetchKind kind, Scope scope, List<Cancellation> reviewedCancellations,
                       java.util.function.Function<AnnouncementBatch, T> persist) {
        return SyncJobSupport.sync(running, "청약홈 수집이 이미 실행 중입니다.",
            () -> fetchBatch(kind, scope, reviewedCancellations), persist);
    }

    /** 수집할 청약홈 원천 종류. 원천별 배치로 누락 판정을 분리합니다(#209). */
    private enum FetchKind {
        MAIN(SOURCE_NAME),
        REMAINING("CHEONGYAKHOME_REMAINING"),
        OPTIONAL("CHEONGYAKHOME_OPTIONAL");

        private final String sourceName;

        FetchKind(String sourceName) {
            this.sourceName = sourceName;
        }
    }

    /**
     * 실제 수집 로직: 페이지 조회 → 주택형 조회 → 변환 → 완전성 판정 → 배치 저장 요청.
     * 실행 중복 방지(running 플래그)는 호출하는 sync에서 잡고 풀어서 여기서는 다루지 않음.
     * 예외가 나도 sync의 finally에서 플래그가 풀리도록, 락 해제는 여기 두지 않음.
     */
    private AnnouncementBatch fetchBatch(FetchKind kind, Scope scope, List<Cancellation> reviewedCancellations) {
        // 잔여세대·임의공급 API는 지역 조건이 명세상 없어 전국으로 조회한 뒤 응답 지역으로 거릅니다(#209).
        List<String> regions = kind == FetchKind.MAIN
            ? (scope.regions().isEmpty() ? List.of("") : new ArrayList<>(scope.regions()))
            : java.util.Collections.singletonList(null);
        List<PageEvidence> pageEvidences = new ArrayList<>();
        List<Notice> notices = new ArrayList<>();
        Set<SourceKey> seenKeys = new HashSet<>();
        Set<SourceKey> allSeenKeys = new HashSet<>();
        Set<String> emptyRegions = new HashSet<>();

        int totalReceivedRows = 0;
        int totalExpectedRows = 0;
        boolean allPagesSucceeded = true;
        boolean allModelPagesSucceeded = true;
        boolean expectedCountKnown = true;
        boolean countDrifted = false;
        boolean hasDuplicateKey = false;
        boolean hasOutOfScopeRow = false;
        boolean hasMappingFailure = false;
        boolean allRegionCountsMatched = true;

        for (String region : regions) {
            Integer regionExpected = null;
            int regionReceived = 0;
            int page = 1;

            while (true) {
                if (page > MAX_PAGES) {
                    allPagesSucceeded = false;
                    break;
                }
                RawPage rawPage = switch (kind) {
                    case MAIN -> client.fetchAnnouncements(scope.from(), scope.to(), region, page);
                    case REMAINING -> client.fetchRemainingAnnouncements(scope.from(), scope.to(), page);
                    case OPTIONAL -> client.fetchOptionalAnnouncements(scope.from(), scope.to(), page);
                };
                pageEvidences.add(new PageEvidence(rawPage.page(), rawPage.rows().size(), rawPage.succeeded()));
                if (!rawPage.succeeded()) {
                    allPagesSucceeded = false;
                    break;
                }

                if (rawPage.matchCount() == null) {
                    expectedCountKnown = false;
                } else if (regionExpected == null) {
                    regionExpected = rawPage.matchCount();
                } else if (!regionExpected.equals(rawPage.matchCount())) {
                    countDrifted = true;
                }

                for (JsonNode row : rawPage.rows()) {
                    try {
                        // 키·MODEL_NO가 객체인 경우 asString 예외·무효 키를 공고 단위로 격리함.
                        if (hasUnreadableTextField(row, "HOUSE_MANAGE_NO")
                                || hasUnreadableTextField(row, "PBLANC_NO")) {
                            hasMappingFailure = true;
                            continue;
                        }
                        String houseManageNo = textOrNull(row, "HOUSE_MANAGE_NO");
                        String noticeNo = textOrNull(row, "PBLANC_NO");
                        if (kind != FetchKind.MAIN) {
                            if (houseManageNo == null || noticeNo == null) {
                                hasMappingFailure = true;
                                continue;
                            }
                            if (!allSeenKeys.add(new SourceKey(houseManageNo, noticeNo))) {
                                hasDuplicateKey = true;
                            }
                            if (!scope.regions().isEmpty()) {
                                if (hasUnreadableTextField(row, "SUBSCRPT_AREA_CODE_NM")) {
                                    hasMappingFailure = true;
                                    continue;
                                }
                                String rawRegion = textOrNull(row, "SUBSCRPT_AREA_CODE_NM");
                                if (rawRegion == null) {
                                    hasMappingFailure = true;
                                    continue;
                                }
                                boolean inTargetRegion = scope.regions().stream()
                                    .anyMatch(r -> sameRegion(r, rawRegion));
                                if (!inTargetRegion) {
                                    if (!KNOWN_REGIONS.contains(rawRegion.trim())) {
                                        // 지역 표기를 알 수 없으면 누락 위험이 있으므로 PARTIAL로 남깁니다.
                                        hasMappingFailure = true;
                                    }
                                    continue;
                                }
                            }
                        }
                        ModelFetchResult modelResult = fetchAllModels(kind, houseManageNo, noticeNo);
                        if (!modelResult.succeeded()) {
                            allModelPagesSucceeded = false;
                        }

                        RecruitmentMetadata recruitment = recruitmentOf(kind, row);
                        if (kind != FetchKind.MAIN && recruitment == null) {
                            // 알 수 없는 HOUSE_SECD는 추정하지 않고 매핑 실패로 남깁니다.
                            hasMappingFailure = true;
                            continue;
                        }
                        Notice notice = recruitment == null
                            ? mapper.toNotice(row, modelResult.rows())
                            : mapper.toNotice(row, modelResult.rows(), recruitment);
                        if (hasQuantityMappingFailure(notice)) {
                            // 수량 해석 실패는 COMPLETE 삭제를 막기 위해 PARTIAL로 둠.
                            // 특별공급 총계 불일치는 배치 전체가 아니라 apply의 공고 단위 PARTIAL에 맡김.
                            hasMappingFailure = true;
                        }
                        if (!isInScope(notice, scope, region)) {
                            // 잔여세대·임의공급의 전국 조회에서 날짜는 범위 안인데 지역만 밖인 행은 정상 필터링이라 PARTIAL 사유가 아닙니다.
                            if (kind != FetchKind.MAIN && isDateInScope(notice, scope)) {
                                continue;
                            }
                            // 범위 밖 행은 PARTIAL 판정에만 쓰고, DB CHECK 실패를 피하기 위해 저장 목록에는 넣지 않음.
                            hasOutOfScopeRow = true;
                            continue;
                        }
                        notices.add(notice);
                        if (!seenKeys.add(notice.key())) {
                            hasDuplicateKey = true;
                        }
                    } catch (RuntimeException ex) {
                        hasMappingFailure = true;
                        // 예외 메시지에는 원천 값이 섞일 수 있어 식별자와 예외 종류만 남깁니다.
                        LOG.warn("청약홈 공고 변환 실패 source={} houseManageNo={} noticeNo={} exception={}",
                            kind.sourceName, textOrNull(row, "HOUSE_MANAGE_NO"), textOrNull(row, "PBLANC_NO"),
                            ex.getClass().getSimpleName());
                    }
                }

                regionReceived += rawPage.rows().size();
                totalReceivedRows += rawPage.rows().size();

                if (rawPage.rows().isEmpty() || (regionExpected != null && regionReceived >= regionExpected)) {
                    break;
                }
                page++;
            }

            if (regionReceived == 0 && region != null && !region.isBlank()) {
                emptyRegions.add(region);
            }
            if (regionExpected != null) {
                if (regionReceived != regionExpected) {
                    allRegionCountsMatched = false;
                }
                totalExpectedRows += regionExpected;
            }
        }

        Integer expectedRows = expectedCountKnown ? totalExpectedRows : null;
        int distinctKeys = kind == FetchKind.MAIN ? seenKeys.size() : allSeenKeys.size();
        Outcome outcome = determineOutcome(
                allPagesSucceeded && allRegionCountsMatched, allModelPagesSucceeded, expectedCountKnown,
                countDrifted, hasDuplicateKey, hasOutOfScopeRow, hasMappingFailure,
                expectedRows, totalReceivedRows, distinctKeys);

        Evidence evidence = new Evidence(
                outcome, totalReceivedRows, distinctKeys, expectedRows, COUNT_BASIS, pageEvidences, emptyRegions);
        List<Cancellation> cancellations = reviewedCancellations == null ? List.of() : reviewedCancellations;
        return new AnnouncementBatch(kind.sourceName, scope, clock.instant(), evidence, notices, cancellations);
    }

    private RecruitmentMetadata recruitmentOf(FetchKind kind, JsonNode row) {
        return switch (kind) {
            case MAIN -> null;
            case REMAINING -> {
                RemainingSupplyKind supplyKind =
                    CheongyakHomeMapper.remainingKindOf(textOrNull(row, "HOUSE_SECD"));
                yield supplyKind == null ? null
                    : new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING, supplyKind, null, null);
            }
            case OPTIONAL -> new RecruitmentMetadata(HousingType.PRIVATE_APT, RecruitmentType.REMAINING,
                RemainingSupplyKind.OPTIONAL_SUPPLY, null, null);
        };
    }

    private boolean isDateInScope(Notice notice, Scope scope) {
        return notice.noticeDate() != null
            && (scope.from() == null || !notice.noticeDate().isBefore(scope.from()))
            && (scope.to() == null || !notice.noticeDate().isAfter(scope.to()));
    }

    /**
     * 공고 1건의 주택형을 마지막 페이지까지 모음.
     * 공고 키가 비어 있으면 조회하지 않고 실패 처리함.
     * 요청한 공고와 키가 다른 주택형 행은 제외하며, 기대 건수 불일치·중복·건수 변동 시 succeeded=false를 돌려줌.
     */
    private ModelFetchResult fetchAllModels(FetchKind kind, String houseManageNo, String noticeNo) {
        if (houseManageNo == null || houseManageNo.isBlank() || noticeNo == null || noticeNo.isBlank()) {
            return new ModelFetchResult(false, List.of());
        }
        List<JsonNode> models = new ArrayList<>();
        Set<String> seenModelNos = new HashSet<>();
        Integer expected = null;
        boolean expectedKnown = true;
        boolean countDrifted = false;
        boolean hasInvalidRow = false;
        int receivedRows = 0;
        int page = 1;

        while (true) {
            if (page > MAX_PAGES) {
                return new ModelFetchResult(false, models);
            }
            RawPage rawPage = switch (kind) {
                case MAIN -> client.fetchModels(houseManageNo, noticeNo, page);
                case REMAINING -> client.fetchRemainingModels(houseManageNo, noticeNo, page);
                case OPTIONAL -> client.fetchOptionalModels(houseManageNo, noticeNo, page);
            };
            if (!rawPage.succeeded()) {
                return new ModelFetchResult(false, models);
            }
            if (rawPage.matchCount() == null) {
                expectedKnown = false;
            } else if (expected == null) {
                expected = rawPage.matchCount();
            } else if (!expected.equals(rawPage.matchCount())) {
                countDrifted = true;
            }

            for (JsonNode row : rawPage.rows()) {
                if (hasUnreadableTextField(row, "HOUSE_MANAGE_NO")
                        || hasUnreadableTextField(row, "PBLANC_NO")
                        || hasUnreadableTextField(row, "MODEL_NO")) {
                    hasInvalidRow = true;
                    continue;
                }
                String rowHouse = textOrNull(row, "HOUSE_MANAGE_NO");
                String rowNotice = textOrNull(row, "PBLANC_NO");
                if (!houseManageNo.equals(rowHouse) || !noticeNo.equals(rowNotice)) {
                    hasInvalidRow = true;
                    continue;
                }
                String modelNo = textOrNull(row, "MODEL_NO");
                if (modelNo == null || modelNo.isBlank() || !seenModelNos.add(modelNo)) {
                    // 중복·빈 MODEL_NO는 저장 목록에 넣지 않아 housing_model UQ 위반을 막음.
                    hasInvalidRow = true;
                    continue;
                }
                models.add(row);
            }

            receivedRows += rawPage.rows().size();
            if (rawPage.rows().isEmpty() || (expected != null && receivedRows >= expected)) {
                boolean complete = expectedKnown && !countDrifted && !hasInvalidRow
                        && expected != null && seenModelNos.size() == expected;
                return new ModelFetchResult(complete, models);
            }
            page++;
        }
    }

    /**
     * 공고가 이번 조회 범위(공고일 기간·요청 지역) 안에 있는지 확인.
     * 공고일이 없으면 범위를 입증할 수 없으므로 범위 밖으로 봄.
     */
    private boolean isInScope(Notice notice, Scope scope, String requestedRegion) {
        if (notice.noticeDate() == null) {
            return false;
        }
        if (scope.from() != null && notice.noticeDate().isBefore(scope.from())) {
            return false;
        }
        if (scope.to() != null && notice.noticeDate().isAfter(scope.to())) {
            return false;
        }
        if (requestedRegion != null && !requestedRegion.isBlank()
                && !sameRegion(requestedRegion, notice.region())) {
            return false;
        }
        if (!scope.regions().isEmpty()
                && (notice.region() == null
                || scope.regions().stream().noneMatch(region -> sameRegion(region, notice.region())))) {
            return false;
        }
        return true;
    }

    /**
     * 조회 필터(서울)와 정규화 공고(SEOUL)를 같은 지역으로 비교함.
     */
    private static boolean sameRegion(String left, String right) {
        String normalizedLeft = CheongyakHomeMapper.toStoredRegion(left);
        String normalizedRight = CheongyakHomeMapper.toStoredRegion(right);
        return normalizedLeft != null && normalizedLeft.equals(normalizedRight);
    }

    /**
     * 수집 결과의 완전성 판정.
     * 모든 조건(페이지·주택형 성공, 기대 건수 확인, 건수 변동·중복·범위 이탈 없음, 건수 일치)을 만족할 때만 COMPLETE.
     * 그 밖에는 수신 행이 1건 이상이면 PARTIAL, 0건이면 FAILED.
     */
    private Outcome determineOutcome(boolean allPagesSucceeded, boolean allModelPagesSucceeded,
                                     boolean expectedCountKnown, boolean countDrifted,
                                     boolean hasDuplicateKey, boolean hasOutOfScopeRow,
                                     boolean hasMappingFailure,
                                     Integer expectedRows, int receivedRows, int distinctKeys) {
        boolean complete = allPagesSucceeded
                && allModelPagesSucceeded
                && expectedCountKnown
                && !countDrifted
                && !hasDuplicateKey
                && !hasOutOfScopeRow
                && !hasMappingFailure
                && expectedRows != null
                && receivedRows == expectedRows
                && distinctKeys == expectedRows;
        if (complete) {
            return Outcome.COMPLETE;
        }
        return receivedRows > 0 ? Outcome.PARTIAL : Outcome.FAILED;
    }

    /**
     * JSON 필드를 문자열로 읽음. 키 누락·null·객체·배열은 null.
     * 객체에 asString을 호출하면 예외가 날 수 있어 값 노드만 문자열로 읽음.
     */
    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (!value.isValueNode() || value.isObject() || value.isArray()) {
            return null;
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text;
    }

    /** 문자열 키 필드가 객체·배열이면 읽지 않고 매핑 실패로 처리함. */
    private static boolean hasUnreadableTextField(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return false;
        }
        JsonNode value = node.get(field);
        return !value.isValueNode() || value.isObject() || value.isArray();
    }

    /**
     * 매퍼가 예외 없이 남긴 수량 해석 실패(객체·범위 밖·잘못된 표기)를 PARTIAL 근거로 봄.
     */
    public static boolean hasQuantityMappingFailure(Notice notice) {
        for (var missing : notice.missingFields()) {
            String cause = missing.cause();
            if (cause == null) {
                continue;
            }
            if (cause.startsWith("수량을") || cause.startsWith("정수 범위를")) {
                return true;
            }
        }
        return false;
    }

    /** 주택형 조회 결과. succeeded=false면 일부만 받은 상태이고, rows에는 받은 행만 들어 있음. */
    private record ModelFetchResult(boolean succeeded, List<JsonNode> rows) { }
}
