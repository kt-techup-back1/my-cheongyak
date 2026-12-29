package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import kr.co.mycheongyak.eligibility.application.EligibilityResult;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.location.application.LocationMvpContract;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.location.application.LocationMvpContract.NearbyFacility;
import kr.co.mycheongyak.location.application.LocationMvpService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.Preferences;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.Bounds;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPage;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryPageWalkingEvaluation;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.DiscoveryQuery;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItem;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemAnalysisState;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemLivingEnvironmentStatus;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemNoticeLifecycleStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.UNSUPPORTED_SUPPLY;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause.USER_INPUT_MISSING;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.TODAY;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.met;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.notMet;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.notice;
import static kr.co.mycheongyak.personalization.application.RecommendationFixtures.review;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 맞춤 추천의 필터·분류·정렬·페이지입니다(FR-11, 서비스 기획서 6-1·6-2절). 자격 결과와 도보 경로는 대역입니다.
 * 실패하면 신청할 수 있는 공고가 빠지거나, 쪽을 넘길 때 공고가 겹치거나 사라질 수 있습니다.
 */
class RecommendationSearchTest {
    private static final AnalysisIdentity MEMBER = new AnalysisIdentity.Member(42);
    private static final JsonMapper JSON = new JsonMapper();

    private final AnnouncementQueryService announcements = mock(AnnouncementQueryService.class);
    private final MemberProfileService profiles = mock(MemberProfileService.class);
    private final ProfileAnswerReader answers = mock(ProfileAnswerReader.class);
    private final MemberEligibilityService analysis = mock(MemberEligibilityService.class);
    private final LocationMvpService location = mock(LocationMvpService.class);
    private final List<CandidateNotice> notices = new ArrayList<>();
    private final Map<Long, List<SupplyEligibilityResult>> eligibility = new HashMap<>();
    private final Map<Long, List<NearbyFacility>> nearby = new HashMap<>();
    private RecommendationSearch search;

    @BeforeEach
    void setUp() {
        when(announcements.findActiveCandidates(anyLong(), anyInt())).thenAnswer(call -> notices.stream()
                .filter(notice -> notice.announcementId() > call.<Long>getArgument(0))
                .limit(call.<Integer>getArgument(1)).toList());
        when(announcements.findActiveCandidatesByIds(any())).thenAnswer(call -> notices.stream()
                .filter(notice -> call.<Collection<Long>>getArgument(0).contains(notice.announcementId())).toList());
        when(answers.findMemberAnswers(42)).thenReturn(Optional.of(mock()));
        when(location.findNearby(any(), any())).thenAnswer(call -> nearby.getOrDefault(
                call.<AnnouncementQueryService.ComplexLocation>getArgument(0).complexId(), List.of()));
        preferences();
        var clock = Clock.fixed(TODAY.atTime(12, 0).atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("UTC"));
        var walking = new WalkingEvaluator(location,
                new WalkingSearchSettings(1000, 20, 30, Duration.ofSeconds(3)), clock);
        when(analysis.analyzeNotices(any(), any())).thenReturn(eligibility);
        search = new RecommendationSearch(announcements, analysis, profiles, answers,
                walking, clock);
    }

    /** 확정 후보는 확정 충족만 세고, 확인이 더 필요한 공고는 세지 않습니다(04 기능 정의서 3-0절, #194). */
    @Test
    void candidateCountsKeepConfirmedEligibleApartFromReviewAndProjected() {
        add(notice(1).receipt(TODAY, TODAY.plusDays(3)).build(), met(1, 0));
        add(notice(2).receipt(TODAY, TODAY.plusDays(3)).build(), review(2, 0, USER_INPUT_MISSING));
        add(notice(3).receipt(TODAY, TODAY.plusDays(3)).build(), notMet(3, 0));
        add(notice(4).receipt(TODAY, TODAY.plusDays(3)).build(), RecommendationFixtures.result(4, 0,
                SupplyEligibilityResult.Applicant.SELF, "NEEDS_REVIEW",
                EligibilityResult.EvaluationBasis.PROJECTED_FUTURE,
                List.of(EligibilityResult.DeferralCause.FUTURE_REFERENCE_DATE), List.of()));
        add(notice(5).receipt(TODAY.minusDays(5), TODAY.minusDays(1)).build(), met(5, 0));
        add(notice(6).receipt(TODAY.plusDays(3), TODAY.plusDays(5)).build(), met(6, 0));
        add(notice(7).build(), met(7, 0));
        add(notice(8).build(), RecommendationFixtures.result(8, 0,
                SupplyEligibilityResult.Applicant.SELF, "NEEDS_REVIEW",
                EligibilityResult.EvaluationBasis.PROJECTED_FUTURE,
                List.of(EligibilityResult.DeferralCause.FUTURE_REFERENCE_DATE), List.of()));

        assertThat(search.countCandidates(MEMBER))
                .isEqualTo(new RecommendationSearch.CandidateCounts(2, 1));
    }

    @Test
    void sortsByStatusThenFacilitiesThenWalkingTimeThenDeadlineThenId() {
        // Given: 뒤로 갈수록 순위가 높도록 ID를 배치한다. 공고마다 단지 하나가 있고 시설 도보 시간이 다르다.
        preferences("PARK", "SUBWAY");
        add(located(1).receipt(TODAY, TODAY.plusDays(1)).build(), notMet(1, 0));
        add(located(2).receipt(TODAY, TODAY.plusDays(1)).build(), review(2, 0, USER_INPUT_MISSING));
        add(located(3).build(), met(3, 0));
        add(located(4).receipt(TODAY, TODAY.plusDays(9)).build(), met(4, 0));
        add(located(5).receipt(TODAY, TODAY.plusDays(5)).build(), met(5, 0));
        add(located(6).receipt(TODAY, TODAY.plusDays(5)).build(), met(6, 0));
        add(located(7).build(), met(7, 0));
        add(located(8).build(), met(8, 0));
        add(located(9).build(), met(9, 0));
        walk(7, FacilityCategory.PARK, 500);
        walk(8, FacilityCategory.PARK, 300);
        walk(9, FacilityCategory.PARK, 590);
        walk(9, FacilityCategory.SUBWAY, 590);

        assertThat(ids(search("ALL"))).containsExactly("9", "8", "7", "5", "6", "4", "3", "2", "1");
    }

    @Test
    void estimatedFacilitiesAffectOrderButNotMatchedCount() {
        // Given: 1번은 시설 데이터 없음, 2번은 400m 시설의 경로 실패(추정), 3번은 실제 확인이다.
        preferences("PARK");
        for (long id = 1; id <= 3; id++) {
            add(located(id).build(), met(id, 0));
        }
        facility(2, FacilityCategory.PARK, LocationMvpContract.evaluateWalking(Result.Unavailable.ROUTE_FAILED));
        walk(3, FacilityCategory.PARK, 500);

        var page = search("ALL");

        assertThat(ids(page)).containsExactly("3", "2", "1");
        assertThat(page.items()).extracting(MatchItem::matchedFacilityCount).containsExactly(1, 0, 0);
        assertThat(page.items()).extracting(MatchItem::livingEnvironmentStatus).containsExactly(
                MatchItemLivingEnvironmentStatus.MET, MatchItemLivingEnvironmentStatus.ROUTE_FAILED,
                MatchItemLivingEnvironmentStatus.NOT_EVALUATED);
        assertThat(page.walkingEvaluation()).isEqualTo(new DiscoveryPageWalkingEvaluation(2, false));
    }

    @Test
    void memberWithoutProfileSeesNewestFirstWithoutWalking() {
        // Given: 프로필이 없고 선호만 저장한 회원이다.
        when(answers.findMemberAnswers(42)).thenReturn(Optional.empty());
        preferences("PARK");
        add(notice(1).noticeDate(TODAY.minusDays(1)).build(), review(1, 0, USER_INPUT_MISSING));
        add(notice(2).noticeDate(TODAY.minusDays(3)).build(), review(2, 0, UNSUPPORTED_SUPPLY));
        add(notice(3).noticeDate(null).build());
        add(notice(4).noticeDate(TODAY.minusDays(1)).build(), review(4, 0, USER_INPUT_MISSING));

        var page = search("ALL");

        assertThat(ids(page)).containsExactly("4", "1", "2", "3");
        assertThat(page.walkingEvaluation()).isNull();
        verifyNoInteractions(location);
    }

    @Test
    void guestIsSortedByAnswersWithoutReadingMemberData() {
        add(notice(1).build(), notMet(1, 0));
        add(notice(2).build(), met(2, 0));
        var guest = new AnalysisIdentity.Guest(new GuestAnswers(JSON.createObjectNode()));

        var page = search.search(guest, query("{\"scope\":\"ALL\"}"));

        assertThat(ids(page)).containsExactly("2", "1");
        assertThat(page.walkingEvaluation()).isNull();
        verifyNoInteractions(profiles, answers, location);
    }

    @ParameterizedTest
    @CsvSource({"ALL, 1 2 3 4 5", "CANDIDATE, 1 2 3", "EXCLUDED, 4", "CLOSED, 5"})
    void scopesFollowTheTabs(String scope, String expected) {
        add(notice(1).build(), met(1, 0));
        add(notice(2).build(), review(2, 0, UNSUPPORTED_SUPPLY));
        add(notice(3).build());
        add(notice(4).build(), notMet(4, 0));
        add(notice(5).receipt(TODAY.minusDays(9), TODAY.minusDays(1)).build(), met(5, 0));

        var page = search(scope);

        assertThat(ids(page)).containsExactlyInAnyOrder(expected.split(" "));
        assertThat(page.totalElements()).isEqualTo(expected.split(" ").length);
    }

    @Test
    void closedNoticesKeepTheirLifecycleAndSkipWalking() {
        preferences("PARK");
        add(located(1).receipt(TODAY.minusDays(9), TODAY.minusDays(1)).build(), met(1, 0));
        walk(1, FacilityCategory.PARK, 100);

        assertThat(search("CLOSED").items()).singleElement().satisfies(item -> {
            assertThat(item.noticeLifecycleStatus()).isEqualTo(MatchItemNoticeLifecycleStatus.CLOSED);
            assertThat(item.livingEnvironmentStatus()).isEqualTo(MatchItemLivingEnvironmentStatus.NOT_EVALUATED);
        });
        verify(location, never()).walkingRoute(anyLong(), anyLong(), anyLong());
    }

    @Test
    void analysisStatesNarrowTheScope() {
        add(notice(1).build(), met(1, 0));
        add(notice(2).build(), review(2, 0, USER_INPUT_MISSING));
        add(notice(3).build(), notMet(3, 0));

        assertThat(ids(searchJson("{\"scope\":\"CANDIDATE\",\"analysisStates\":[\"USER_INPUT_NEEDED\",\"INELIGIBLE\"]}")))
                .containsExactly("2");
        assertThat(ids(searchJson("{\"scope\":\"CANDIDATE\",\"analysisStates\":[]}"))).containsExactly("1", "2");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"keyword\":\" 문래 \"                          | 1",
        "\"keyword\":\"sk\"                              | 2",
        "\"keyword\":\"  \"                              | 1 2 3",
        "\"region\":\"GYEONGGI\"                         | 2",
        "\"housingType\":\"HAPPY_RENTAL\"                | 2",
        "\"recruitmentType\":\"REMAINING\"               | 3",
        "\"supplyType\":\"NEWLYWED\"                     | 1",
        "\"minExclusiveAreaM2\":60                       | 2",
        "\"maxExclusiveAreaM2\":59.9                     | 1",
        "\"minExclusiveAreaM2\":59.9,\"maxExclusiveAreaM2\":84 | 1 2",
        "\"receiptStatus\":\"OPEN\"                      | 1",
        "\"receiptStatus\":\"UPCOMING\"                  | 2",
        "\"receiptStatus\":\"UNKNOWN\"                   | 3",
        "\"receiptStatus\":\"CANCELED\"                  | ''"})
    void filtersCombineWithTheScope(String condition, String expected) {
        add(notice(1).title("해링턴 플레이스 문래").supplies("GENERAL", "NEWLYWED").area("59.9")
                .receipt(TODAY, TODAY).build());
        add(notice(2).region("GYEONGGI").complex(200, "SK뷰", null, null).area("84")
                .housing(AnnouncementImportService.HousingType.HAPPY_RENTAL, AnnouncementImportService.RecruitmentType.MAIN)
                .receipt(TODAY.plusDays(1), TODAY.plusDays(2)).build());
        add(notice(3).area(null).housing(AnnouncementImportService.HousingType.PRIVATE_APT,
                AnnouncementImportService.RecruitmentType.REMAINING).build());

        assertThat(ids(searchJson("{\"scope\":\"ALL\"," + condition + "}")))
                .containsExactlyInAnyOrder(expected.isEmpty() ? new String[0] : expected.split(" "));
    }

    @Test
    void mapUsesTheSameFilterBeforePaging() {
        // Given: 경계 위(1), 경계 안의 다른 단지(2), 밖(3), 좌표 미확인(4)이다.
        add(notice(1).complex(100, "A", "37.4", "126.8").build());
        add(notice(2).complex(200, "B", "37.5", "126.9").complex(201, "밖", "38.5", "126.9").build());
        add(notice(3).complex(300, "C", "37.7", "126.9").build());
        add(notice(4).complex(400, "D", null, null).build());

        var page = searchJson("""
                {"scope":"ALL","size":1,"bounds":{"west":126.8,"south":37.4,"east":127.0,"north":37.6}}""");

        assertThat(page.totalElements()).isEqualTo(2);
        assertThat(page.items()).hasSize(1);
        assertThat(page.map().items()).extracting(pin -> pin.announcementId() + ":" + pin.complexId())
                .containsExactly("1:100", "2:200");
        assertThat(page.map().truncated()).isFalse();
        assertThat(search("ALL").map()).isNull();
    }

    @Test
    void mapPinsAreCapped() {
        for (long id = 1; id <= 201; id++) {
            add(notice(id).complex(id * 100, "A", "37.5", "126.9").build());
        }
        var page = search.search(MEMBER, new DiscoveryQuery(PersonalizationMvpContract.DiscoveryScope.ALL, null, null,
                null, null, null, null, null, null, null, null, new Bounds(BigDecimal.valueOf(126),
                BigDecimal.valueOf(37), BigDecimal.valueOf(127), BigDecimal.valueOf(38)), null, null));

        assertThat(page.map().items()).hasSize(200);
        assertThat(page.map().truncated()).isTrue();
        assertThat(page.totalElements()).isEqualTo(201);
    }

    @Test
    void pagesCoverEveryNoticeOnce() {
        // Given: 배치 크기(200)보다 많고 정렬 키가 모두 같은 공고다.
        LongStream.rangeClosed(1, 450).forEach(id -> add(notice(id).build(), met(id, 0)));

        var seen = new ArrayList<String>();
        for (int page = 0; page < 9; page++) {
            seen.addAll(ids(searchJson("{\"scope\":\"CANDIDATE\",\"size\":50,\"page\":" + page + "}")));
        }

        assertThat(seen).hasSize(450).doesNotHaveDuplicates();
        assertThat(search("ALL").items()).hasSize(20);
        assertThat(searchJson("{\"scope\":\"ALL\",\"size\":50,\"page\":2147483647}").items()).isEmpty();
    }

    @Test
    void itemCarriesNoticeSummaryAndEvidence() {
        add(notice(1).supplies("GENERAL", "GENERAL").build(), met(1, 0), review(1, 1, USER_INPUT_MISSING));

        assertThat(search("ALL").items()).singleElement().satisfies(item -> {
            assertThat(item.officialUrl()).hasToString("https://example.com/1");
            assertThat(item.supplyTypes()).containsExactly(PersonalizationMvpContract.SupplyType.GENERAL);
            assertThat(item.sourceStatus()).isEqualTo(PersonalizationMvpContract.SourceStatus.ACTIVE);
            assertThat(item.analysisState()).isEqualTo(MatchItemAnalysisState.ELIGIBLE);
            assertThat(item.candidateBases()).hasSize(2);
            assertThat(item.averageWalkingSeconds()).isNull();
        });
    }

    @Test
    void districtCodeStaysUnsupportedInsteadOfLookingEmpty() {
        assertThatThrownBy(() -> searchJson("{\"scope\":\"ALL\",\"districtCode\":\"11560\"}"))
                .isInstanceOfSatisfying(ApiException.class, error ->
                        assertThat(error.status()).isEqualTo(501));
        verifyNoInteractions(announcements, analysis);
    }

    @Test
    void candidateIdsDropOnlyNoticesWhereEveryRouteIsNotMet() {
        // Given: 충족, 판단 보류, 결과 없음, 일부 공급만 미충족, 모두 미충족, 접수가 끝난 충족 공고다.
        add(notice(1).build(), met(1, 0));
        add(notice(2).build(), review(2, 0, UNSUPPORTED_SUPPLY));
        add(notice(3).build());
        add(notice(4).supplies("GENERAL", "NEWLYWED").build(), notMet(4, 0));
        add(notice(5).build(), notMet(5, 0));
        add(notice(6).receipt(TODAY.minusDays(9), TODAY.minusDays(1)).build(), met(6, 0));

        // When·Then: 캘린더 일정을 잃지 않도록 확정 미충족인 5번만 빠진다.
        assertThat(candidates(1L, 2L, 3L, 4L, 5L, 6L)).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 6L);
    }

    @Test
    void candidateIdsStayWithinTheRequestAndSkipPreferencesAndWalking() {
        // Given: 2번은 요청하지 않고, 99번은 활성 공고 조회에 없다. 시설 선호가 있는 회원이다.
        preferences("PARK");
        add(located(1).build(), met(1, 0));
        add(located(2).build(), met(2, 0));
        walk(1, FacilityCategory.PARK, 100);

        assertThat(candidates(1L, 99L)).containsExactly(1L);
        verifyNoInteractions(profiles, answers, location);
    }

    @Test
    void emptyRequestReadsAndAnalyzesNothing() {
        assertThat(candidates()).isEmpty();
        verifyNoInteractions(announcements, analysis);
    }

    @Test
    void candidateIdsReadInBatchesButAnalyzeOnce() {
        // Given: 배치 크기(200)보다 많은 450건을 요청한다.
        LongStream.rangeClosed(1, 450).forEach(id -> add(notice(id).build(), met(id, 0)));

        var found = search.findCandidateAnnouncementIds(MEMBER,
                LongStream.rangeClosed(1, 450).boxed().collect(Collectors.toSet()));

        assertThat(found).hasSize(450);
        verify(announcements, times(3)).findActiveCandidatesByIds(argThat(ids -> ids.size() <= 200));
        verify(analysis, times(1)).analyzeNotices(any(), any());
    }

    private Set<Long> candidates(Long... ids) {
        return search.findCandidateAnnouncementIds(MEMBER, Set.of(ids));
    }

    private void add(CandidateNotice notice, SupplyEligibilityResult... results) {
        notices.add(notice);
        eligibility.put(notice.announcementId(), Arrays.asList(results));
    }

    /** 단지 ID는 공고 ID × 100, 위도는 공고마다 달라 시설 대역을 공고별로 나눌 수 있습니다. */
    private static RecommendationFixtures.NoticeBuilder located(long id) {
        return notice(id).complex(id * 100, "단지", "37." + id, "126.9");
    }

    private void walk(long noticeId, FacilityCategory category, int seconds) {
        facility(noticeId, category, LocationMvpContract.evaluateWalking(new Result.Route(400, seconds)));
    }

    private void facility(long noticeId, FacilityCategory category, LocationMvpContract.WalkingResult route) {
        long facilityId = noticeId * 10 + category.ordinal();
        nearby.computeIfAbsent(noticeId * 100, ignored -> new ArrayList<>())
                .add(new NearbyFacility(Long.toString(facilityId), "시설", category, null, 400));
        when(location.walkingRoute(anyLong(), anyLong(), eq(facilityId))).thenReturn(route);
    }

    private void preferences(String... facilities) {
        when(profiles.readPreferences(42)).thenReturn(new Preferences(List.of(), List.of(facilities), List.of()));
    }

    private DiscoveryPage search(String scope) {
        return searchJson("{\"scope\":\"" + scope + "\"}");
    }

    private DiscoveryPage searchJson(String json) {
        return search.search(MEMBER, query(json));
    }

    private static DiscoveryQuery query(String json) {
        return JSON.readValue(json, DiscoveryQuery.class);
    }

    private static List<String> ids(DiscoveryPage page) {
        return page.items().stream().map(MatchItem::id).toList();
    }
}
