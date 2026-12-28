package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 청약홈·LH·LH 사전청약 수집 Job이 함께 쓰는 실행 틀입니다.
 *
 * <h2>왜 필요한가</h2>
 * 세 Job 모두 정기 스케줄 범위 만들기, 동시 실행 막기, 페이지·건수 증거로 완전성 판정하기를 같은 모양으로 합니다.
 * 틀을 한곳에 두면 판정 규칙이 Job마다 갈리는 것을 막고 중복을 줄입니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * 실제 페이지 조회와 변환({@code fetchBatch})과 저장은 각 Job이 맡습니다. 이 클래스는 그 앞뒤 틀만 제공합니다.
 * 원천별 실패 격리 규칙은 Job마다 달라 여기 넣지 않습니다.
 */
public final class SyncJobSupport {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private SyncJobSupport() {
    }

    /**
     * 동시 실행을 막고 수집을 실행해 결과를 돌려주는 틀입니다.
     *
     * @param running               실행 중 표시 플래그. Job마다 하나씩 둡니다
     * @param alreadyRunningMessage 이미 실행 중일 때 예외 메시지
     * @param fetchBatch            이번 실행의 배치 조회 공급자
     * @param persist               배치 저장 함수
     * @return 저장 함수 결과
     * @throws IllegalStateException 같은 Job이 이미 실행 중일 때
     */
    public static <T> T sync(AtomicBoolean running, String alreadyRunningMessage,
                             Supplier<AnnouncementBatch> fetchBatch, Function<AnnouncementBatch, T> persist) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException(alreadyRunningMessage);
        }
        try {
            return persist.apply(fetchBatch.get());
        } finally {
            running.set(false);
        }
    }

    /**
     * 정기 수집이 켜져 있을 때만 작업을 실행합니다.
     *
     * @param enabled 정기 수집 활성화 여부
     * @param task    실행할 수집 작업
     */
    public static void runIfEnabled(boolean enabled, Runnable task) {
        if (enabled) {
            task.run();
        }
    }

    /**
     * 최근 {@code windowDays}일 정기 수집 범위를 만듭니다. 한국 날짜 기준입니다.
     *
     * @param keyPrefix  범위 키 앞부분. 뒤에 일수와 "일"이 붙습니다
     * @param clock      기준 시각 시계
     * @param windowDays 조회할 최근 일수
     * @param regions    대상 지역
     * @return 조회 범위
     */
    public static Scope recentScope(String keyPrefix, Clock clock, int windowDays, Set<String> regions) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        return new Scope(keyPrefix + windowDays + "일", today.minusDays(windowDays), today, regions);
    }

    /**
     * 날짜 제한 없는 전체 수집 범위를 만듭니다.
     *
     * @param key     범위 키
     * @param regions 대상 지역
     * @return 조회 범위
     */
    public static Scope fullScope(String key, Set<String> regions) {
        return new Scope(key, null, null, regions);
    }

    /**
     * 최근 {@code windowDays}일 창을 키와 함께 만드는 전체 수집 범위입니다.
     * 게시 기간이 필수인 원천이 씁니다.
     *
     * @param key        범위 키
     * @param clock      기준 시각 시계
     * @param windowDays 조회할 최근 일수
     * @param regions    대상 지역
     * @return 조회 범위
     */
    public static Scope windowScope(String key, Clock clock, int windowDays, Set<String> regions) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        return new Scope(key, today.minusDays(windowDays), today, regions);
    }

    /**
     * 쉼표로 나눈 지역 설정을 다듬은 집합으로 바꿉니다. 빈 항목은 버립니다.
     *
     * @param rawRegionSetting 쉼표 구분 원본 설정값
     * @return 지역 집합
     */
    public static Set<String> parseRegions(String rawRegionSetting) {
        return Arrays.stream(rawRegionSetting.split(","))
            .map(String::trim)
            .filter(region -> !region.isEmpty())
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * 페이지·보강 성공 여부와 건수 증거로 수집 완전성을 판정합니다.
     * 모든 증거가 온전하고 기대 건수와 실제 건수가 같을 때만 COMPLETE이고, 한 행도 못 받으면 FAILED입니다.
     *
     * @param allPagesSucceeded       모든 페이지 성공 여부
     * @param allEnrichmentsSucceeded 상세·공급 보강 모두 성공 여부
     * @param expectedCountKnown      기대 건수를 확인했는지 여부
     * @param countDrifted            조회 중 기대 건수가 변동됐는지 여부
     * @param hasDuplicateKey         중복 식별자가 있었는지 여부
     * @param hasMappingFailure       변환 실패 행이 있었는지 여부
     * @param expectedRows            기대 건수. 확인 못 했으면 null
     * @param totalReceivedRows       실제 받은 행 수
     * @return 완전성 판정
     */
    public static Outcome determineOutcome(boolean allPagesSucceeded, boolean allEnrichmentsSucceeded,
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

    /**
     * 수집 증거와 공고 목록으로 저장용 {@link AnnouncementBatch}를 조립합니다.
     *
     * @param sourceName            원천 이름
     * @param countBasis            기대 건수 기준 필드명
     * @param scope                 조회 범위
     * @param clock                 기준 시각 시계
     * @param outcome               완전성 판정
     * @param totalReceivedRows     전체 수신 행 수
     * @param distinctKeys          고유 식별자 수
     * @param expectedRows          기대 건수. 미확인이면 null
     * @param pageEvidences         페이지별 증거
     * @param emptyRegions          지역별 요청에서 0건이 온 지역. 지역별로 요청하지 않으면 빈 집합
     * @param notices               변환된 공고 목록
     * @param reviewedCancellations 검토된 취소 목록. null이면 빈 목록
     * @return 조립된 배치
     */
    public static AnnouncementBatch buildBatch(String sourceName, String countBasis, Scope scope, Clock clock,
                                               Outcome outcome, int totalReceivedRows, int distinctKeys,
                                               Integer expectedRows, List<PageEvidence> pageEvidences,
                                               Set<String> emptyRegions, List<Notice> notices,
                                               List<Cancellation> reviewedCancellations) {
        Evidence evidence = new Evidence(
            outcome, totalReceivedRows, distinctKeys, expectedRows, countBasis, pageEvidences, emptyRegions);
        List<Cancellation> cancellations = reviewedCancellations == null ? List.of() : reviewedCancellations;
        return new AnnouncementBatch(sourceName, scope, clock.instant(), evidence, notices, cancellations);
    }
}
