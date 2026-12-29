package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateComplex;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateSupply;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;
import kr.co.mycheongyak.housing.application.ReceiptState;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Bounds;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPageMap;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPageWalkingEvaluation;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MapPin;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemAnalysisState;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemEvaluationBasis;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemNoticeLifecycleStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Point;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Region;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.SourceStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.SupplyType;
import kr.co.mycheongyak.personalization.application.WalkingEvaluator.Evaluation;
import kr.co.mycheongyak.personalization.application.WalkingEvaluator.Living;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 공개 공고를 거르고, 자격 결과와 생활환경을 합쳐 정렬한 뒤 한 쪽을 돌려줍니다(FR-11, 서비스 기획서 6-1·6-2절).
 *
 * <p>분류·정렬은 거른 공고 전체에 적용한 뒤 쪽을 자릅니다. 공고는 배치로, 프로필·선호는 한 번만 읽어 SQL 수가
 * 공고 수에 비례하지 않습니다. 도보 조회가 외부 호출이므로 이 클래스는 트랜잭션을 열지 않습니다.
 */
@Service
final class RecommendationSearch {
    private static final int BATCH_SIZE = 200;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PINS = 200;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private static final Comparator<Analyzed> NEWEST = Comparator
            .comparing((Analyzed item) -> item.notice().noticeDate(), Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Analyzed::id, Comparator.reverseOrder());
    private static final Comparator<Analyzed> BY_STATUS =
            Comparator.comparing(item -> item.analysis().eligibilityStatus());
    private static final Comparator<Analyzed> BY_DEADLINE = Comparator
            .comparing(Analyzed::deadline, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Analyzed::id);

    private final AnnouncementQueryService announcements;
    private final MemberEligibilityService eligibility;
    private final MemberProfileService profiles;
    private final ProfileAnswerReader answers;
    private final WalkingEvaluator walking;
    private final Clock clock;

    RecommendationSearch(AnnouncementQueryService announcements, MemberEligibilityService eligibility,
                         MemberProfileService profiles, ProfileAnswerReader answers, WalkingEvaluator walking,
                         Clock clock) {
        this.announcements = announcements;
        this.eligibility = eligibility;
        this.profiles = profiles;
        this.answers = answers;
        this.walking = walking;
        this.clock = clock;
    }

    DiscoveryPage search(AnalysisIdentity identity, DiscoveryQuery query) {
        if (query.districtCode() != null) {
            // TODO(김한욱, #354): 공고에 시군구 코드가 없어 거를 수 없습니다. 빈 결과로 오해하지 않게 501로 두고,
            //   코드 확보 방법을 정한 뒤 구현합니다.
            throw ApiException.notImplemented();
        }
        var today = LocalDate.now(clock.withZone(SEOUL));
        var found = analyze(identity, findNotices(notice -> matches(notice, query, today)), today).stream()
                .filter(item -> inScope(item, query)).toList();
        boolean personalized = hasAnswers(identity);
        var categories = personalized ? preferredFacilities(identity) : List.<FacilityCategory>of();
        var living = categories.isEmpty() ? null : evaluateWalking(found, categories);
        var sorted = found.stream().sorted(personalized ? order(living) : NEWEST).toList();

        int page = Objects.requireNonNullElse(query.page(), 0);
        int size = Objects.requireNonNullElse(query.size(), DEFAULT_PAGE_SIZE);
        var items = sorted.stream().skip((long) page * size).limit(size).map(item -> matchItem(item, living)).toList();
        return new DiscoveryPage(living == null ? null
                : new DiscoveryPageWalkingEvaluation(living.evaluatedNotices(), living.truncated()),
                items, page, size, sorted.size(), query.bounds() == null ? null : map(found, query.bounds()));
    }

    /** 추천 후보 기준만 적용합니다. 캘린더의 발표·계약 일정이 빠지지 않도록 접수가 마감된 공고도 남깁니다. */
    Set<Long> findCandidateAnnouncementIds(AnalysisIdentity identity, Set<Long> announcementIds) {
        var ids = List.copyOf(announcementIds);
        var notices = new ArrayList<CandidateNotice>();
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            notices.addAll(announcements.findActiveCandidatesByIds(
                    ids.subList(from, Math.min(from + BATCH_SIZE, ids.size()))));
        }
        return analyze(identity, notices, LocalDate.now(clock.withZone(SEOUL))).stream()
                .filter(Analyzed::candidate).map(Analyzed::id).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 접수 중이거나 예정인 공고의 확정 충족 수와 미래 기준일 예상 후보 수입니다(대시보드, 04 기능 정의서 3-0절).
     * 확정 충족은 확인이 더 필요한 공고를 세지 않으므로 추천 후보 탭의 수보다 작을 수 있습니다. 도보는 확인하지 않습니다.
     */
    CandidateCounts countCandidates(AnalysisIdentity identity) {
        var today = LocalDate.now(clock.withZone(SEOUL));
        var analyzed = analyze(identity, findNotices(notice -> {
            var state = notice.receiptState(today);
            return state == ReceiptState.OPEN || state == ReceiptState.UPCOMING;
        }), today);
        int confirmed = (int) analyzed.stream()
                .filter(item -> item.analysis().state() == MatchItemAnalysisState.ELIGIBLE).count();
        int projected = (int) analyzed.stream().filter(item -> item.candidate()
                && item.analysis().evaluationBasis() == MatchItemEvaluationBasis.PROJECTED_FUTURE).count();
        return new CandidateCounts(confirmed, projected);
    }

    private List<CandidateNotice> findNotices(Predicate<CandidateNotice> wanted) {
        var found = new ArrayList<CandidateNotice>();
        long cursor = 0;
        while (true) {
            var batch = announcements.findActiveCandidates(cursor, BATCH_SIZE);
            batch.stream().filter(wanted).forEach(found::add);
            if (batch.size() < BATCH_SIZE) {
                return found;
            }
            cursor = batch.getLast().announcementId();
        }
    }

    private List<Analyzed> analyze(AnalysisIdentity identity, List<CandidateNotice> notices, LocalDate today) {
        var results = notices.isEmpty() ? Map.<Long, List<SupplyEligibilityResult>>of()
                : eligibility.analyzeNotices(identity, notices);
        return notices.stream().map(notice -> new Analyzed(notice,
                NoticeAnalysis.of(notice, results.getOrDefault(notice.announcementId(), List.of())),
                notice.receiptsClosed(today), nextDeadline(notice, today))).toList();
    }

    /** 접수가 끝난 공고는 도보를 확인하지 않습니다. 정렬에서 앞설 공고부터 상한을 씁니다. */
    private Evaluation evaluateWalking(List<Analyzed> found, List<FacilityCategory> categories) {
        return walking.evaluate(found.stream().filter(item -> !item.closed())
                .sorted(BY_STATUS.thenComparing(BY_DEADLINE)).map(Analyzed::notice).toList(), categories);
    }

    /** 자격 상태 → 시설 유형 수(추정 포함) → 확인한 유형 수 → 평균 도보 시간 → 접수 마감 → 공고 ID 순입니다. */
    private static Comparator<Analyzed> order(Evaluation living) {
        if (living == null) {
            return BY_STATUS.thenComparing(BY_DEADLINE);
        }
        Comparator<Living> facilities = Comparator
                .comparingInt((Living value) -> value.matched() + value.estimated()).reversed()
                .thenComparing(Comparator.comparingInt(Living::matched).reversed())
                .thenComparing(Living::averageSeconds, Comparator.nullsLast(Comparator.naturalOrder()));
        return BY_STATUS.thenComparing(item -> living.of(item.id()), facilities).thenComparing(BY_DEADLINE);
    }

    private boolean hasAnswers(AnalysisIdentity identity) {
        return switch (identity) {
            case AnalysisIdentity.Member member -> answers.findMemberAnswers(member.memberId()).isPresent();
            case AnalysisIdentity.Guest ignored -> true;
            case AnalysisIdentity.Anonymous ignored -> throw ApiException.authenticationRequired();
        };
    }

    /** 비회원의 시설 선호는 서버에 저장하지 않습니다. */
    private List<FacilityCategory> preferredFacilities(AnalysisIdentity identity) {
        return identity instanceof AnalysisIdentity.Member member
                ? profiles.readPreferences(member.memberId()).facilityCategories().stream()
                        .map(FacilityCategory::valueOf).toList()
                : List.of();
    }

    private static boolean inScope(Analyzed item, DiscoveryQuery query) {
        boolean inTab = switch (query.scope()) {
            case ALL, CLOSED -> true;
            case CANDIDATE -> item.candidate();
            case EXCLUDED -> !item.candidate();
        };
        var states = query.analysisStates();
        return inTab && (states == null || states.isEmpty()
                || states.stream().anyMatch(state -> state.name().equals(item.analysis().state().name())));
    }

    private static boolean matches(CandidateNotice notice, DiscoveryQuery query, LocalDate today) {
        // 마감 여부는 자격 분석 전에 걸러 필요 없는 분석을 줄입니다.
        return (query.scope() == DiscoveryScope.ALL
                || notice.receiptsClosed(today) == (query.scope() == DiscoveryScope.CLOSED))
                && matchesKeyword(notice, query.keyword())
                && (query.region() == null || query.region().name().equals(notice.region()))
                && (query.housingType() == null || query.housingType().name().equals(notice.housingType().name()))
                && (query.recruitmentType() == null
                        || query.recruitmentType().name().equals(notice.recruitmentType().name()))
                && (query.supplyType() == null || notice.supplies().stream()
                        .anyMatch(supply -> query.supplyType().name().equals(supply.type())))
                && matchesArea(notice, query.minExclusiveAreaM2(), query.maxExclusiveAreaM2())
                && (query.receiptStatus() == null
                        || query.receiptStatus().name().equals(notice.receiptState(today).name()))
                && (query.bounds() == null || !complexesIn(notice, query.bounds()).isEmpty());
    }

    private static boolean matchesKeyword(CandidateNotice notice, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String wanted = keyword.strip().toLowerCase(Locale.ROOT);
        return contains(notice.title(), wanted)
                || notice.complexes().stream().anyMatch(complex -> contains(complex.name(), wanted));
    }

    private static boolean contains(String text, String wanted) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(wanted);
    }

    /** 면적을 확인하지 못한 주택형은 범위 안이라고 볼 수 없습니다. */
    private static boolean matchesArea(CandidateNotice notice, BigDecimal minimum, BigDecimal maximum) {
        return minimum == null && maximum == null || notice.models().stream()
                .map(AnnouncementQueryService.CandidateModel::exclusiveAreaM2).filter(Objects::nonNull)
                .anyMatch(area -> (minimum == null || area.compareTo(minimum) >= 0)
                        && (maximum == null || area.compareTo(maximum) <= 0));
    }

    private static LocalDate nextDeadline(CandidateNotice notice, LocalDate today) {
        return receipts(notice).stream().map(OfficialSchedule::endsOn)
                .filter(date -> date != null && !date.isBefore(today)).min(Comparator.naturalOrder()).orElse(null);
    }

    private static List<OfficialSchedule> receipts(CandidateNotice notice) {
        return notice.schedules().stream().filter(schedule -> ReceiptState.isReceipt(schedule.eventType())).toList();
    }

    private static List<CandidateComplex> complexesIn(CandidateNotice notice, Bounds bounds) {
        return notice.complexes().stream().filter(complex -> complex.latitude() != null
                && between(complex.longitude(), bounds.west(), bounds.east())
                && between(complex.latitude(), bounds.south(), bounds.north())).toList();
    }

    private static boolean between(BigDecimal value, BigDecimal from, BigDecimal to) {
        return value.compareTo(from) >= 0 && value.compareTo(to) <= 0;
    }

    private static DiscoveryPageMap map(List<Analyzed> found, Bounds bounds) {
        var pins = found.stream().flatMap(item -> complexesIn(item.notice(), bounds).stream()
                .map(complex -> new MapPin(Long.toString(item.id()), Long.toString(complex.complexId()),
                        new Point(complex.longitude(), complex.latitude())))).limit(MAX_PINS + 1L).toList();
        return new DiscoveryPageMap(pins.stream().limit(MAX_PINS).toList(), pins.size() > MAX_PINS);
    }

    private static MatchItem matchItem(Analyzed item, Evaluation evaluation) {
        var notice = item.notice();
        var analysis = item.analysis();
        var living = evaluation == null ? Living.NOT_EVALUATED : evaluation.of(item.id());
        return new MatchItem(Long.toString(item.id()), notice.title(), Region.valueOf(notice.region()),
                notice.noticeDate(), Optional.ofNullable(notice.officialUrl()).map(URI::create).orElse(null),
                notice.supplies().stream().map(CandidateSupply::type).distinct().map(SupplyType::valueOf).toList(),
                SourceStatus.valueOf(notice.sourceStatus()), analysis.eligibilityStatus(), analysis.state(),
                analysis.evaluationBasis(), analysis.deferralCauses(), item.closed()
                        ? MatchItemNoticeLifecycleStatus.CLOSED : MatchItemNoticeLifecycleStatus.ACTIVE,
                analysis.candidateBases(), analysis.confirmationItems(), living.status(), living.matched(),
                living.averageSeconds());
    }

    record CandidateCounts(int confirmed, int projected) {
    }

    /** @param deadline 오늘 이후 가장 가까운 접수 마감. 확인되지 않으면 null */
    private record Analyzed(CandidateNotice notice, NoticeAnalysis analysis, boolean closed, LocalDate deadline) {
        private long id() {
            return notice.announcementId();
        }

        /** 모든 신청 경로가 확정 미충족인 공고만 후보에서 뺍니다. */
        private boolean candidate() {
            return analysis.state() != MatchItemAnalysisState.INELIGIBLE;
        }
    }
}
