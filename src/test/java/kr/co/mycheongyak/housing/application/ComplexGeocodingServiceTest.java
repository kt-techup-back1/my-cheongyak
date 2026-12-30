package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.integration.AddressGeocoder;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Query;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unavailable;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unresolved;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.ManualImportFence;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository.MissingCoordinates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 외부 조회의 상한과 실패 격리를 확인합니다. 저장 결과는 ComplexGeocodingIntegrationTest가 확인합니다. */
class ComplexGeocodingServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final Unresolved UNRESOLVED = new Unresolved("KAKAO_LOCAL");

    private final AddressGeocoder geocoder = mock(AddressGeocoder.class);
    private final NoticeComplexRepository complexes = mock(NoticeComplexRepository.class);
    private final TransactionTemplate transaction = mock(TransactionTemplate.class);
    private final Clock clock = mock(Clock.class);
    private final ComplexGeocodingService service = new ComplexGeocodingService(geocoder,
            mock(AnnouncementRepository.class), complexes, mock(ManualImportFence.class), transaction,
            new GeocodingSettings(7, Duration.ofSeconds(60), 3, Duration.ofDays(30)), clock);

    @BeforeEach
    void ready() {
        when(clock.instant()).thenReturn(NOW);
        when(geocoder.configured()).thenReturn(true);
        when(geocoder.locate(any())).thenReturn(UNRESOLVED);
    }

    @Test
    void missingKeySkipsTheWholeStep() {
        when(geocoder.configured()).thenReturn(false);

        service.fillMissing();

        verifyNoInteractions(complexes, transaction);
    }

    @Test
    void complexLimitAndRetryPeriodAreAppliedToTheQuery() {
        missing(1);

        service.fillMissing();

        verify(complexes).findMissingCoordinates(any(), any(),
                eq(NOW.minus(Duration.ofDays(30)).atOffset(ZoneOffset.UTC)), eq(Limit.of(7)));
    }

    @Test
    void consecutiveFailuresStopCallsButOtherNoticesAreStillRecorded() {
        missing(5);
        when(geocoder.locate(any())).thenReturn(Unavailable.LOOKUP_FAILED);

        service.fillMissing();

        verify(geocoder, times(3)).locate(any());
        verify(transaction, times(5)).executeWithoutResult(any());
    }

    @Test
    void answeredLookupResetsTheFailureCount() {
        missing(6);
        when(geocoder.locate(any())).thenReturn(Unavailable.LOOKUP_FAILED, Unavailable.LOOKUP_FAILED, UNRESOLVED,
                Unavailable.LOOKUP_FAILED, Unavailable.LOOKUP_FAILED, UNRESOLVED);

        service.fillMissing();

        verify(geocoder, times(6)).locate(any());
    }

    /** 특정 주소만 계속 실패해도 뒤의 공고가 다음 실행에서 조회되어야 합니다. */
    @Test
    void complexesThatKeepFailingDoNotBlockTheOthersForever() {
        missing(8);
        when(geocoder.locate(any())).thenAnswer(call -> {
            String address = call.<Query>getArgument(0).address();
            return "주소 8".equals(address) ? UNRESOLVED : Unavailable.LOOKUP_FAILED;
        });

        for (int run = 0; run < 3; run++) {
            service.fillMissing();
        }

        verify(geocoder).locate(new Query("서울특별시", "주소 8", "단지"));
        // 실패한 단지도 포기하지 않고, 먼저 실패한 단지부터 다시 조회합니다.
        service.fillMissing();
        verify(geocoder, times(2)).locate(new Query("서울특별시", "주소 1", "단지"));
    }

    @Test
    void aTimeoutThatConsumesTheRunBudgetDoesNotBlockTheNextNotice() {
        missing(2);
        var slow = new Query("서울특별시", "주소 1", "단지");
        when(geocoder.locate(slow)).thenAnswer(call -> {
            when(clock.instant()).thenReturn(NOW.plusSeconds(60));
            return Unavailable.LOOKUP_FAILED;
        });

        service.fillMissing();
        when(clock.instant()).thenReturn(NOW);
        service.fillMissing();

        verify(geocoder).locate(new Query("서울특별시", "주소 2", "단지"));
        verify(geocoder, times(2)).locate(slow);
    }

    @Test
    void quotaExceededStopsCallsImmediately() {
        missing(5);
        when(geocoder.locate(any())).thenReturn(Unavailable.QUOTA_EXCEEDED);

        service.fillMissing();

        verify(geocoder).locate(any());
    }

    @Test
    void noNewLookupStartsAfterTheTimeBudget() {
        missing(5);
        when(geocoder.locate(any())).thenAnswer(call -> {
            when(clock.instant()).thenReturn(NOW.plusSeconds(60));
            return UNRESOLVED;
        });

        service.fillMissing();

        verify(geocoder).locate(any());
    }

    @Test
    void sameAddressAndNameAreLookedUpOnceInARun() {
        when(complexes.findMissingCoordinates(any(), any(), any(), any()))
                .thenReturn(List.of(target(1, "같은 주소"), target(2, "같은 주소")));

        service.fillMissing();

        verify(geocoder).locate(new Query("서울특별시", "같은 주소", "단지"));
    }

    @Test
    void overlappingRunIsSkipped() {
        missing(1);
        when(geocoder.locate(any())).thenAnswer(call -> {
            service.fillMissing();
            return UNRESOLVED;
        });

        service.fillMissing();

        verify(complexes).findMissingCoordinates(any(), any(), any(), any());
    }

    @Test
    void failuresNeverReachTheCollectorAndTheNextRunStillWorks() {
        when(complexes.findMissingCoordinates(any(), any(), any(), any()))
                .thenThrow(new TransientDataAccessResourceException("DB"))
                .thenReturn(List.of(target(1, "주소 1"), target(2, "주소 2")));
        doThrow(new TransientDataAccessResourceException("DB")).when(transaction).executeWithoutResult(any());

        assertThatCode(service::fillMissing).doesNotThrowAnyException();
        assertThatCode(service::fillMissing).doesNotThrowAnyException();

        verify(transaction, times(2)).executeWithoutResult(any());
    }

    private void missing(int count) {
        when(complexes.findMissingCoordinates(any(), any(), any(), any()))
                .thenAnswer(call -> LongStream.rangeClosed(1, count).limit(call.<Limit>getArgument(3).max())
                        .mapToObj(id -> target(id, "주소 " + id)).toList());
    }

    private static MissingCoordinates target(long id, String address) {
        return new MissingCoordinates(id, id, "CHEONGYAKHOME", "SEOUL", "단지", address, null);
    }
}
