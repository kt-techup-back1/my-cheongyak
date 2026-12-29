package kr.co.mycheongyak.integration.lhpresubscription;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// TODO(강영훈, #296): 수집 실패 처리 분기 테스트를 보강합니다.
/**
 * {@link LhPresubscriptionSyncJob}의 정기 수집·지역 필터·완전성 판정·중복 실행 방지를 검증합니다.
 */
class LhPresubscriptionSyncJobTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void syncScheduledSkipsWhenDisabledAndRunsWhenEnabled() {
        LhPresubscriptionClient client = mock(LhPresubscriptionClient.class);
        LhPresubscriptionMapper mapper = mock(LhPresubscriptionMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        Instant fixedInstant = Instant.parse("2026-11-30T16:00:00Z"); // KST 2026-12-01 01:00
        Clock fixedClock = Clock.fixed(fixedInstant, ZoneOffset.UTC);
        LhPresubscriptionSyncJob job = new LhPresubscriptionSyncJob(client, mapper, importService, fixedClock);

        ReflectionTestUtils.setField(job, "syncEnabled", false);
        job.syncScheduled();
        job.syncFullScheduled();
        verifyNoInteractions(client, importService);

        when(client.fetchAnnouncements(any(), any(), eq(1)))
            .thenReturn(new RawPage(1, true, 0, List.of()));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        ReflectionTestUtils.setField(job, "syncEnabled", true);
        ReflectionTestUtils.setField(job, "syncWindowDays", 60);
        ReflectionTestUtils.setField(job, "fullSyncWindowDays", 365);
        ReflectionTestUtils.setField(job, "syncRegions", "서울, 경기");

        job.syncScheduled();
        job.syncFullScheduled();

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService, times(2)).apply(captor.capture());

        AnnouncementBatch recent = captor.getAllValues().get(0);
        assertEquals("LH_PRESUBSCRIPTION", recent.source());
        assertEquals("LH사전청약-최근60일", recent.scope().key());
        assertEquals(LocalDate.of(2026, 10, 2), recent.scope().from());
        assertEquals(LocalDate.of(2026, 12, 1), recent.scope().to());

        AnnouncementBatch full = captor.getAllValues().get(1);
        assertEquals("LH사전청약-전체", full.scope().key());
        assertEquals(LocalDate.of(2025, 12, 1), full.scope().from());
        assertEquals(LocalDate.of(2026, 12, 1), full.scope().to());
    }

    @Test
    void filtersOutOfScopeRegionAndMarksComplete() throws Exception {
        LhPresubscriptionClient client = mock(LhPresubscriptionClient.class);
        LhPresubscriptionMapper mapper = mock(LhPresubscriptionMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhPresubscriptionSyncJob job = new LhPresubscriptionSyncJob(client, mapper, importService);

        JsonNode seoulRow = JSON.readTree("{\"PAN_ID\":\"0000000051\"}");
        JsonNode busanRow = JSON.readTree("{\"PAN_ID\":\"0000000052\"}");
        JsonNode okBody = JSON.readTree("[{}]");
        Notice seoulNotice = new Notice(new SourceKey("0000000051", "SEOUL"), "서울 사전청약", "SEOUL",
            LocalDate.of(2026, 12, 1), "https://example.test/51", null, "UNKNOWN",
            null, List.of(), List.of(), List.of());
        Notice busanNotice = new Notice(new SourceKey("0000000052", "부산광역시"), "부산 사전청약", "부산광역시",
            LocalDate.of(2026, 12, 1), "https://example.test/52", null, "UNKNOWN",
            null, List.of(), List.of(), List.of());

        when(client.fetchAnnouncements(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1))
            .thenReturn(new RawPage(1, true, 2, List.of(seoulRow, busanRow)));
        when(client.fetchDetail(any())).thenReturn(new RawResponse(okBody));
        when(client.fetchSupply(any())).thenReturn(new RawResponse(okBody));
        when(mapper.toNotice(seoulRow, okBody, okBody)).thenReturn(seoulNotice);
        when(mapper.toNotice(busanRow, okBody, okBody)).thenReturn(busanNotice);
        when(importService.apply(any())).thenReturn(new SyncResult(1, 0, 0, 0, 0));

        Scope scope = new Scope("LH사전청약-서울", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.COMPLETE, captor.getValue().evidence().outcome());
        assertEquals(1, captor.getValue().announcements().size());
        assertEquals("0000000051", captor.getValue().announcements().getFirst().key().houseManageNo());
    }

    @Test
    void marksPartialWhenDetailFails() throws Exception {
        LhPresubscriptionClient client = mock(LhPresubscriptionClient.class);
        LhPresubscriptionMapper mapper = mock(LhPresubscriptionMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhPresubscriptionSyncJob job = new LhPresubscriptionSyncJob(client, mapper, importService);

        JsonNode row = JSON.readTree("{\"PAN_ID\":\"0000000051\"}");
        Notice notice = new Notice(new SourceKey("0000000051", "SEOUL"), "서울 사전청약", "SEOUL",
            LocalDate.of(2026, 12, 1), "https://example.test/51", null, "UNKNOWN",
            null, List.of(), List.of(), List.of());

        when(client.fetchAnnouncements(any(), any(), eq(1)))
            .thenReturn(new RawPage(1, true, 1, List.of(row)));
        when(client.fetchDetail("0000000051")).thenReturn(new RawResponse(null));
        when(client.fetchSupply("0000000051")).thenReturn(new RawResponse(JSON.readTree("[{}]")));
        when(mapper.toNotice(eq(row), isNull(), any())).thenReturn(notice);
        when(importService.apply(any())).thenReturn(new SyncResult(1, 0, 0, 0, 0));

        job.sync(new Scope("partial", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울")), List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.PARTIAL, captor.getValue().evidence().outcome());
    }

    @Test
    void rejectsConcurrentSyncAndMarksFailedWhenPageFails() {
        LhPresubscriptionClient client = mock(LhPresubscriptionClient.class);
        LhPresubscriptionMapper mapper = mock(LhPresubscriptionMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhPresubscriptionSyncJob job = new LhPresubscriptionSyncJob(client, mapper, importService);

        Scope scope = new Scope("failed", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
        when(client.fetchAnnouncements(any(), any(), eq(1)))
            .thenReturn(new RawPage(1, false, null, List.of()));
        when(importService.apply(any())).thenAnswer(invocation -> {
            assertThrows(IllegalStateException.class, () -> job.sync(scope, List.of()));
            return new SyncResult(0, 0, 0, 0, 0);
        });

        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.FAILED, captor.getValue().evidence().outcome());
    }

    @Test
    void manualRunPassesPresubscriptionStageAndRecordsQueriedPeriod() {
        LhPresubscriptionClient client = mock(LhPresubscriptionClient.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-30T16:00:00Z"), ZoneOffset.UTC); // KST 2026-12-01
        LhPresubscriptionSyncJob job = new LhPresubscriptionSyncJob(
            client, mock(LhPresubscriptionMapper.class), importService, fixedClock);
        ReflectionTestUtils.setField(job, "fullSyncWindowDays", 365);
        LocalDate from = LocalDate.of(2025, 12, 1);
        LocalDate to = LocalDate.of(2026, 12, 1);
        when(client.fetchAnnouncements(from, to, 1)).thenReturn(new RawPage(1, true, 0, List.of()));
        ManualImportRun run = new ManualImportRun(10L, UUID.randomUUID());
        RecordedSync expected = new RecordedSync(1L, Outcome.COMPLETE, new SyncResult(0, 0, 0, 0, 0));
        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        when(importService.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.LH_PRESUBSCRIPTION), captor.capture()))
            .thenReturn(expected);

        RecordedSync actual = job.syncWithEvidence(run, new Scope("manual", null, null, Set.of("서울")), List.of());

        // 기간 없이 요청해도 실제로 조회한 기간을 남겨야, 조회하지 않은 옛 공고를 누락 처리하지 않습니다.
        assertEquals(expected, actual);
        assertEquals(new Scope("manual", from, to, Set.of("서울")), captor.getValue().scope());
    }
}
