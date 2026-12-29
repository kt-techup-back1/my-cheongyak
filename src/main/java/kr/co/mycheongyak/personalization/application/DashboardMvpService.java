package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateSupply;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;
import kr.co.mycheongyak.housing.application.ReceiptState;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.personalization.application.CalendarMvpService.CalendarScope;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.AnnouncementSummary;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Dashboard;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScore;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScoreAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScoreItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScoreScoreCompleteness;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardScoreStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DayCount;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Region;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.SourceStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.SupplyType;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.UpcomingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.CANDIDATE_COUNT;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.CLOSING_SOON;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.INTEREST_COUNT;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.NEW_MATCH_COUNT;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.PROFILE_COMPLETE;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.PROJECTED_CANDIDATE_COUNT;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.SCORE;
import static kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DashboardUnavailableSection.UPCOMING_EVENTS;

/**
 * 첫 화면용 요약입니다(FR-12, #194). 다른 도메인은 공개 Service로만 읽습니다.
 *
 * <p>트랜잭션을 열지 않습니다. 하위 조회가 각자의 트랜잭션에서 끝나므로 하나가 실패해도 나머지는 읽을 수 있습니다.
 * 실패한 항목은 0이나 빈 목록이 아니라 null로 두고 {@code unavailableSections}에 이름을 담습니다.
 */
@Service
public class DashboardMvpService {
    // 문서에 정해지지 않은 임시 기준입니다.
    private static final int CLOSING_SOON_DAYS = 7;
    private static final int UPCOMING_DAYS = 30;
    private static final int LIST_LIMIT = 5;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Logger log = LoggerFactory.getLogger(DashboardMvpService.class);

    private final PersonalizationMvpService recommendations;
    private final CalendarMvpService calendar;
    private final MemberInterestService interests;
    private final MemberNotificationService notifications;
    private final MemberEligibilityService eligibility;
    private final ProfileAnswerReader answers;
    private final AnnouncementQueryService announcements;
    private final Clock clock;

    DashboardMvpService(PersonalizationMvpService recommendations, CalendarMvpService calendar,
                        MemberInterestService interests, MemberNotificationService notifications,
                        MemberEligibilityService eligibility, ProfileAnswerReader answers,
                        AnnouncementQueryService announcements, Clock clock) {
        this.recommendations = recommendations;
        this.calendar = calendar;
        this.interests = interests;
        this.notifications = notifications;
        this.eligibility = eligibility;
        this.answers = answers;
        this.announcements = announcements;
        this.clock = clock;
    }

    public Dashboard dashboard(AnalysisIdentity identity) {
        var today = LocalDate.now(clock.withZone(SEOUL));
        var unavailable = EnumSet.noneOf(DashboardUnavailableSection.class);
        Long memberId = identity instanceof AnalysisIdentity.Member member ? member.memberId() : null;

        var counts = Optional.ofNullable(read(unavailable,
                () -> hasInput(identity) ? recommendations.countCandidates(identity) : null,
                CANDIDATE_COUNT, PROJECTED_CANDIDATE_COUNT));
        var score = Optional.ofNullable(read(unavailable,
                () -> hasInput(identity) ? toScore(eligibility.profileScore(identity)) : null,
                SCORE, PROFILE_COMPLETE));
        Integer newMatches = read(unavailable, () -> memberId == null
                ? 0 : Math.toIntExact(notifications.countUnreadNewMatches(memberId)), NEW_MATCH_COUNT);
        var events = read(unavailable,
                () -> upcomingEvents(identity, memberId == null ? CalendarScope.ALL : CalendarScope.FAVORITES, today),
                UPCOMING_EVENTS);
        var closing = read(unavailable, () -> closingSoon(today), CLOSING_SOON);
        Integer interestCount = memberId == null ? null : read(unavailable,
                () -> interests.findBookmarkedAnnouncementIds(memberId).size(), INTEREST_COUNT);

        // 입력이 없으면 분석 대상이 없어 후보는 0건이고, 예상 후보와 가점은 없습니다.
        return new Dashboard(
                unavailable.contains(CANDIDATE_COUNT) ? null
                        : counts.map(RecommendationSearch.CandidateCounts::confirmed).orElse(0),
                counts.map(RecommendationSearch.CandidateCounts::projected).orElse(null),
                score.orElse(null),
                newMatches, events, closing, interestCount,
                unavailable.contains(PROFILE_COMPLETE) ? null
                        : score.map(value -> value.status() == DashboardScoreStatus.AVAILABLE).orElse(false),
                List.copyOf(unavailable));
    }

    /**
     * 아직 없는 기능과 일시적인 장애만 항목 실패로 바꿉니다. 인증·인가 오류와 잘못된 SQL 같은 프로그래밍 오류는
     * 그대로 던집니다.
     */
    private static <T> T read(Set<DashboardUnavailableSection> unavailable, Supplier<T> query,
                              DashboardUnavailableSection... fields) {
        try {
            return query.get();
        } catch (ApiException ex) {
            if (ex.status() < 500) {
                throw ex;
            }
            return failed(unavailable, ex, fields);
        } catch (TransientDataAccessException | DataAccessResourceFailureException
                 | CannotCreateTransactionException ex) {
            return failed(unavailable, ex, fields);
        }
    }

    private static <T> T failed(Set<DashboardUnavailableSection> unavailable, RuntimeException ex,
                                DashboardUnavailableSection[] fields) {
        // 예외 메시지에는 SQL 값이 섞일 수 있어 종류만 남깁니다.
        log.warn("대시보드 항목 조회 실패: fields={}, cause={}", Arrays.toString(fields), ex.getClass().getSimpleName());
        Collections.addAll(unavailable, fields);
        return null;
    }

    private boolean hasInput(AnalysisIdentity identity) {
        return switch (identity) {
            case AnalysisIdentity.Member member -> answers.findMemberAnswers(member.memberId()).isPresent();
            case AnalysisIdentity.Guest ignored -> true;
            case AnalysisIdentity.Anonymous ignored -> false;
        };
    }

    private List<UpcomingEvent> upcomingEvents(AnalysisIdentity identity, CalendarScope scope, LocalDate today) {
        var days = calendar.calendar(identity, scope, today, today.plusDays(UPCOMING_DAYS), null, null).days()
                .stream().filter(day -> day.count() > 0).map(DayCount::date).sorted().toList();
        var events = new LinkedHashMap<String, UpcomingEvent>();
        for (var day : days) {
            for (var event : calendar.calendarDay(identity, scope, day, null, null).items()) {
                events.putIfAbsent(event.schedule().id(),
                        new UpcomingEvent(event.announcementId(), event.title(), event.schedule()));
            }
            if (events.size() >= LIST_LIMIT) {
                break;
            }
        }
        return events.values().stream().limit(LIST_LIMIT).toList();
    }

    /** 자격과 무관한 공개 목록입니다. 일정 조회가 대체됐거나 ACTIVE가 아닌 공고를 이미 뺍니다. */
    private List<AnnouncementSummary> closingSoon(LocalDate today) {
        var until = today.plusDays(CLOSING_SOON_DAYS);
        var ids = announcements.findOfficialSchedules(today, until).stream()
                .filter(row -> ReceiptState.isReceipt(row.eventType()) && row.endsOn() != null
                        && !row.endsOn().isBefore(today) && !row.endsOn().isAfter(until))
                .sorted(Comparator.comparing(OfficialSchedule::endsOn)
                        .thenComparingLong(OfficialSchedule::announcementId))
                .map(OfficialSchedule::announcementId).distinct().limit(LIST_LIMIT).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, CandidateNotice> notices = announcements.findActiveCandidatesByIds(ids).stream()
                .collect(Collectors.toMap(CandidateNotice::announcementId, Function.identity()));
        return ids.stream().map(notices::get).filter(Objects::nonNull).map(DashboardMvpService::summary).toList();
    }

    private static AnnouncementSummary summary(CandidateNotice notice) {
        return new AnnouncementSummary(Long.toString(notice.announcementId()), notice.title(),
                Region.valueOf(notice.region()), notice.noticeDate(),
                Optional.ofNullable(notice.officialUrl()).map(URI::create).orElse(null),
                notice.supplies().stream().map(CandidateSupply::type).distinct().map(SupplyType::valueOf).toList(),
                SourceStatus.valueOf(notice.sourceStatus()));
    }

    private static DashboardScore toScore(ProfileScore score) {
        return new DashboardScore(DashboardScoreStatus.valueOf(score.status().name()), score.totalPoints(),
                score.assumedCurrentStateGroups() == null ? null : score.assumedCurrentStateGroups().stream()
                        .map(group -> DashboardScoreAssumedCurrentStateGroupItem.valueOf(group.name())).toList(),
                score.scoreCompleteness() == null ? null
                        : DashboardScoreScoreCompleteness.valueOf(score.scoreCompleteness().name()),
                score.partialConfirmedPoints(), score.missingItemCodes(),
                score.items().stream()
                        .map(item -> new DashboardScoreItem(item.name(), item.points(), item.reason())).toList(),
                score.ruleVersion(), score.referenceDate());
    }
}
