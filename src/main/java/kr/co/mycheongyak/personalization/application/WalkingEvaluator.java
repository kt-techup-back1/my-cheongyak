package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateComplex;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.ComplexLocation;
import kr.co.mycheongyak.location.application.LocationMvpContract;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.location.application.LocationMvpContract.NearbyFacility;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResult;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResultEvaluationState;
import kr.co.mycheongyak.location.application.LocationMvpService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract.MatchItemLivingEnvironmentStatus;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 선호 시설까지의 도보 시간을 상한 안에서 확인합니다(FR-11, #195).
 *
 * <p>외부 호출이 있으므로 DB 트랜잭션 안에서 부르지 않습니다. 앞에 놓인 공고부터 평가하므로 호출자가 순서를 정합니다.
 * 확인하지 못한 이유(좌표·경로·한도·시설 데이터 없음)는 미충족과 구분해 남깁니다.
 */
@Component
@EnableConfigurationProperties(WalkingSearchSettings.class)
final class WalkingEvaluator {
    /** 경로를 모를 때 가까운 시설로 추정하는 직선거리입니다(#190 합의). 정렬에만 쓰고 충족으로 세지 않습니다. */
    private static final int ESTIMATE_METERS = 500;
    /** 한 유형에서 가까운 순으로 확인할 시설 수입니다. 한 공고가 요청 상한을 모두 쓰지 않게 합니다. */
    private static final int ROUTES_PER_CATEGORY = 3;

    private final LocationMvpService location;
    private final WalkingSearchSettings settings;
    private final Clock clock;

    WalkingEvaluator(LocationMvpService location, WalkingSearchSettings settings, Clock clock) {
        this.location = location;
        this.settings = settings;
        this.clock = clock;
    }

    /** @param notices 먼저 평가할 순서로 놓인 공고 */
    Evaluation evaluate(List<CandidateNotice> notices, Collection<FacilityCategory> preferred) {
        var budget = new Budget(clock.instant().plus(settings.searchTimeBudget()));
        var result = new HashMap<Long, Living>();
        int evaluated = 0;
        for (var notice : notices) {
            int before = budget.routes;
            result.put(notice.announcementId(), evaluate(notice, preferred, budget));
            if (budget.routes > before) {
                evaluated++;
            }
        }
        return new Evaluation(Map.copyOf(result), evaluated, budget.truncated);
    }

    private Living evaluate(CandidateNotice notice, Collection<FacilityCategory> preferred, Budget budget) {
        var verified = notice.complexes().stream().filter(complex -> complex.latitude() != null).toList();
        if (verified.isEmpty()) {
            return new Living(MatchItemLivingEnvironmentStatus.LOCATION_UNCONFIRMED, 0, 0, null);
        }
        var destinations = new ArrayList<Destination>();
        int looked = 0;
        for (var complex : verified) {
            if (!budget.takeComplex()) {
                break;
            }
            looked++;
            location.findNearby(locationOf(notice, complex), preferred)
                    .forEach(facility -> destinations.add(new Destination(complex.complexId(), facility)));
        }
        if (looked == 0) {
            return Living.NOT_EVALUATED;
        }
        destinations.sort(Comparator.comparingInt(Destination::straightMeters));
        // 일부 단지를 보지 못했으면 가까운 시설이 없다고 확정할 수 없습니다.
        MatchItemLivingEnvironmentStatus unseen = looked < verified.size() ? MatchItemLivingEnvironmentStatus.QUOTA_PARTIAL
                : verified.size() < notice.complexes().size() ? MatchItemLivingEnvironmentStatus.LOCATION_UNCONFIRMED
                : MatchItemLivingEnvironmentStatus.NOT_MET;
        var types = preferred.stream().map(category -> evaluateType(notice.announcementId(),
                destinations.stream().filter(item -> item.facility().category() == category).toList(),
                unseen, budget)).toList();
        return summarize(types);
    }

    private TypeResult evaluateType(long noticeId, List<Destination> destinations,
                                    MatchItemLivingEnvironmentStatus unseen, Budget budget) {
        if (destinations.isEmpty()) {
            // 시설이 정말 없는지, 아직 적재하지 않았는지(#257) 구분할 수 없습니다.
            return new TypeResult(MatchItemLivingEnvironmentStatus.NOT_EVALUATED, null, false);
        }
        var unverified = new ArrayList<Destination>();
        var status = unseen;
        int tried = 0;
        for (var destination : destinations) {
            if (destination.straightMeters() > settings.prefilterStraightMeters()) {
                break;
            }
            if (tried == ROUTES_PER_CATEGORY || !budget.takeRoute()) {
                budget.truncated = true;
                status = MatchItemLivingEnvironmentStatus.QUOTA_PARTIAL;
                unverified.add(destination);
                break;
            }
            tried++;
            var route = route(noticeId, destination);
            switch (route.evaluationState()) {
                case MET -> {
                    return new TypeResult(MatchItemLivingEnvironmentStatus.MET, route.durationSeconds(), false);
                }
                case NOT_MET -> { }
                case QUOTA_PARTIAL -> {
                    budget.truncated = true;
                    status = MatchItemLivingEnvironmentStatus.QUOTA_PARTIAL;
                    unverified.add(destination);
                }
                default -> {
                    if (status == MatchItemLivingEnvironmentStatus.NOT_MET) {
                        status = MatchItemLivingEnvironmentStatus.valueOf(route.evaluationState().name());
                    }
                    unverified.add(destination);
                }
            }
        }
        // 가까운 순이므로 확인하지 못한 첫 시설이 500m를 넘으면 뒤의 시설도 넘습니다.
        boolean estimated = !unverified.isEmpty() && unverified.getFirst().straightMeters() <= ESTIMATE_METERS;
        return new TypeResult(status, null, estimated);
    }

    private WalkingResult route(long noticeId, Destination destination) {
        try {
            return location.walkingRoute(noticeId, destination.complexId(),
                    Long.parseLong(destination.facility().id()));
        } catch (ApiException replaced) {
            // 검색 중에 공고나 시설이 바뀐 경우입니다. 이 시설 하나 때문에 검색 전체를 실패시키지 않습니다.
            return LocationMvpContract.unavailableWalking(WalkingResultEvaluationState.ROUTE_FAILED);
        }
    }

    /** 하나라도 확인되면 충족, 모든 유형이 확인된 미충족일 때만 미충족입니다. */
    private static Living summarize(List<TypeResult> types) {
        var met = types.stream().filter(type -> type.seconds() != null).mapToInt(TypeResult::seconds).summaryStatistics();
        int estimated = (int) types.stream().filter(TypeResult::estimated).count();
        if (met.getCount() > 0) {
            return new Living(MatchItemLivingEnvironmentStatus.MET, (int) met.getCount(), estimated,
                    (int) Math.round(met.getAverage()));
        }
        var statuses = EnumSet.noneOf(MatchItemLivingEnvironmentStatus.class);
        types.forEach(type -> statuses.add(type.status()));
        var status = List.of(MatchItemLivingEnvironmentStatus.QUOTA_PARTIAL, MatchItemLivingEnvironmentStatus.ROUTE_FAILED,
                        MatchItemLivingEnvironmentStatus.LOCATION_UNCONFIRMED, MatchItemLivingEnvironmentStatus.NOT_EVALUATED)
                .stream().filter(statuses::contains).findFirst().orElse(MatchItemLivingEnvironmentStatus.NOT_MET);
        return new Living(status, 0, estimated, null);
    }

    private static ComplexLocation locationOf(CandidateNotice notice, CandidateComplex complex) {
        return new ComplexLocation(notice.announcementId(), complex.complexId(), complex.latitude(), complex.longitude());
    }

    /** 요청 하나가 쓸 수 있는 조회 수와 시간입니다. 상한에 걸리면 일부만 평가했음을 남깁니다. */
    private final class Budget {
        private final Instant deadline;
        private int complexes;
        private int routes;
        private boolean truncated;

        private Budget(Instant deadline) {
            this.deadline = deadline;
        }

        private boolean takeComplex() {
            if (complexes >= settings.maxComplexesPerSearch() || expired()) {
                truncated = true;
                return false;
            }
            complexes++;
            return true;
        }

        private boolean takeRoute() {
            if (routes >= settings.maxRoutesPerSearch() || expired()) {
                return false;
            }
            routes++;
            return true;
        }

        private boolean expired() {
            return !clock.instant().isBefore(deadline);
        }
    }

    private record Destination(long complexId, NearbyFacility facility) {
        private int straightMeters() {
            return facility.straightMeters();
        }
    }

    private record TypeResult(MatchItemLivingEnvironmentStatus status, Integer seconds, boolean estimated) {
    }

    /**
     * @param evaluatedNotices 도보 경로를 한 번 이상 조회한 공고 수
     * @param truncated 상한 때문에 일부만 평가했는지 여부
     */
    record Evaluation(Map<Long, Living> byNotice, int evaluatedNotices, boolean truncated) {
        Living of(long noticeId) {
            return byNotice.getOrDefault(noticeId, Living.NOT_EVALUATED);
        }
    }

    /**
     * @param matched 도보 10분 안으로 확인한 선호 유형 수
     * @param estimated 경로는 모르지만 직선 500m 안에 시설이 있는 유형 수. 정렬에만 씁니다
     * @param averageSeconds 확인한 유형의 평균 도보 시간. 없으면 null
     */
    record Living(MatchItemLivingEnvironmentStatus status, int matched, int estimated, Integer averageSeconds) {
        static final Living NOT_EVALUATED = new Living(MatchItemLivingEnvironmentStatus.NOT_EVALUATED, 0, 0, null);
    }
}
