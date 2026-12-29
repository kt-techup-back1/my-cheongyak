package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.integration.AddressGeocoder;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Query;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Located;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unavailable;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unresolved;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.ManualImportFence;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository.MissingCoordinates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 저장된 청약홈 공고 중 좌표가 없는 단지의 주소를 검증한 좌표로 채웁니다(#256).
 *
 * <p>수집 저장이 끝난 뒤 따로 실행합니다. 수집 입력에 좌표를 넣으면 부분 수집이나 이미 저장된 공고를 채우지 못하고
 * 공고 지문도 바뀌기 때문입니다. 외부 조회는 트랜잭션 밖에서 하고, 공고마다 짧은 트랜잭션으로 저장합니다.
 *
 * <p>위치를 정하지 못하면 좌표는 null로 두고 제공자와 확인 시각만 남겨 같은 주소를 바로 다시 조회하지 않습니다.
 * 응답을 받지 못한 단지는 표시하지 않아 다음 수집에서 다시 조회합니다.
 */
@Service
@EnableConfigurationProperties(GeocodingSettings.class)
public class ComplexGeocodingService {
    private static final Logger LOG = LoggerFactory.getLogger(ComplexGeocodingService.class);
    private static final List<String> SOURCES =
            List.of("CHEONGYAKHOME", "청약홈", "CHEONGYAKHOME_REMAINING", "CHEONGYAKHOME_OPTIONAL");
    /** 저장 지역 코드의 시·도 이름입니다. 없는 지역은 행정구역을 확인할 수 없어 조회하지 않습니다. */
    private static final Map<String, String> SIDO = Map.of("SEOUL", "서울특별시", "GYEONGGI", "경기도");

    private final AddressGeocoder geocoder;
    private final AnnouncementRepository announcements;
    private final NoticeComplexRepository complexes;
    private final ManualImportFence fence;
    private final TransactionTemplate transaction;
    private final GeocodingSettings settings;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();
    /** 응답을 받지 못한 단지 ID입니다. 오래된 실패부터 두며, 재시작하면 비워집니다. running을 얻은 실행만 바꿉니다. */
    private final Set<Long> failed = new LinkedHashSet<>();

    ComplexGeocodingService(AddressGeocoder geocoder, AnnouncementRepository announcements,
                            NoticeComplexRepository complexes, ManualImportFence fence,
                            TransactionTemplate transaction, GeocodingSettings settings, Clock clock) {
        this.geocoder = geocoder;
        this.announcements = announcements;
        this.complexes = complexes;
        this.fence = fence;
        this.transaction = transaction;
        this.settings = settings;
        this.clock = clock;
    }

    /** 수집 뒤에 부릅니다. 이미 끝난 수집의 결과를 바꾸지 않도록 실패해도 예외를 던지지 않습니다. */
    public void fillMissing() {
        if (!geocoder.configured() || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            fill();
        } catch (RuntimeException e) {
            LOG.warn("단지 좌표 변환을 마치지 못했습니다: exception={}", e.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }

    private void fill() {
        Instant startedAt = clock.instant();
        // 조회 상한을 정렬 전에 적용하면 앞의 단지들이 계속 실패할 때 한도 밖 공고를 읽지 못합니다.
        int candidateLimit = (int) Math.min(Integer.MAX_VALUE, (long) settings.maxComplexesPerRun() + failed.size());
        var found = complexes.findMissingCoordinates(SOURCES, SIDO.keySet(),
                startedAt.minus(settings.retryAfter()).atOffset(ZoneOffset.UTC),
                Limit.of(candidateLimit));
        // 같은 주소만 계속 실패해도 나머지가 밀리지 않도록, 실패했던 단지는 다른 단지 뒤에 먼저 실패한 순서로 둡니다.
        Map<Long, Integer> failureOrder = new HashMap<>();
        failed.forEach(id -> failureOrder.put(id, failureOrder.size()));
        var targets = found.stream()
                .sorted(Comparator.comparingInt(target -> failureOrder.getOrDefault(target.complexId(), -1)))
                .limit(settings.maxComplexesPerRun()).toList();
        // 한 공고의 단지를 모아 한 번에 저장해야 revision이 한 번만 오릅니다.
        Map<Long, Map<MissingCoordinates, Result>> byNotice = new LinkedHashMap<>();
        var lookup = new Lookup(startedAt.plus(settings.timeBudget()));
        for (var target : targets) {
            byNotice.computeIfAbsent(target.announcementId(), id -> new LinkedHashMap<>())
                    .put(target, lookup.locate(target));
        }
        for (var entry : byNotice.entrySet()) {
            try {
                transaction.executeWithoutResult(status -> store(entry.getValue()));
            } catch (RuntimeException e) {
                LOG.warn("단지 좌표 저장 실패: announcementId={} exception={}",
                        entry.getKey(), e.getClass().getSimpleName());
            }
        }
        if (!targets.isEmpty()) {
            LOG.info("단지 좌표 변환: 대상={} 성공={} 위치미확정={} 미조회·실패={}",
                    targets.size(), lookup.located, lookup.unresolved, lookup.unavailable);
        }
    }

    private void store(Map<MissingCoordinates, Result> results) {
        var first = results.keySet().iterator().next();
        // 수집 저장과 같은 잠금이라, 조회하는 동안 바뀐 주소·좌표를 아래에서 확인할 수 있습니다.
        fence.lockSource(first.source());
        Announcement notice = announcements.findById(first.announcementId().longValue()).orElse(null);
        if (notice == null || !"ACTIVE".equals(notice.sourceStatus()) || notice.supersededByAnnouncementId() != null) {
            return;
        }
        Map<Long, NoticeComplex> rows = complexes.findByAnnouncementId(notice.id()).stream()
                .collect(Collectors.toMap(NoticeComplex::id, row -> row));
        OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
        var gaps = notice.coordinateGaps();
        boolean located = false;
        for (var entry : results.entrySet()) {
            NoticeComplex row = rows.get(entry.getKey().complexId());
            if (row == null || changedSince(entry.getKey(), row)) {
                continue;
            }
            switch (entry.getValue()) {
                case Located point -> {
                    row.recordCoordinates(point.latitude(), point.longitude(), point.source(), now);
                    gaps.remove(row.complexKey());
                    located = true;
                }
                case Unresolved unresolved -> {
                    row.recordCoordinates(null, null, unresolved.source(), now);
                    gaps.add(row.complexKey());
                }
                case Unavailable unavailable -> gaps.add(row.complexKey());
            }
            complexes.save(row);
        }
        notice.recordCoordinateGaps(gaps);
        if (located) {
            notice.applyState(notice.sourceStatus(), notice.cancellationEvidence(), notice.revision() + 1L, now);
        }
        announcements.save(notice);
    }

    /** 조회하는 동안 주소·이름이 바뀌었거나 다른 경로가 좌표를 기록했으면 이번 결과는 그 단지의 것이 아닙니다. */
    private static boolean changedSince(MissingCoordinates target, NoticeComplex row) {
        return row.latitude() != null || !Objects.equals(target.address(), row.address())
                || !Objects.equals(target.name(), row.name())
                || !Objects.equals(instant(target.checkedAt()), instant(row.coordinateVerifiedAt()));
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    /** 실행 한 번의 외부 조회입니다. 상한에 닿으면 남은 단지는 호출하지 않고 조회 실패로 돌려줍니다. */
    private final class Lookup {
        private final Map<Query, Result> answered = new HashMap<>();
        private final Instant deadline;
        private int consecutiveFailures;
        private boolean stopped;
        private int located;
        private int unresolved;
        private int unavailable;

        private Lookup(Instant deadline) {
            this.deadline = deadline;
        }

        private Result locate(MissingCoordinates target) {
            Result result = ask(target.complexId(),
                    new Query(SIDO.get(target.region()), target.address(), target.name()));
            switch (result) {
                case Located point -> located++;
                case Unresolved none -> unresolved++;
                case Unavailable failure -> unavailable++;
            }
            return result;
        }

        private Result ask(Long complexId, Query query) {
            Result known = answered.get(query);
            if (known != null) {
                failed.remove(complexId);
                return known;
            }
            if (stopped || !clock.instant().isBefore(deadline)) {
                return Unavailable.LOOKUP_FAILED;
            }
            Result result = geocoder.locate(query);
            failed.remove(complexId);
            if (result instanceof Unavailable) {
                failed.add(complexId);
                consecutiveFailures++;
                stopped = result == Unavailable.QUOTA_EXCEEDED
                        || consecutiveFailures >= settings.maxConsecutiveFailures();
            } else {
                consecutiveFailures = 0;
                answered.put(query, result);
            }
            return result;
        }
    }
}
