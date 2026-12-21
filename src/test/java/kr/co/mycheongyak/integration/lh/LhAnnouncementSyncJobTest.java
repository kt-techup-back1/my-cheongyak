package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.integration.lh.LhClient.NoticeKey;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
import kr.co.mycheongyak.integration.lh.LhClient.RegionCode;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link LhAnnouncementSyncJob}의 정기 수집·비주거 필터·완전성 판정·중복 실행 방지를 검증합니다.
 */
class LhAnnouncementSyncJobTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void syncScheduledSkipsWhenDisabledAndRunsWhenEnabled() {
        LhClient client = mock(LhClient.class);
        LhMapper mapper = mock(LhMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        Instant fixedInstant = Instant.parse("2026-11-30T16:00:00Z"); // KST 2026-12-01 01:00
        Clock fixedClock = Clock.fixed(fixedInstant, ZoneOffset.UTC);
        LhAnnouncementSyncJob job = new LhAnnouncementSyncJob(client, mapper, importService, fixedClock);

        ReflectionTestUtils.setField(job, "syncEnabled", false);
        job.syncScheduled();
        job.syncFullScheduled();
        verifyNoInteractions(client, importService);

        when(client.fetchAnnouncements(isNull(), any(), isNull(), any(), any(), eq(1)))
            .thenReturn(new RawPage(1, true, 0, List.of()));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        ReflectionTestUtils.setField(job, "syncEnabled", true);
        ReflectionTestUtils.setField(job, "syncWindowDays", 60);
        ReflectionTestUtils.setField(job, "syncRegions", "서울, 경기");

        job.syncScheduled();
        job.syncFullScheduled();

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService, times(2)).apply(captor.capture());

        AnnouncementBatch recent = captor.getAllValues().get(0);
        assertEquals("LH", recent.source());
        assertEquals(fixedInstant, recent.observedAt());
        assertEquals("LH-최근60일", recent.scope().key());
        assertEquals(LocalDate.of(2026, 10, 2), recent.scope().from());
        assertEquals(LocalDate.of(2026, 12, 1), recent.scope().to());
        assertEquals(Set.of("서울", "경기"), recent.scope().regions());

        AnnouncementBatch full = captor.getAllValues().get(1);
        assertEquals("LH-전체", full.scope().key());
        assertNull(full.scope().from());
        assertNull(full.scope().to());
    }

    @Test
    void filtersNonResidentialAndMarksCompleteWhenAllSucceed() throws Exception {
        LhClient client = mock(LhClient.class);
        LhMapper mapper = mock(LhMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhAnnouncementSyncJob job = new LhAnnouncementSyncJob(client, mapper, importService);

        JsonNode residential = JSON.readTree("""
            {"PAN_ID":"20261201001","UPP_AIS_TP_CD":"06","AIS_TP_CD_NM":"행복주택",
             "SPL_INF_TP_CD":"063","CCR_CNNT_SYS_DS_CD":"03"}
            """);
        JsonNode land = JSON.readTree("""
            {"PAN_ID":"20261201002","UPP_AIS_TP_CD":"01","AIS_TP_CD_NM":"토지"}
            """);
        JsonNode daycare = JSON.readTree("""
            {"PAN_ID":"20261201003","UPP_AIS_TP_CD":"06","AIS_TP_CD_NM":"가정어린이집"}
            """);
        NoticeKey key = new NoticeKey("20261201001", "063", "03", "06", null);
        JsonNode detailBody = JSON.readTree("[{}]");
        JsonNode supplyBody = JSON.readTree("[{}]");
        Notice notice = new Notice(new SourceKey("20261201001", "SEOUL"), "행복주택", "SEOUL",
            LocalDate.of(2026, 12, 1), "https://example.test/1", "서울", "UNKNOWN",
            null, List.of(), List.of(), List.of());

        when(client.fetchAnnouncements(isNull(), eq(RegionCode.SEOUL), isNull(), any(), any(), eq(1)))
            .thenReturn(new RawPage(1, true, 3, List.of(residential, land, daycare)));
        when(mapper.toNoticeKey(residential)).thenReturn(key);
        when(client.fetchDetail(key)).thenReturn(new RawResponse(detailBody));
        when(client.fetchSupply(key)).thenReturn(new RawResponse(supplyBody));
        when(mapper.toNotice(residential, detailBody, supplyBody)).thenReturn(notice);
        when(importService.apply(any())).thenReturn(new SyncResult(1, 0, 0, 0, 0));

        Scope scope = new Scope("LH-서울", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.COMPLETE, captor.getValue().evidence().outcome());
        assertEquals(1, captor.getValue().announcements().size());
        assertEquals("20261201001", captor.getValue().announcements().getFirst().key().houseManageNo());
    }

    @Test
    void marksPartialWhenUpperTypeCodeIsUnreadable() throws Exception {
        LhClient client = mock(LhClient.class);
        LhMapper mapper = mock(LhMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhAnnouncementSyncJob job = new LhAnnouncementSyncJob(client, mapper, importService);

        JsonNode row = JSON.readTree("""
            {"PAN_ID":"20261201001","AIS_TP_CD":"07","AIS_TP_CD_NM":"국민임대",
             "SPL_INF_TP_CD":"063","CCR_CNNT_SYS_DS_CD":"03"}
            """);
        when(client.fetchAnnouncements(isNull(), eq(RegionCode.SEOUL), isNull(), any(), any(), eq(1)))
            .thenReturn(new RawPage(1, true, 1, List.of(row)));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        job.sync(new Scope("LH-유형불명", null, null, Set.of("서울")), List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.PARTIAL, captor.getValue().evidence().outcome());
        assertEquals(0, captor.getValue().announcements().size());
        verify(mapper, times(0)).toNoticeKey(any());
    }

    @Test
    void marksPartialWhenDetailFailsAndIsolatesFailure() throws Exception {
        LhClient client = mock(LhClient.class);
        LhMapper mapper = mock(LhMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhAnnouncementSyncJob job = new LhAnnouncementSyncJob(client, mapper, importService);

        JsonNode row = JSON.readTree("""
            {"PAN_ID":"20261201001","UPP_AIS_TP_CD":"06","AIS_TP_CD_NM":"국민임대"}
            """);
        NoticeKey key = new NoticeKey("20261201001", "062", "03", "06", null);
        Notice notice = new Notice(new SourceKey("20261201001", "SEOUL"), "국민임대", "SEOUL",
            LocalDate.of(2026, 12, 1), "https://example.test/1", null, "UNKNOWN",
            null, List.of(), List.of(), List.of());

        when(client.fetchAnnouncements(isNull(), eq(RegionCode.SEOUL), isNull(), isNull(), isNull(), eq(1)))
            .thenReturn(new RawPage(1, true, 1, List.of(row)));
        when(mapper.toNoticeKey(row)).thenReturn(key);
        when(client.fetchDetail(key)).thenReturn(new RawResponse(null));
        when(client.fetchSupply(key)).thenReturn(new RawResponse(JSON.readTree("[{}]")));
        when(mapper.toNotice(eq(row), isNull(), any())).thenReturn(notice);
        when(importService.apply(any())).thenReturn(new SyncResult(1, 0, 0, 0, 0));

        job.sync(new Scope("LH-부분실패", null, null, Set.of("서울")), List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.PARTIAL, captor.getValue().evidence().outcome());
        assertEquals(1, captor.getValue().announcements().size());
    }

    @Test
    void rejectsConcurrentSyncAndMarksFailedWhenPageFails() {
        LhClient client = mock(LhClient.class);
        LhMapper mapper = mock(LhMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhAnnouncementSyncJob job = new LhAnnouncementSyncJob(client, mapper, importService);

        Scope scope = new Scope("LH-실패", null, null, Set.of("서울"));
        when(client.fetchAnnouncements(isNull(), eq(RegionCode.SEOUL), isNull(), isNull(), isNull(), eq(1)))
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
    void manualRunPassesLhNewStage() {
        LhClient client = mock(LhClient.class);
        LhMapper mapper = mock(LhMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        LhAnnouncementSyncJob job = new LhAnnouncementSyncJob(client, mapper, importService);

        when(client.fetchAnnouncements(isNull(), eq(RegionCode.SEOUL), isNull(), isNull(), isNull(), eq(1)))
            .thenReturn(new RawPage(1, true, 0, List.of()));
        ManualImportRun run = new ManualImportRun(10L, UUID.randomUUID());
        RecordedSync expected = new RecordedSync(1L, Outcome.COMPLETE, new SyncResult(0, 0, 0, 0, 0));
        when(importService.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.LH_NEW), any())).thenReturn(expected);

        RecordedSync actual = job.syncWithEvidence(run, new Scope("manual", null, null, Set.of("서울")), List.of());

        assertEquals(expected, actual);
    }
}
