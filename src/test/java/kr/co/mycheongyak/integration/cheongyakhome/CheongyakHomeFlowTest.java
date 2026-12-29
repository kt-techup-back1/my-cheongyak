package kr.co.mycheongyak.integration.cheongyakhome;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.ComplexGeocodingService;
import kr.co.mycheongyak.housing.application.ManualImportRun;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 청약홈 API 호출 → 데이터 변환 → 수집 결과 기록을 DB 없이 확인합니다. 외부 API는 로컬 HTTP 대역이나 Mock을 씁니다. */
@ExtendWith(OutputCaptureExtension.class)
class CheongyakHomeFlowTest {
    private static final String DETAIL_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail";
    private static final int EMPTY_PORT = 0; // 비어있는 포트 아무거나
    private static final String MODEL_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancMdl";

    /** 정기 수집은 저장을 마친 뒤 좌표 변환을 한 번 부르고, 수집이 꺼져 있으면 부르지 않습니다(#256). */
    @Test
    void scheduledSyncsFillMissingCoordinatesOnceAfterSaving() {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        ComplexGeocodingService geocoding = mock(ComplexGeocodingService.class);
        when(client.fetchAnnouncements(any(), any(), any(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, new CheongyakHomeMapper(), importService,
                Clock.systemUTC(), geocoding);
        ReflectionTestUtils.setField(job, "syncWindowDays", 60);
        ReflectionTestUtils.setField(job, "syncRegions", "서울,경기");

        ReflectionTestUtils.setField(job, "syncEnabled", false);
        job.syncScheduled();
        job.syncFullScheduled();
        verifyNoInteractions(importService, geocoding);

        ReflectionTestUtils.setField(job, "syncEnabled", true);
        for (Runnable scheduled : List.<Runnable>of(job::syncScheduled, job::syncFullScheduled)) {
            clearInvocations(importService, geocoding);
            scheduled.run();

            InOrder order = inOrder(importService, geocoding);
            order.verify(importService).apply(any());
            order.verify(geocoding).fillMissing();
            order.verifyNoMoreInteractions();
        }
    }

    /** "검색 결과 0건"은 성공, 서버 오류·타임아웃·깨진 JSON은 실패로 구분하는지 확인합니다. 장애를 "공고 없음"으로 오해하지 않아야 합니다. */
    @Test
    void usesFilteredCountAndDistinguishesFailureFromAnEmptyPage() throws IOException {
        // Given: 내 PC에 띄운 가짜 청약홈 서버가 빈 결과, 500, 늦은 응답, 깨진 JSON을 차례로 돌려줍니다.
        List<String> detailQueries = new CopyOnWriteArrayList<>();
        List<String> modelQueries = new CopyOnWriteArrayList<>();
        AtomicReference<String> mode = new AtomicReference<>("EMPTY_OK");

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", EMPTY_PORT), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String decodedQuery = decodeQuery(exchange);

            if (DETAIL_PATH.equals(path)) {
                detailQueries.add(decodedQuery);
            } else if (MODEL_PATH.equals(path)) {
                modelQueries.add(decodedQuery);
            } else {
                writeResponse(exchange, 404, "{\"message\":\"not found\"}");
                return;
            }

            switch (mode.get()) {
                case "SERVER_ERROR" -> writeResponse(exchange, 500, "{\"message\":\"internal error\"}");
                case "TIMEOUT" -> {
                    try {
                        Thread.sleep(400);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    writeResponse(exchange, 200, "{\"currentCount\":0,\"matchCount\":0,\"totalCount\":42,\"data\":[]}");
                }
                case "BROKEN_JSON" -> writeResponse(exchange, 200, "{broken-json");
                default -> writeResponse(
                        exchange, 200, "{\"currentCount\":0,\"matchCount\":0,\"totalCount\":42,\"data\":[]}");
            }
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            CheongyakHomeClient client = new CheongyakHomeClient(baseUrl, "fake-key", Duration.ofMillis(150), 1);

            // When: 공고 목록과 주택형(2026000560)을 조회합니다.
            CheongyakHomeClient.RawPage emptyNotice = client.fetchAnnouncements(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "서울", 1);
            CheongyakHomeClient.RawPage emptyModels = client.fetchModels("2026000560", "2026000560", 1);

            mode.set("SERVER_ERROR");
            CheongyakHomeClient.RawPage serverError = client.fetchAnnouncements(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "서울", 1);

            mode.set("TIMEOUT");
            CheongyakHomeClient.RawPage timedOut = client.fetchAnnouncements(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "서울", 1);

            mode.set("BROKEN_JSON");
            CheongyakHomeClient.RawPage brokenJson = client.fetchModels("2026000560", "2026000560", 1);

            // Then:
            // - 빈 결과는 성공(matchCount 0, 빈 목록)
            // - 500·타임아웃·깨진 JSON은 실패(빈 성공으로 바뀌지 않음)
            // - 요청 쿼리에 조회 기간·지역, 주택형 조회에는 공고 식별 번호 두 개가 들어감
            assertTrue(emptyNotice.succeeded());
            assertEquals(0, emptyNotice.matchCount());
            assertTrue(emptyNotice.rows().isEmpty());

            assertTrue(emptyModels.succeeded());
            assertEquals(0, emptyModels.matchCount());
            assertTrue(emptyModels.rows().isEmpty());

            assertFalse(serverError.succeeded());
            assertFalse(timedOut.succeeded());
            assertFalse(brokenJson.succeeded());

            assertFalse(detailQueries.isEmpty());
            String noticeQuery = detailQueries.get(0);
            assertTrue(noticeQuery.contains("serviceKey=fake-key"));
            assertTrue(noticeQuery.contains("cond[RCRIT_PBLANC_DE::GTE]=2026-11-01"));
            assertTrue(noticeQuery.contains("cond[RCRIT_PBLANC_DE::LTE]=2026-11-30"));
            assertTrue(noticeQuery.contains("cond[SUBSCRPT_AREA_CODE_NM::EQ]=서울"));

            assertFalse(modelQueries.isEmpty());
            String modelQuery = modelQueries.get(0);
            assertTrue(modelQuery.contains("serviceKey=fake-key"));
            assertTrue(modelQuery.contains("cond[HOUSE_MANAGE_NO::EQ]=2026000560"));
            assertTrue(modelQuery.contains("cond[PBLANC_NO::EQ]=2026000560"));
        } finally {
            server.stop(0);
        }
    }

    private static String decodeQuery(HttpExchange exchange) {
        String rawQuery = exchange.getRequestURI().getRawQuery();
        return URLDecoder.decode(rawQuery == null ? "" : rawQuery, StandardCharsets.UTF_8);
    }

    private static void writeResponse(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /** 공고번호의 앞자리 0과 주소 원문을 그대로 두고, "0세대"와 "값 없음"을 구분해 변환하는지 확인합니다. */
    @Test
    void preservesSourceIdentityAndDistinguishesZeroFromUnknownQuantity() {
        // Given: 앞자리 0이 있는 공고번호, 0세대와 빈 값, 주택 구분 코드 01·03·모름, 종료일이 시작일보다 앞선 일정이 있는 응답입니다.
        ObjectMapper mapper = new ObjectMapper();
        String baseNoticeJson = """
                {
                  "HOUSE_MANAGE_NO": "0026000560",
                  "PBLANC_NO": "0026000560",
                  "HOUSE_NM": "문래 테스트 아파트",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "PBLANC_URL": "https://www.applyhome.co.kr/ai/aia/selectAPTLttotPblancDetail.do",
                  "HSSPLY_ADRES": "서울특별시 영등포구 문래동3가 12-3",
                  "HOUSE_DTL_SECD": "%s",
                  "RCEPT_BGNDE": "2026-11-25",
                  "RCEPT_ENDDE": "2026-11-20",
                  "PRZWNER_PRESNATN_DE": "2026-12-01"
                }
                """;
        JsonNode privateJson = mapper.readTree(baseNoticeJson.formatted("01"));
        JsonNode nationalJson = mapper.readTree(baseNoticeJson.formatted("03"));
        JsonNode unknownJson = mapper.readTree(baseNoticeJson.formatted("99"));

        JsonNode modelJson = mapper.readTree("""
                {
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9900A",
                  "SUPLY_AR": "110.1234",
                  "LTTOT_TOP_AMOUNT": "120000",
                  "SPSPLY_HSHLDCO": 10,
                  "SUPLY_HSHLDCO": 0,
                  "LFE_FRST_HSHLDCO": null
                }
                """);

        CheongyakHomeMapper cheongyakHomeMapper = new CheongyakHomeMapper();

        // When: 공고 응답을 내부 공고 데이터로 변환합니다.
        Notice privateNotice = cheongyakHomeMapper.toNotice(privateJson, List.of(modelJson));
        Notice nationalNotice = cheongyakHomeMapper.toNotice(nationalJson, List.of(modelJson));
        Notice unknownNotice = cheongyakHomeMapper.toNotice(unknownJson, List.of(modelJson));

        // Then:
        // - 공고번호의 앞자리 0과 주소 원문이 그대로
        // - 0은 0, 빈 값은 null
        // - 01은 PRIVATE, 03은 NATIONAL, 그 밖은 UNKNOWN
        // - 날짜가 뒤바뀐 일정은 빼고 사유를 missingFields에 남김
        assertEquals("0026000560", privateNotice.key().houseManageNo());
        assertEquals("0026000560", privateNotice.key().noticeNo());
        assertEquals("SEOUL", privateNotice.region());
        assertEquals("서울특별시 영등포구 문래동3가 12-3", privateNotice.sourceAddress());
        assertNull(privateNotice.housingAreaCodes());

        JsonNode gyeonggiJson = mapper.readTree(baseNoticeJson.formatted("01")
                .replace("\"SUBSCRPT_AREA_CODE_NM\": \"서울\"", "\"SUBSCRPT_AREA_CODE_NM\": \"경기\""));
        assertEquals("GYEONGGI", cheongyakHomeMapper.toNotice(gyeonggiJson, List.of(modelJson)).region());

        assertEquals(1, privateNotice.models().size());
        Model model = privateNotice.models().get(0);
        assertEquals("01", model.modelNo());
        assertEquals(0, model.sourceSupplyCounts().get("SUPLY_HSHLDCO"));
        assertTrue(model.sourceSupplyCounts().containsKey("LFE_FRST_HSHLDCO"));
        assertNull(model.sourceSupplyCounts().get("LFE_FRST_HSHLDCO"));

        assertEquals("PRIVATE", privateNotice.housingClassification());
        assertEquals("NATIONAL", nationalNotice.housingClassification());
        assertEquals("UNKNOWN", unknownNotice.housingClassification());

        assertTrue(privateNotice.schedules().stream().noneMatch(slot -> "RECEIPT".equals(slot.type())));
        assertTrue(privateNotice.missingFields().stream().anyMatch(mf -> mf.field().contains("RCEPT")));
    }

    /** 빠짐·중복·범위 밖 데이터가 있는 수집을 "전체 완료"로 기록하지 않는지 확인합니다. 잘못 완료 처리하면 멀쩡한 공고가 누락됩니다. */
    @Test
    void marksOnlyCompleteInScopeCollectionAsComplete() {
        // Given: 정상 수집 하나와, 한 가지만 어긋난 실패 수집(중복, 범위 밖, 건수 불일치, 주택형 실패)을 Mock으로 준비합니다.
        ObjectMapper json = new ObjectMapper();
        Scope scope = new Scope("seoul-2026-11", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("SEOUL"));
        JsonNode row1 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","RCRIT_PBLANC_DE":"2026-11-13"}
                """);
        JsonNode row2 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000561","PBLANC_NO":"2026000561","RCRIT_PBLANC_DE":"2026-11-15"}
                """);
        JsonNode outOfScopeRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000562","PBLANC_NO":"2026000562","RCRIT_PBLANC_DE":"2026-12-05"}
                """);

        Notice notice1 = new Notice(new SourceKey("2026000560", "2026000560"), "문래 1", "SEOUL",
                LocalDate.of(2026, 11, 13), "https://example.com/1", "서울 영등포구", "PRIVATE",
                null, List.of(), List.of(), List.of());
        Notice notice2 = new Notice(new SourceKey("2026000561", "2026000561"), "문래 2", "SEOUL",
                LocalDate.of(2026, 11, 15), "https://example.com/2", "서울 영등포구", "PRIVATE",
                null, List.of(), List.of(), List.of());
        Notice outOfScopeNotice = new Notice(new SourceKey("2026000562", "2026000562"), "범위 밖", "SEOUL",
                LocalDate.of(2026, 12, 5), "https://example.com/3", "서울 영등포구", "PRIVATE",
                null, List.of(), List.of(), List.of());

        // When: 같은 조회 범위로 수집을 실행합니다.
        // Then: 정상만 COMPLETE이고 나머지는 COMPLETE가 아닙니다.

        // 1) 정상: matchCount=2, 고유 공고 2건, 주택형 페이지 모두 성공
        AnnouncementBatch completeBatch = runSyncScenario(scope,
                List.of(new CheongyakHomeClient.RawPage(1, true, 2, List.of(row1)),
                        new CheongyakHomeClient.RawPage(2, true, 2, List.of(row2))),
                true, row1, notice1, row2, notice2, outOfScopeRow, outOfScopeNotice);
        assertEquals(Outcome.COMPLETE, completeBatch.evidence().outcome());
        assertEquals(2, completeBatch.evidence().expectedRows());
        assertEquals(2, completeBatch.evidence().receivedRows());
        assertEquals(2, completeBatch.evidence().distinctKeys());

        // 2) 실패 - 페이지 간 중복 키
        AnnouncementBatch duplicateBatch = runSyncScenario(scope,
                List.of(new CheongyakHomeClient.RawPage(1, true, 2, List.of(row1)),
                        new CheongyakHomeClient.RawPage(2, true, 2, List.of(row1))),
                true, row1, notice1, row2, notice2, outOfScopeRow, outOfScopeNotice);
        assertNotEquals(Outcome.COMPLETE, duplicateBatch.evidence().outcome());

        // 3) 실패 - 범위 밖 행 포함
        AnnouncementBatch outOfScopeBatch = runSyncScenario(scope,
                List.of(new CheongyakHomeClient.RawPage(1, true, 2, List.of(row1)),
                        new CheongyakHomeClient.RawPage(2, true, 2, List.of(outOfScopeRow))),
                true, row1, notice1, row2, notice2, outOfScopeRow, outOfScopeNotice);
        assertNotEquals(Outcome.COMPLETE, outOfScopeBatch.evidence().outcome());

        // 4) 실패 - 페이지마다 다른 matchCount
        AnnouncementBatch driftedCountBatch = runSyncScenario(scope,
                List.of(new CheongyakHomeClient.RawPage(1, true, 2, List.of(row1)),
                        new CheongyakHomeClient.RawPage(2, true, 3, List.of(row2))),
                true, row1, notice1, row2, notice2, outOfScopeRow, outOfScopeNotice);
        assertNotEquals(Outcome.COMPLETE, driftedCountBatch.evidence().outcome());

        // 5) 실패 - 주택형 페이지 succeeded=false
        AnnouncementBatch failedModelBatch = runSyncScenario(scope,
                List.of(new CheongyakHomeClient.RawPage(1, true, 2, List.of(row1)),
                        new CheongyakHomeClient.RawPage(2, true, 2, List.of(row2))),
                false, row1, notice1, row2, notice2, outOfScopeRow, outOfScopeNotice);
        assertNotEquals(Outcome.COMPLETE, failedModelBatch.evidence().outcome());
    }

    private AnnouncementBatch runSyncScenario(Scope scope, List<CheongyakHomeClient.RawPage> noticePages,
                                              boolean modelSucceeded, JsonNode row1, Notice notice1,
                                              JsonNode row2, Notice notice2, JsonNode outRow, Notice outNotice) {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);

        for (int i = 0; i < noticePages.size(); i++) {
            int pageNo = i + 1;
            when(client.fetchAnnouncements(eq(scope.from()), eq(scope.to()), anyString(), eq(pageNo)))
                    .thenReturn(noticePages.get(i));
        }
        when(client.fetchModels(anyString(), anyString(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, modelSucceeded, 0, List.of()));

        when(mapper.toNotice(eq(row1), anyList())).thenReturn(notice1);
        when(mapper.toNotice(eq(row2), anyList())).thenReturn(notice2);
        when(mapper.toNotice(eq(outRow), anyList())).thenReturn(outNotice);
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        return captor.getValue();
    }

    /** 수동 수집이 실패해도 결과 근거(FAILED)를 호출자에게 돌려주는지 확인합니다. */
    @Test
    void manualSyncReturnsEvidenceForFailedLegacySourceBatch() {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        when(client.fetchAnnouncements(isNull(), isNull(), eq("SEOUL"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, false, 0, List.of()));
        var evidence = new AnnouncementImportService.RecordedSync(42L, Outcome.FAILED, new SyncResult(0, 0, 0, 0, 0));
        when(importService.applyWithEvidence(any())).thenReturn(evidence);
        var job = new AnnouncementSyncJob(client, mock(CheongyakHomeMapper.class), importService);

        assertEquals(evidence, job.syncWithEvidence(new Scope("manual", null, null, Set.of("SEOUL")), List.of()));
        var captured = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).applyWithEvidence(captured.capture());
        assertEquals("CHEONGYAKHOME", captured.getValue().source());
        assertEquals(Outcome.FAILED, captured.getValue().evidence().outcome());
    }

    /** 관리자 수동 수집이 실행 정보·단계·원천 이름을 저장 서비스에 그대로 넘기는지 확인합니다. */
    @Test
    void runOwnedManualSyncPassesMainStageAndOriginalSourceToImporter() {
        var client = mock(CheongyakHomeClient.class);
        var importer = mock(AnnouncementImportService.class);
        when(client.fetchAnnouncements(isNull(), isNull(), eq("SEOUL"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        var run = new kr.co.mycheongyak.housing.application.ManualImportRun(42, java.util.UUID.randomUUID());
        var stage = kr.co.mycheongyak.housing.application.ManualImportRun.Stage.APPLYHOME_MAIN;
        var evidence = new AnnouncementImportService.RecordedSync(43L, Outcome.COMPLETE, new SyncResult(0, 0, 0, 0, 0));
        when(importer.applyWithEvidence(eq(run), eq(stage), any())).thenReturn(evidence);
        var job = new AnnouncementSyncJob(client, mock(CheongyakHomeMapper.class), importer);

        assertEquals(evidence, job.syncWithEvidence(run, new Scope("manual-owned", null, null, Set.of("SEOUL")), List.of()));
        var captured = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importer).applyWithEvidence(eq(run), eq(stage), captured.capture());
        assertEquals("CHEONGYAKHOME", captured.getValue().source());
    }

    /** 잔여세대 단계는 HOUSE_SECD를 세부 구분으로 매핑하고 서울·경기 밖 행은 완전성을 깨지 않고 거릅니다. */
    @Test
    void remainingStageMapsHouseSecdAndFiltersOutOfRegionRows() throws Exception {
        var client = mock(CheongyakHomeClient.class);
        var importer = mock(AnnouncementImportService.class);
        var json = new ObjectMapper();
        var seoulRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026910314","PBLANC_NO":"2026910314","HOUSE_SECD":"04",
                 "HOUSE_NM":"천왕역 모아엘가","SUBSCRPT_AREA_CODE_NM":"서울","RCRIT_PBLANC_DE":"2026-12-10",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail",
                 "SUBSCRPT_RCEPT_BGNDE":"2026-12-15","SUBSCRPT_RCEPT_ENDDE":"2026-12-15"}""");
        var busanRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026910999","PBLANC_NO":"2026910999","HOUSE_SECD":"06",
                 "HOUSE_NM":"부산 공고","SUBSCRPT_AREA_CODE_NM":"부산","RCRIT_PBLANC_DE":"2026-12-10",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail",
                 "SUBSCRPT_RCEPT_BGNDE":"2026-12-15","SUBSCRPT_RCEPT_ENDDE":"2026-12-15"}""");
        var gyeonggiRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026930049","PBLANC_NO":"2026930049","HOUSE_SECD":"06",
                 "HOUSE_NM":"불법행위 재공급","SUBSCRPT_AREA_CODE_NM":"경기","RCRIT_PBLANC_DE":"2026-12-02",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail",
                 "SUBSCRPT_RCEPT_BGNDE":"2026-12-07","SUBSCRPT_RCEPT_ENDDE":"2026-12-07"}""");
        var modelRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026910314","PBLANC_NO":"2026910314","MODEL_NO":"01",
                 "HOUSE_TY":"084.9900A","LTTOT_TOP_AMOUNT":"100000","SUPLY_HSHLDCO":10}""");
        var modelRow2 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026930049","PBLANC_NO":"2026930049","MODEL_NO":"01",
                 "HOUSE_TY":"059.9900A","LTTOT_TOP_AMOUNT":"50000","SUPLY_HSHLDCO":3}""");
        when(client.fetchRemainingAnnouncements(isNull(), isNull(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 3, List.of(seoulRow, busanRow, gyeonggiRow)));
        when(client.fetchRemainingModels(eq("2026910314"), eq("2026910314"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(modelRow)));
        when(client.fetchRemainingModels(eq("2026930049"), eq("2026930049"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(modelRow2)));
        var run = new ManualImportRun(50, java.util.UUID.randomUUID());
        var stage = ManualImportRun.Stage.APPLYHOME_REMAINING;
        var evidence = new AnnouncementImportService.RecordedSync(51L, Outcome.COMPLETE, new SyncResult(2, 0, 0, 0, 0));
        when(importer.applyWithEvidence(eq(run), eq(stage), any())).thenReturn(evidence);
        var job = new AnnouncementSyncJob(client, new CheongyakHomeMapper(), importer);

        assertEquals(evidence, job.syncWithEvidence(run, stage,
                new Scope("manual-remaining", null, null, Set.of("서울", "경기")), List.of()));

        var captured = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importer).applyWithEvidence(eq(run), eq(stage), captured.capture());
        var batch = captured.getValue();
        assertEquals("CHEONGYAKHOME_REMAINING", batch.source());
        assertEquals(Outcome.COMPLETE, batch.evidence().outcome());
        assertEquals(2, batch.announcements().size());
        assertEquals(RecruitmentType.REMAINING, batch.announcements().get(0).recruitment().recruitmentType());
        assertEquals(RemainingSupplyKind.POST_UNRANKED,
                batch.announcements().get(0).recruitment().remainingSupplyKind());
        assertEquals(RemainingSupplyKind.ILLEGAL_RESUPPLY,
                batch.announcements().get(1).recruitment().remainingSupplyKind());
    }

    /** 임의공급 단계는 YYYYMMDD 공고일을 해석하고 OPTIONAL_SUPPLY로 기록합니다. */
    @Test
    void optionalStageParsesBasicDateAndMarksOptionalSupply() throws Exception {
        var client = mock(CheongyakHomeClient.class);
        var importer = mock(AnnouncementImportService.class);
        var json = new ObjectMapper();
        var row = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026940275","PBLANC_NO":"2026940275","HOUSE_SECD":"11",
                 "HOUSE_NM":"고촌센트럴자이","SUBSCRPT_AREA_CODE_NM":"경기","RCRIT_PBLANC_DE":"20261221",
                 "PBLANC_URL":"https://www.applyhome.co.kr/detail",
                 "SUBSCRPT_RCEPT_BGNDE":"20261223","SUBSCRPT_RCEPT_ENDDE":"20261223"}""");
        var modelRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026940275","PBLANC_NO":"2026940275","MODEL_NO":"01",
                 "HOUSE_TY":"084.9900A","LTTOT_TOP_AMOUNT":"100000","SUPLY_HSHLDCO":5}""");
        when(client.fetchOptionalAnnouncements(isNull(), isNull(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(row)));
        when(client.fetchOptionalModels(eq("2026940275"), eq("2026940275"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(modelRow)));
        var run = new ManualImportRun(60, java.util.UUID.randomUUID());
        var stage = ManualImportRun.Stage.APPLYHOME_OPTIONAL;
        var evidence = new AnnouncementImportService.RecordedSync(61L, Outcome.COMPLETE, new SyncResult(1, 0, 0, 0, 0));
        when(importer.applyWithEvidence(eq(run), eq(stage), any())).thenReturn(evidence);
        var job = new AnnouncementSyncJob(client, new CheongyakHomeMapper(), importer);

        assertEquals(evidence, job.syncWithEvidence(run, stage,
                new Scope("manual-optional", null, null, Set.of("경기")), List.of()));

        var captured = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importer).applyWithEvidence(eq(run), eq(stage), captured.capture());
        var batch = captured.getValue();
        assertEquals("CHEONGYAKHOME_OPTIONAL", batch.source());
        assertEquals(Outcome.COMPLETE, batch.evidence().outcome());
        assertEquals(1, batch.announcements().size());
        assertEquals(LocalDate.of(2026, 12, 21), batch.announcements().get(0).noticeDate());
        assertEquals(RemainingSupplyKind.OPTIONAL_SUPPLY,
                batch.announcements().get(0).recruitment().remainingSupplyKind());
    }

    @Test
    void optionalStageSkipsIncheonBeforeModelLookupAndKeepsCompleteEvidence() throws Exception {
        var client = mock(CheongyakHomeClient.class);
        var importer = mock(AnnouncementImportService.class);
        var json = new ObjectMapper();
        var fixtures = java.nio.file.Path.of("fixtures");
        var seoul = json.readTree(fixtures.resolve("cheongyakhome-optional-2026940273-sample.json")
                .toFile()).get("optionalSupply");
        var gyeonggi = json.readTree(fixtures.resolve("cheongyakhome-remaining-optional-sample.json")
                .toFile()).get("optionalSupply");
        var incheon = json.readTree(fixtures.resolve("cheongyakhome-optional-2026940007-sample.json")
                .toFile()).get("optionalSupply");
        var rows = List.of(seoul.get("announcement"), incheon.get("announcement"), gyeonggi.get("announcement"));
        when(client.fetchOptionalAnnouncements(null, null, 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 3, rows));
        for (var sample : List.of(seoul, gyeonggi)) {
            var row = sample.get("announcement");
            var models = new java.util.ArrayList<JsonNode>();
            sample.get("models").forEach(models::add);
            when(client.fetchOptionalModels(row.get("HOUSE_MANAGE_NO").asString(), row.get("PBLANC_NO").asString(), 1))
                    .thenReturn(new CheongyakHomeClient.RawPage(1, true, models.size(), models));
        }

        var run = new ManualImportRun(62, java.util.UUID.randomUUID());
        var stage = ManualImportRun.Stage.APPLYHOME_OPTIONAL;
        var job = new AnnouncementSyncJob(client, new CheongyakHomeMapper(), importer);
        job.syncWithEvidence(run, stage, new Scope("manual-optional", null, null, Set.of("서울", "경기")), List.of());

        verify(client).fetchOptionalModels("2026940273", "2026940273", 1);
        verify(client).fetchOptionalModels("2026940275", "2026940275", 1);
        verify(client, never()).fetchOptionalModels(eq("2026940007"), any(), anyInt());
        var captured = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importer).applyWithEvidence(eq(run), eq(stage), captured.capture());
        var batch = captured.getValue();
        assertEquals("CHEONGYAKHOME_OPTIONAL", batch.source());
        assertEquals(Outcome.COMPLETE, batch.evidence().outcome());
        assertEquals(3, batch.evidence().receivedRows());
        assertEquals(3, batch.evidence().distinctKeys());
        assertEquals(3, batch.evidence().expectedRows());
        assertEquals(List.of("2026940273", "2026940275"),
                batch.announcements().stream().map(notice -> notice.key().noticeNo()).sorted().toList());
    }

    /** 자동 수집을 끄면 외부를 호출하지 않고, 켜면 한국 날짜 기준 기간으로 수집하는지 확인합니다. */
    @Test
    void syncScheduledSkipsWhenDisabledAndRunsWhenEnabled() {
        // Given: 고정 Clock(UTC 2026-11-30 16:00 = 한국 2026-12-01 01:00)을 주입한 수집 작업.
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        java.time.Instant fixedInstant = java.time.Instant.parse("2026-11-30T16:00:00Z");
        java.time.Clock fixedClock = java.time.Clock.fixed(fixedInstant, java.time.ZoneOffset.UTC);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService, fixedClock);

        // When / Then: syncEnabled=false면 최근·전체 스케줄 모두 아무 호출도 하지 않음.
        ReflectionTestUtils.setField(job, "syncEnabled", false);
        job.syncScheduled();
        job.syncFullScheduled();
        verifyNoInteractions(client, importService);

        // Given: syncEnabled=true, 조회 창 30일, 대상 지역 "서울, 경기".
        when(client.fetchAnnouncements(any(), any(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        ReflectionTestUtils.setField(job, "syncEnabled", true);
        ReflectionTestUtils.setField(job, "syncWindowDays", 30);
        ReflectionTestUtils.setField(job, "syncRegions", "서울, 경기");

        // When: 최근 공고 스케줄과 전체 공고 스케줄을 각각 실행.
        job.syncScheduled();
        job.syncFullScheduled();

        // Then: 한국 날짜 기준 조회 창(2026-11-01~2026-12-01)과 전체 조회(from=null, to=null)로 apply 호출.
        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService, times(2)).apply(captor.capture());

        AnnouncementBatch recentBatch = captor.getAllValues().get(0);
        assertEquals(fixedInstant, recentBatch.observedAt());
        assertEquals("청약홈-최근30일", recentBatch.scope().key());
        assertEquals(LocalDate.of(2026, 11, 1), recentBatch.scope().from());
        assertEquals(LocalDate.of(2026, 12, 1), recentBatch.scope().to());
        assertEquals(Set.of("서울", "경기"), recentBatch.scope().regions());

        AnnouncementBatch fullBatch = captor.getAllValues().get(1);
        assertEquals("청약홈-전체", fullBatch.scope().key());
        assertNull(fullBatch.scope().from());
        assertNull(fullBatch.scope().to());
        assertEquals(Set.of("서울", "경기"), fullBatch.scope().regions());
    }

    /** 수집이 겹쳐 실행되는 것을 막고, 첫 페이지부터 실패하면 FAILED로 기록하는지 확인합니다. */
    @Test
    void rejectsConcurrentSyncAndMarksFailedWhenAnnouncementPageFails() {
        // Given: 첫 공고 페이지가 실패하고, apply 실행 중 같은 job.sync가 중복 호출되는 상황.
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        Scope scope = new Scope("SEOUL-2026-11", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        when(client.fetchAnnouncements(eq(scope.from()), eq(scope.to()), eq("서울"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, false, null, List.of()));
        when(importService.apply(any())).thenAnswer(invocation -> {
            assertThrows(IllegalStateException.class, () -> job.sync(scope, List.of()));
            return new SyncResult(0, 0, 0, 0, 0);
        });

        // When: sync 실행.
        job.sync(scope, List.of());

        // Then: 중복 실행은 예외로 막히고, 수신 행 0건 실패 배치는 FAILED로 기록.
        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.FAILED, captor.getValue().evidence().outcome());
    }

    /** 날짜·세대수 형식이 깨졌거나 빠졌으면 지어내지 않고 null과 사유(missingFields)로 남기는지 확인합니다. */
    @Test
    void handlesMalformedAndMissingFieldsInMapper() throws Exception {
        // Given: 시작일 누락·날짜 형식 오류 공고와 공백·형식 오류·키 누락 주택형 3건.
        ObjectMapper json = new ObjectMapper();
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();

        JsonNode announcement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000999",
                  "PBLANC_NO": "2026000999",
                  "HOUSE_NM": "예외 케이스 단지",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-01",
                  "RCEPT_BGNDE": "2026-11-10",
                  "RCEPT_ENDDE": "2026-11-12",
                  "SPSPLY_RCEPT_ENDDE": "2026-11-09",
                  "CNTRCT_CNCLS_BGNDE": "invalid-date",
                  "CNTRCT_CNCLS_ENDDE": "2026-11-30"
                }
                """);
        JsonNode validModel = json.readTree("""
                {
                  "MODEL_NO": "01",
                  "HOUSE_TY": " ",
                  "LTTOT_TOP_AMOUNT": " ",
                  "SPSPLY_HSHLDCO": "1,200",
                  "SUPLY_HSHLDCO": "N/A",
                  "MNYCH_HSHLDCO": " "
                }
                """);
        JsonNode malformedModel = json.readTree("""
                {
                  "MODEL_NO": "02",
                  "HOUSE_TY": "UNKNOWN-FORMAT",
                  "LTTOT_TOP_AMOUNT": "가격미정"
                }
                """);
        JsonNode missingValuesModel = json.readTree("""
                {
                  "LTTOT_TOP_AMOUNT": null
                }
                """);

        // When: 원천 공고와 주택형 3건을 Notice로 정규화.
        Notice notice = mapper.toNotice(announcement, List.of(validModel, malformedModel, missingValuesModel));

        // Then: 정상 일정만 남고, 공백·형식 오류·누락 필드는 모두 null 및 missingFields로 기록.
        assertEquals("UNKNOWN", notice.housingClassification());
        assertNull(notice.housingAreaCodes());
        assertEquals(1, notice.schedules().size());
        assertEquals("RECEIPT", notice.schedules().getFirst().key());
        assertTrue(notice.missingFields().stream().anyMatch(f -> "SPSPLY_RCEPT_BGNDE".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "CNTRCT_CNCLS_BGNDE".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[01].HOUSE_TY".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[01].LTTOT_TOP_AMOUNT".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[01].SUPLY_HSHLDCO".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[02].HOUSE_TY".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[02].LTTOT_TOP_AMOUNT".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[#2].MODEL_NO".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[#2].HOUSE_TY".equals(f.field())));
        assertTrue(notice.missingFields().stream().anyMatch(f -> "models[#2].LTTOT_TOP_AMOUNT".equals(f.field())));

        Model first = notice.models().get(0);
        assertNull(first.exclusiveAreaM2());
        assertNull(first.topPriceWon());
        assertEquals(1200, first.specialHouseholdTotal());
        assertFalse(first.sourceSupplyCounts().containsKey("SUPLY_HSHLDCO"));
        assertNull(first.sourceSupplyCounts().get("MNYCH_HSHLDCO"));
        assertTrue(first.sourceSupplyCounts().containsKey("MNYCH_HSHLDCO"));

        Model second = notice.models().get(1);
        assertNull(second.exclusiveAreaM2());
        assertNull(second.topPriceWon());

        Model third = notice.models().get(2);
        assertNull(third.name());
        assertNull(third.exclusiveAreaM2());
        assertNull(third.topPriceWon());
        assertNull(third.specialHouseholdTotal());
        assertTrue(third.sourceSupplyCounts().isEmpty());
    }

    /** 원천이 페이지를 끝없이 돌려줘도 100쪽에서 멈추고 "완료"로 기록하지 않는지 확인합니다. */
    @Test
    void stopsAtPageLimitAndDoesNotMarkCompleteWhenPagesNeverEnd() throws Exception {
        // Given: matchCount 없이 행이 끝없이 돌아오는 응답.
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        JsonNode row = new ObjectMapper().readTree("{\"HOUSE_MANAGE_NO\":\"A\",\"PBLANC_NO\":\"A\"}");
        Notice notice = new Notice(new SourceKey("A", "A"), "무한 페이지", "SEOUL",
                LocalDate.of(2026, 11, 13), "https://example.com/loop", "서울 영등포구", "PRIVATE",
                null, List.of(), List.of(), List.of());
        when(client.fetchAnnouncements(any(), any(), anyString(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, null, List.of(row)));
        when(client.fetchModels(anyString(), anyString(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(mapper.toNotice(any(), anyList())).thenReturn(notice);
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        // When: sync 실행.
        Scope scope = new Scope("loop", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        job.sync(scope, List.of());

        // Then: 최대 페이지 상한(100회)에서 멈추고 COMPLETE로 기록하지 않음.
        verify(client, times(100)).fetchAnnouncements(any(), any(), anyString(), anyInt());
        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertNotEquals(Outcome.COMPLETE, captor.getValue().evidence().outcome());
    }

    /** 서버 오류(500)는 3회까지 재시도하고, 인증 오류(401)는 재시도하지 않는지 확인합니다. */
    @Test
    void retriesServerErrorsButNotClientErrors() throws Exception {
        // Given: 상태 코드를 바꿀 수 있는 로컬 HTTP 대역과 최대 3회 시도 클라이언트.
        AtomicReference<Integer> status = new AtomicReference<>(401);
        AtomicReference<Integer> requestCount = new AtomicReference<>(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestCount.set(requestCount.get() + 1);
            writeResponse(exchange, status.get(), "{}");
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            CheongyakHomeClient client = new CheongyakHomeClient(baseUrl, "fake-key", Duration.ofSeconds(1), 3);

            // When / Then: 4xx(401)는 재시도하지 않고 1회만 호출 후 실패 반환.
            CheongyakHomeClient.RawPage unauthorized = client.fetchAnnouncements(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "서울", 1);
            assertFalse(unauthorized.succeeded());
            assertEquals(1, requestCount.get());

            // When / Then: 5xx(500)는 최대 시도 횟수(3회)만큼 재시도 후 실패 반환.
            requestCount.set(0);
            status.set(500);
            CheongyakHomeClient.RawPage serverError = client.fetchAnnouncements(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "서울", 1);
            assertFalse(serverError.succeeded());
            assertEquals(3, requestCount.get());
        } finally {
            server.stop(0);
        }
    }

    /** 인증키의 '+'가 공백으로 바뀌어 인증에 실패하지 않는지 확인합니다. */
    @Test
    void encodesPlusSignInServiceKey() throws Exception {
        // Given: raw 쿼리를 기록하는 로컬 HTTP 대역과 '+', '/', '='가 포함된 인증키.
        AtomicReference<String> rawQuery = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            rawQuery.set(exchange.getRequestURI().getRawQuery());
            writeResponse(exchange, 200, "{\"currentCount\":0,\"matchCount\":0,\"totalCount\":0,\"data\":[]}");
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            String keyWithPlus = "ab+c/d=e";
            CheongyakHomeClient client = new CheongyakHomeClient(baseUrl, keyWithPlus, Duration.ofSeconds(1), 1);

            // When: 공고 페이지 조회 호출.
            CheongyakHomeClient.RawPage page = client.fetchAnnouncements(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "서울", 1);

            // Then: '+'가 %2B로 인코딩되어 전송되고 디코딩 시 원문 키와 일치.
            assertTrue(page.succeeded());
            assertTrue(rawQuery.get().contains("serviceKey=ab%2Bc%2Fd%3De"));
            assertTrue(URLDecoder.decode(rawQuery.get(), StandardCharsets.UTF_8).contains("serviceKey=" + keyWithPlus));
        } finally {
            server.stop(0);
        }
    }

    /** 다른 공고의 주택형이 섞여 오면 제외하고, 그 수집을 "완료"로 보지 않는지 확인합니다. */
    @Test
    void excludesForeignModelsAndRejectsBlankNoticeKey() throws Exception {
        // Given: 공고 A 주택형 응답에 다른 공고(B)의 주택형 행이 섞여 있는 상황.
        ObjectMapper json = new ObjectMapper();
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        Scope scope = new Scope("SEOUL-2026-11", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        JsonNode noticeRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","RCRIT_PBLANC_DE":"2026-11-13"}
                """);
        JsonNode ownModel = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","MODEL_NO":"01"}
                """);
        JsonNode foreignModel = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000999","PBLANC_NO":"2026000999","MODEL_NO":"02"}
                """);
        Notice mapped = new Notice(new SourceKey("2026000560", "2026000560"), "공고A", "서울",
                LocalDate.of(2026, 11, 13), "https://example.com/a", "서울", "PRIVATE",
                null, List.of(), List.of(), List.of());

        when(client.fetchAnnouncements(scope.from(), scope.to(), "서울", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(noticeRow)));
        when(client.fetchModels("2026000560", "2026000560", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 2, List.of(ownModel, foreignModel)));
        when(mapper.toNotice(eq(noticeRow), anyList())).thenReturn(mapped);
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        // When: sync 실행.
        job.sync(scope, List.of());

        // Then: 타 공고 주택형은 제외되고 배치는 COMPLETE가 아님.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<JsonNode>> modelsCaptor = ArgumentCaptor.forClass(List.class);
        verify(mapper).toNotice(eq(noticeRow), modelsCaptor.capture());
        assertEquals(1, modelsCaptor.getValue().size());
        assertEquals("2026000560", modelsCaptor.getValue().getFirst().get("HOUSE_MANAGE_NO").asString());

        ArgumentCaptor<AnnouncementBatch> batchCaptor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(batchCaptor.capture());
        assertNotEquals(Outcome.COMPLETE, batchCaptor.getValue().evidence().outcome());

        // Given: 공고 키(HOUSE_MANAGE_NO)가 비어 있는 공고 행.
        CheongyakHomeClient client2 = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper2 = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService2 = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job2 = new AnnouncementSyncJob(client2, mapper2, importService2);
        JsonNode blankKeyRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"","PBLANC_NO":"2026000560","RCRIT_PBLANC_DE":"2026-11-13"}
                """);
        when(client2.fetchAnnouncements(scope.from(), scope.to(), "서울", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(blankKeyRow)));
        when(mapper2.toNotice(eq(blankKeyRow), anyList())).thenReturn(mapped);
        when(importService2.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        // When: sync 실행.
        job2.sync(scope, List.of());

        // Then: fetchModels를 호출하지 않고 배치는 COMPLETE가 아님.
        verify(client2, times(0)).fetchModels(any(), any(), anyInt());
        ArgumentCaptor<AnnouncementBatch> batchCaptor2 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService2).apply(batchCaptor2.capture());
        assertNotEquals(Outcome.COMPLETE, batchCaptor2.getValue().evidence().outcome());
    }

    /** 주택형이 덜 왔거나 중복됐거나 총 건수가 도중에 바뀌면 "완료"가 아닌지 확인합니다. */
    @Test
    void doesNotMarkCompleteWhenModelCountIsIncompleteOrDrifted() throws Exception {
        // Given: 공고 1건과 주택형 응답 시나리오(누락·중복·건수 변동).
        ObjectMapper json = new ObjectMapper();
        Scope scope = new Scope("SEOUL-2026-11", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        JsonNode noticeRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","RCRIT_PBLANC_DE":"2026-11-13"}
                """);
        JsonNode model1 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","MODEL_NO":"01"}
                """);
        JsonNode model2 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000560","PBLANC_NO":"2026000560","MODEL_NO":"02"}
                """);
        Notice mapped = new Notice(new SourceKey("2026000560", "2026000560"), "공고A", "서울",
                LocalDate.of(2026, 11, 13), "https://example.com/a", "서울", "PRIVATE",
                null, List.of(), List.of(), List.of());

        // When / Then: 기대 건수 미달(빈 페이지), MODEL_NO 중복, matchCount 변동 모두 COMPLETE 불가.
        // 1) matchCount=2인데 1페이지 1건, 2페이지 빈 페이지
        assertNotEquals(Outcome.COMPLETE, runModelPagesScenario(scope, noticeRow, mapped, List.of(
                new CheongyakHomeClient.RawPage(1, true, 2, List.of(model1)),
                new CheongyakHomeClient.RawPage(2, true, 2, List.of()))));

        // 2) matchCount=2인데 같은 MODEL_NO 중복
        assertNotEquals(Outcome.COMPLETE, runModelPagesScenario(scope, noticeRow, mapped, List.of(
                new CheongyakHomeClient.RawPage(1, true, 2, List.of(model1, model1)))));

        // 3) 페이지 사이에 matchCount 변동(2 -> 3)
        assertNotEquals(Outcome.COMPLETE, runModelPagesScenario(scope, noticeRow, mapped, List.of(
                new CheongyakHomeClient.RawPage(1, true, 2, List.of(model1)),
                new CheongyakHomeClient.RawPage(2, true, 3, List.of(model2)))));
    }

    private Outcome runModelPagesScenario(Scope scope, JsonNode noticeRow, Notice mapped,
                                          List<CheongyakHomeClient.RawPage> modelPages) {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        when(client.fetchAnnouncements(scope.from(), scope.to(), "서울", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(noticeRow)));
        for (int i = 0; i < modelPages.size(); i++) {
            when(client.fetchModels("2026000560", "2026000560", i + 1)).thenReturn(modelPages.get(i));
        }
        when(mapper.toNotice(eq(noticeRow), anyList())).thenReturn(mapped);
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        return captor.getValue().evidence().outcome();
    }

    /** 전체 합계가 맞아도 지역별 건수나 지역이 어긋나면 "완료"가 아닌지 확인합니다. */
    @Test
    void verifiesCountAndRegionPerRequestedRegion() throws Exception {
        // Given: 서울·경기 2개 지역 조회 범위와 경기 공고 2건.
        ObjectMapper json = new ObjectMapper();
        Scope scope = new Scope("SEOUL-GG", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
                Set.of("서울", "경기"));
        JsonNode ggRow1 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000601","PBLANC_NO":"2026000601","RCRIT_PBLANC_DE":"2026-11-13"}
                """);
        JsonNode ggRow2 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026000602","PBLANC_NO":"2026000602","RCRIT_PBLANC_DE":"2026-11-14"}
                """);
        Notice ggNotice1 = new Notice(new SourceKey("2026000601", "2026000601"), "경기1", "경기",
                LocalDate.of(2026, 11, 13), "https://example.com/1", "경기", "PRIVATE",
                null, List.of(), List.of(), List.of());
        Notice ggNotice2 = new Notice(new SourceKey("2026000602", "2026000602"), "경기2", "경기",
                LocalDate.of(2026, 11, 14), "https://example.com/2", "경기", "PRIVATE",
                null, List.of(), List.of(), List.of());

        // When / Then 1: 서울 기대 1건/수신 0건, 경기 기대 1건/수신 2건 -> 총합은 같지만 지역별 불일치라 COMPLETE 불가.
        CheongyakHomeClient client1 = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper1 = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService1 = mock(AnnouncementImportService.class);
        when(client1.fetchAnnouncements(scope.from(), scope.to(), "서울", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of()));
        when(client1.fetchAnnouncements(scope.from(), scope.to(), "경기", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(ggRow1, ggRow2)));
        when(client1.fetchModels(anyString(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(mapper1.toNotice(eq(ggRow1), anyList())).thenReturn(ggNotice1);
        when(mapper1.toNotice(eq(ggRow2), anyList())).thenReturn(ggNotice2);
        when(importService1.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        new AnnouncementSyncJob(client1, mapper1, importService1).sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor1 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService1).apply(captor1.capture());
        assertNotEquals(Outcome.COMPLETE, captor1.getValue().evidence().outcome());

        // When / Then 2: 서울 요청에서 지역이 "경기"인 행이 오면 범위 이탈로 COMPLETE 불가.
        CheongyakHomeClient client2 = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper2 = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService2 = mock(AnnouncementImportService.class);
        when(client2.fetchAnnouncements(scope.from(), scope.to(), "서울", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(ggRow1)));
        when(client2.fetchAnnouncements(scope.from(), scope.to(), "경기", 1))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(client2.fetchModels(anyString(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(mapper2.toNotice(eq(ggRow1), anyList())).thenReturn(ggNotice1);
        when(importService2.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        new AnnouncementSyncJob(client2, mapper2, importService2).sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor2 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService2).apply(captor2.capture());
        assertNotEquals(Outcome.COMPLETE, captor2.getValue().evidence().outcome());
    }

    /** 공고 하나의 변환이 실패해도 다음 공고는 저장하고, 수집은 "일부"로 기록하는지 확인합니다. */
    @Test
    void isolatesMappingFailureAndKeepsFollowingNotice() throws Exception {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        JsonNode badRow = new ObjectMapper().readTree(
                "{\"HOUSE_MANAGE_NO\":\"BAD\",\"PBLANC_NO\":\"BAD\",\"SUBSCRPT_AREA_CODE_NM\":\"서울\"}");
        JsonNode goodRow = new ObjectMapper().readTree(
                "{\"HOUSE_MANAGE_NO\":\"GOOD\",\"PBLANC_NO\":\"GOOD\",\"SUBSCRPT_AREA_CODE_NM\":\"서울\"}");
        Notice goodNotice = new Notice(new SourceKey("GOOD", "GOOD"), "정상", "SEOUL",
                LocalDate.of(2026, 11, 13), "https://example.com/good", "서울", "PRIVATE",
                null, List.of(), List.of(), List.of());

        when(client.fetchAnnouncements(any(), any(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 2, List.of(badRow, goodRow)));
        when(client.fetchModels(anyString(), anyString(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(mapper.toNotice(eq(badRow), anyList())).thenThrow(new IllegalArgumentException("bad quantity"));
        when(mapper.toNotice(eq(goodRow), anyList())).thenReturn(goodNotice);
        when(importService.apply(any())).thenReturn(new SyncResult(1, 0, 0, 0, 0));

        Scope scope = new Scope("map-fail", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.PARTIAL, captor.getValue().evidence().outcome());
        assertEquals(1, captor.getValue().announcements().size());
        assertEquals("GOOD", captor.getValue().announcements().getFirst().key().houseManageNo());
    }

    /** 변환에 실패한 공고의 식별자와 예외 종류만 로그에 남기고, 예외 메시지(원문 값)는 남기지 않는지 확인합니다(#418). */
    @Test
    void logsOnlyIdentifierAndExceptionTypeWhenMappingFails(CapturedOutput output) throws Exception {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = mock(CheongyakHomeMapper.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);
        JsonNode badRow = new ObjectMapper().readTree(
                "{\"HOUSE_MANAGE_NO\":\"BAD\",\"PBLANC_NO\":\"BAD\",\"SUBSCRPT_AREA_CODE_NM\":\"서울\"}");
        when(client.fetchAnnouncements(any(), any(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(badRow)));
        when(client.fetchModels(anyString(), anyString(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(mapper.toNotice(eq(badRow), anyList())).thenThrow(new IllegalArgumentException("bad quantity"));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        job.sync(new Scope("map-fail-log", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울")),
                List.of());

        assertTrue(output.getOut().contains("houseManageNo=BAD noticeNo=BAD exception=IllegalArgumentException"));
        assertFalse(output.getAll().contains("bad quantity"));
    }

    /** 공고번호 자리에 엉뚱한 구조가 와도 그 공고만 건너뛰는지 확인합니다. */
    @Test
    void isolatesObjectHouseManageNoAndKeepsFollowingNoticeWithRealMapper() throws Exception {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        ObjectMapper json = new ObjectMapper();
        JsonNode badRow = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": {},
                  "PBLANC_NO": "BAD",
                  "HOUSE_NM": "오류",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13"
                }
                """);
        JsonNode goodRow = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "GOOD",
                  "PBLANC_NO": "GOOD",
                  "HOUSE_NM": "정상",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "HOUSE_DTL_SECD": "01"
                }
                """);
        when(client.fetchAnnouncements(any(), any(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 2, List.of(badRow, goodRow)));
        when(client.fetchModels(anyString(), anyString(), anyInt()))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(importService.apply(any())).thenReturn(new SyncResult(1, 0, 0, 0, 0));

        Scope scope = new Scope("object-key", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.PARTIAL, captor.getValue().evidence().outcome());
        assertEquals(1, captor.getValue().announcements().size());
        assertEquals("GOOD", captor.getValue().announcements().getFirst().key().houseManageNo());
    }

    /** 세대수를 읽지 못하면 수집을 "일부"로 낮춰 기존 주택형이 삭제되지 않게 하는지 확인합니다. */
    @Test
    void marksPartialWhenQuantityMappingFailsWithRealMapper() throws Exception {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        ObjectMapper json = new ObjectMapper();
        JsonNode row = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "수량오류",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "HOUSE_DTL_SECD": "01"
                }
                """);
        JsonNode model = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9409A",
                  "LTTOT_TOP_AMOUNT": "100000",
                  "SUPLY_HSHLDCO": {}
                }
                """);
        when(client.fetchAnnouncements(any(), any(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(row)));
        when(client.fetchModels(eq("2026000560"), eq("2026000560"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(model)));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        Scope scope = new Scope("qty-fail", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), Set.of("서울"));
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.PARTIAL, captor.getValue().evidence().outcome());
        assertTrue(AnnouncementSyncJob.hasQuantityMappingFailure(captor.getValue().announcements().getFirst()));
    }

    /** 특별공급 총계만 안 맞는 경우는 수집 전체를 "일부"로 낮추지 않는지 확인합니다. */
    @Test
    void keepsBatchCompleteWhenOnlySpecialTotalMismatchesWithRealMapper() throws Exception {
        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);

        ObjectMapper json = new ObjectMapper();
        JsonNode row = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000999",
                  "PBLANC_NO": "2026000999",
                  "HOUSE_NM": "신혼희망타운",
                  "SUBSCRPT_AREA_CODE_NM": "경기",
                  "RCRIT_PBLANC_DE": "2026-03-01",
                  "HOUSE_DTL_SECD": "03"
                }
                """);
        JsonNode model = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000999",
                  "PBLANC_NO": "2026000999",
                  "MODEL_NO": "01",
                  "HOUSE_TY": "059A",
                  "LTTOT_TOP_AMOUNT": "30000",
                  "SUPLY_HSHLDCO": 0,
                  "SPSPLY_HSHLDCO": 120,
                  "LFE_FRST_HSHLDCO": 0,
                  "NWWDS_HSHLDCO": 0,
                  "MNYCH_HSHLDCO": 0,
                  "OLD_PARNTS_SUPORT_HSHLDCO": 0,
                  "INSTT_RECOMEND_HSHLDCO": 0,
                  "TRANSR_INSTT_ENFSN_HSHLDCO": 0,
                  "NWBB_HSHLDCO": 0
                }
                """);
        when(client.fetchAnnouncements(any(), any(), anyString(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(row)));
        when(client.fetchModels(eq("2026000999"), eq("2026000999"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(model)));
        when(importService.apply(any())).thenReturn(new SyncResult(0, 0, 0, 0, 0));

        Scope scope = new Scope("special-total", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), Set.of("경기"));
        job.sync(scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).apply(captor.capture());
        assertEquals(Outcome.COMPLETE, captor.getValue().evidence().outcome());
        assertTrue(AnnouncementImportService.hasSpecialTotalMismatch(captor.getValue().announcements().getFirst()));
    }

    /** 잘못된 세대수 표기에 예외 없이 값을 비우고 사유를 남기는지 확인합니다. */
    @Test
    void rejectsMalformedQuantityTokensWithoutThrowing() throws Exception {
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();
        ObjectMapper json = new ObjectMapper();
        JsonNode announcement = json.readTree("""
                {
                  "HOUSE_MANAGE_NO": "2026000560",
                  "PBLANC_NO": "2026000560",
                  "HOUSE_NM": "수량",
                  "SUBSCRPT_AREA_CODE_NM": "서울",
                  "RCRIT_PBLANC_DE": "2026-11-13",
                  "HOUSE_DTL_SECD": "01"
                }
                """);
        JsonNode model = json.readTree("""
                {
                  "MODEL_NO": "01",
                  "HOUSE_TY": "084.9409A",
                  "LTTOT_TOP_AMOUNT": "100000",
                  "SUPLY_HSHLDCO": {},
                  "MNYCH_HSHLDCO": 4294967297,
                  "NWBB_HSHLDCO": "1,2"
                }
                """);

        Notice notice = mapper.toNotice(announcement, List.of(model));
        assertFalse(notice.models().getFirst().sourceSupplyCounts().containsKey("SUPLY_HSHLDCO"));
        assertFalse(notice.models().getFirst().sourceSupplyCounts().containsKey("MNYCH_HSHLDCO"));
        assertFalse(notice.models().getFirst().sourceSupplyCounts().containsKey("NWBB_HSHLDCO"));
        assertTrue(notice.missingFields().stream().anyMatch(f -> f.field().endsWith("SUPLY_HSHLDCO")));
        assertTrue(notice.missingFields().stream().anyMatch(f -> f.field().endsWith("MNYCH_HSHLDCO")));
        assertTrue(notice.missingFields().stream().anyMatch(f -> f.field().endsWith("NWBB_HSHLDCO")));
        assertTrue(AnnouncementSyncJob.hasQuantityMappingFailure(notice));
    }

    /** 잔여세대·임의공급 Client 4개 메서드가 올바른 경로와 날짜 형식(ISO vs YYYYMMDD)으로 호출하는지 확인합니다(#209). */
    @Test
    void remainingAndOptionalClientMethodsUseExpectedPathsAndDateFormats() throws IOException {
        List<String> paths = new CopyOnWriteArrayList<>();
        List<String> queries = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", EMPTY_PORT), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            queries.add(decodeQuery(exchange));
            writeResponse(exchange, 200, "{\"currentCount\":0,\"matchCount\":0,\"totalCount\":0,\"data\":[]}");
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            CheongyakHomeClient client = new CheongyakHomeClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

            assertTrue(client.fetchRemainingAnnouncements(
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1).succeeded());
            assertTrue(client.fetchOptionalAnnouncements(
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1).succeeded());
            assertTrue(client.fetchRemainingModels("2026910314", "2026910314", 1).succeeded());
            assertTrue(client.fetchOptionalModels("2026940275", "2026940275", 1).succeeded());

            assertEquals(List.of(
                "/ApplyhomeInfoDetailSvc/v1/getRemndrLttotPblancDetail",
                "/ApplyhomeInfoDetailSvc/v1/getOPTLttotPblancDetail",
                "/ApplyhomeInfoDetailSvc/v1/getRemndrLttotPblancMdl",
                "/ApplyhomeInfoDetailSvc/v1/getOPTLttotPblancMdl"
            ), paths);
            assertTrue(queries.get(0).contains("cond[RCRIT_PBLANC_DE::GTE]=2026-12-01"));
            assertTrue(queries.get(1).contains("cond[RCRIT_PBLANC_DE::GTE]=20261201"));
            assertTrue(queries.get(2).contains("cond[HOUSE_MANAGE_NO::EQ]=2026910314"));
            assertTrue(queries.get(3).contains("cond[HOUSE_MANAGE_NO::EQ]=2026940275"));
        } finally {
            server.stop(0);
        }
    }

    /** 알 수 없는 HOUSE_SECD, 비었거나 낯선 지역 표기, 전국 중복 키는 COMPLETE가 아니라 PARTIAL로 처리합니다(#209). */
    @Test
    void remainingStageMarksPartialOnUnknownHouseSecdUnknownRegionAndDuplicateKey() throws Exception {
        ObjectMapper json = new ObjectMapper();
        Scope scope = new Scope("rem-partial", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
        ManualImportRun run = new ManualImportRun(1L, java.util.UUID.randomUUID());

        // 1) 알 수 없는 HOUSE_SECD("99")
        CheongyakHomeClient client1 = mock(CheongyakHomeClient.class);
        AnnouncementImportService import1 = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job1 = new AnnouncementSyncJob(client1, new CheongyakHomeMapper(), import1);
        JsonNode unknownSecd = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026900001","PBLANC_NO":"2026900001","HOUSE_SECD":"99",
                 "HOUSE_NM":"미상유형","SUBSCRPT_AREA_CODE_NM":"서울","RCRIT_PBLANC_DE":"2026-12-10"}""");
        when(client1.fetchRemainingAnnouncements(any(), any(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(unknownSecd)));
        when(client1.fetchRemainingModels(eq("2026900001"), eq("2026900001"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(import1.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), any()))
                .thenReturn(new AnnouncementImportService.RecordedSync(1L, Outcome.PARTIAL, new SyncResult(0, 0, 0, 0, 0)));
        job1.syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_REMAINING, scope, List.of());
        ArgumentCaptor<AnnouncementBatch> cap1 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(import1).applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), cap1.capture());
        assertEquals(Outcome.PARTIAL, cap1.getValue().evidence().outcome());
        assertTrue(cap1.getValue().announcements().isEmpty());

        // 2) 비었거나 표기가 다른 지역("서울특별시")
        CheongyakHomeClient client2 = mock(CheongyakHomeClient.class);
        AnnouncementImportService import2 = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job2 = new AnnouncementSyncJob(client2, new CheongyakHomeMapper(), import2);
        JsonNode weirdRegion = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026900002","PBLANC_NO":"2026900002","HOUSE_SECD":"04",
                 "HOUSE_NM":"낯선지역","SUBSCRPT_AREA_CODE_NM":"서울특별시","RCRIT_PBLANC_DE":"2026-12-10"}""");
        when(client2.fetchRemainingAnnouncements(any(), any(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 1, List.of(weirdRegion)));
        when(import2.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), any()))
                .thenReturn(new AnnouncementImportService.RecordedSync(1L, Outcome.PARTIAL, new SyncResult(0, 0, 0, 0, 0)));
        job2.syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_REMAINING, scope, List.of());
        ArgumentCaptor<AnnouncementBatch> cap2 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(import2).applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), cap2.capture());
        assertEquals(Outcome.PARTIAL, cap2.getValue().evidence().outcome());

        // 3) 전국 조회에서 필터링된 타지역 행에 중복 키가 있으면 PARTIAL
        CheongyakHomeClient client3 = mock(CheongyakHomeClient.class);
        AnnouncementImportService import3 = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job3 = new AnnouncementSyncJob(client3, new CheongyakHomeMapper(), import3);
        JsonNode busan1 = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026900003","PBLANC_NO":"2026900003","HOUSE_SECD":"04",
                 "HOUSE_NM":"부산1","SUBSCRPT_AREA_CODE_NM":"부산","RCRIT_PBLANC_DE":"2026-12-10"}""");
        when(client3.fetchRemainingAnnouncements(any(), any(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 2, List.of(busan1, busan1)));
        when(import3.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), any()))
                .thenReturn(new AnnouncementImportService.RecordedSync(1L, Outcome.PARTIAL, new SyncResult(0, 0, 0, 0, 0)));
        job3.syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_REMAINING, scope, List.of());
        ArgumentCaptor<AnnouncementBatch> cap3 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(import3).applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), cap3.capture());
        assertEquals(Outcome.PARTIAL, cap3.getValue().evidence().outcome());
        assertEquals(1, cap3.getValue().evidence().distinctKeys());
    }

    /** 잔여세대·임의공급 조회 실패(0건 FAILED, 부분 수신 PARTIAL)를 구분하는지 확인합니다(#209). */
    @Test
    void remainingAndOptionalStagesDistinguishFailedAndPartialOnPageError() throws Exception {
        ObjectMapper json = new ObjectMapper();
        Scope scope = new Scope("opt-err", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("경기"));
        ManualImportRun run = new ManualImportRun(2L, java.util.UUID.randomUUID());

        // 잔여세대 1페이지 실패 → FAILED
        CheongyakHomeClient client1 = mock(CheongyakHomeClient.class);
        AnnouncementImportService import1 = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job1 = new AnnouncementSyncJob(client1, new CheongyakHomeMapper(), import1);
        when(client1.fetchRemainingAnnouncements(any(), any(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, false, null, List.of()));
        when(import1.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), any()))
                .thenReturn(new AnnouncementImportService.RecordedSync(1L, Outcome.PARTIAL, new SyncResult(0, 0, 0, 0, 0)));
        job1.syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_REMAINING, scope, List.of());
        ArgumentCaptor<AnnouncementBatch> cap1 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(import1).applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), cap1.capture());
        assertEquals(Outcome.FAILED, cap1.getValue().evidence().outcome());

        // 임의공급 1페이지 성공(1건), 2페이지 실패 → PARTIAL
        CheongyakHomeClient client2 = mock(CheongyakHomeClient.class);
        AnnouncementImportService import2 = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job2 = new AnnouncementSyncJob(client2, new CheongyakHomeMapper(), import2);
        JsonNode optRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026940275","PBLANC_NO":"2026940275","HOUSE_SECD":"11",
                 "HOUSE_NM":"고촌","SUBSCRPT_AREA_CODE_NM":"경기","RCRIT_PBLANC_DE":"20261221"}""");
        when(client2.fetchOptionalAnnouncements(any(), any(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 2, List.of(optRow)));
        when(client2.fetchOptionalAnnouncements(any(), any(), eq(2)))
                .thenReturn(new CheongyakHomeClient.RawPage(2, false, null, List.of()));
        when(client2.fetchOptionalModels(eq("2026940275"), eq("2026940275"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        when(import2.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_OPTIONAL), any()))
                .thenReturn(new AnnouncementImportService.RecordedSync(1L, Outcome.PARTIAL, new SyncResult(0, 0, 0, 0, 0)));
        job2.syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_OPTIONAL, scope, List.of());
        ArgumentCaptor<AnnouncementBatch> cap2 = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(import2).applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_OPTIONAL), cap2.capture());
        assertEquals(Outcome.PARTIAL, cap2.getValue().evidence().outcome());
    }

    /** 지역명에 공백이 붙어도 저장 코드로 정규화되고 대상 지역으로 수집되어 COMPLETE가 되는지 확인합니다(#209). */
    @Test
    void trimsRegionWhitespaceWhenMappingAndFiltering() throws Exception {
        ObjectMapper json = new ObjectMapper();
        CheongyakHomeMapper mapper = new CheongyakHomeMapper();
        JsonNode announce = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026900010","PBLANC_NO":"2026900010","HOUSE_NM":"공백지역",
                 "SUBSCRPT_AREA_CODE_NM":"서울 ","RCRIT_PBLANC_DE":"2026-12-10"}""");
        assertEquals("SEOUL", mapper.toNotice(announce, List.of()).region());

        CheongyakHomeClient client = mock(CheongyakHomeClient.class);
        AnnouncementImportService importService = mock(AnnouncementImportService.class);
        AnnouncementSyncJob job = new AnnouncementSyncJob(client, mapper, importService);
        JsonNode seoulRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026900010","PBLANC_NO":"2026900010","HOUSE_SECD":"04",
                 "HOUSE_NM":"공백지역","SUBSCRPT_AREA_CODE_NM":"서울 ","RCRIT_PBLANC_DE":"2026-12-10"}""");
        JsonNode busanRow = json.readTree("""
                {"HOUSE_MANAGE_NO":"2026900011","PBLANC_NO":"2026900011","HOUSE_SECD":"04",
                 "HOUSE_NM":"부산공백","SUBSCRPT_AREA_CODE_NM":"부산 ","RCRIT_PBLANC_DE":"2026-12-10"}""");
        when(client.fetchRemainingAnnouncements(any(), any(), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 2, List.of(seoulRow, busanRow)));
        when(client.fetchRemainingModels(eq("2026900010"), eq("2026900010"), eq(1)))
                .thenReturn(new CheongyakHomeClient.RawPage(1, true, 0, List.of()));
        ManualImportRun run = new ManualImportRun(3L, java.util.UUID.randomUUID());
        when(importService.applyWithEvidence(eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), any()))
                .thenReturn(new AnnouncementImportService.RecordedSync(
                        1L, Outcome.COMPLETE, new SyncResult(0, 0, 0, 0, 0)));
        Scope scope = new Scope("rem-trim", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), Set.of("서울"));
        job.syncWithEvidence(run, ManualImportRun.Stage.APPLYHOME_REMAINING, scope, List.of());

        ArgumentCaptor<AnnouncementBatch> captor = ArgumentCaptor.forClass(AnnouncementBatch.class);
        verify(importService).applyWithEvidence(
                eq(run), eq(ManualImportRun.Stage.APPLYHOME_REMAINING), captor.capture());
        assertEquals(Outcome.COMPLETE, captor.getValue().evidence().outcome());
        assertEquals(1, captor.getValue().announcements().size());
        assertEquals("SEOUL", captor.getValue().announcements().getFirst().region());
    }

    /** 규제지역 두 필드는 원문을 그대로 옮기고, 값이 없으면 "규제 아님"으로 채우지 않고 null로 두는지 확인합니다. */
    @Test
    void mapsRegulatedAreaSourceValuesWithoutGuessing() {
        assertRegulatedArea("\"SPECLT_RDN_EARTH_AT\": \"Y\", \"MDAT_TRGET_AREA_SECD\": \"N\"", "Y", "N");
        assertRegulatedArea("\"SPECLT_RDN_EARTH_AT\": \" N \", \"MDAT_TRGET_AREA_SECD\": \"Y\"", "N", "Y");
        // 잔여세대·임의공급처럼 필드가 없거나, 비어 있거나, 문자열이 아닌 응답
        assertRegulatedArea("\"HOUSE_NM\": \"필드 없음\"", null, null);
        assertRegulatedArea("\"SPECLT_RDN_EARTH_AT\": null, \"MDAT_TRGET_AREA_SECD\": \" \"", null, null);
        assertRegulatedArea("\"SPECLT_RDN_EARTH_AT\": {}, \"MDAT_TRGET_AREA_SECD\": []", null, null);
        // 명세에 없는 코드는 추정하지 않고 원문을 남깁니다.
        assertRegulatedArea("\"SPECLT_RDN_EARTH_AT\": \"Y\", \"MDAT_TRGET_AREA_SECD\": \"S\"", "Y", "S");
    }

    private static void assertRegulatedArea(String fields, String speculativeOverheated, String adjustmentArea) {
        Notice notice = new CheongyakHomeMapper().toNotice(new ObjectMapper().readTree("{" + fields + "}"), List.of());

        assertEquals(speculativeOverheated, notice.regulatedArea().speculativeOverheated());
        assertEquals(adjustmentArea, notice.regulatedArea().adjustmentArea());
        assertTrue(notice.missingFields().isEmpty());
    }

    /** 본청약 세 코드(HOUSE_SECD=01, HOUSE_DTL_SECD=01, RENT_SECD=0)가 모두 맞을 때만 PRIVATE_APT로 판별합니다(#404). */
    @Test
    void mapsMainHousingTypeFromSourceCodesWithoutGuessing() {
        // 01 APT + 01 민영 + 0 분양주택 → PRIVATE_APT (앞뒤 공백 포함)
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"",
                HousingType.PRIVATE_APT);
        assertMainHousingType("\"HOUSE_SECD\":\" 01 \",\"HOUSE_DTL_SECD\":\" 01 \",\"RENT_SECD\":\" 0 \"",
                HousingType.PRIVATE_APT);

        // 표의 비-민영분양 조합: 세 코드가 모두 있지만 조건 불일치 → UNKNOWN
        assertMainHousingType("\"HOUSE_SECD\":\"09\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"2\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"0\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"1\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"2\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"10\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"0\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"10\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"1\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"10\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"2\"",
                HousingType.UNKNOWN);

        // 코드 누락·null·빈 값·공백·비문자열 → null(기존 확인 값 보존)
        assertMainHousingType("\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"RENT_SECD\":\"0\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\" \",\"RENT_SECD\":\"0\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":null", null);
        assertMainHousingType("\"HOUSE_SECD\":{},\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"", null);

        // 잔여세대·임의공급처럼 RecruitmentMetadata가 이미 있는 경우 지문 밖 housingType은 null 유지
        var recruitment = new RecruitmentMetadata(
                HousingType.PRIVATE_APT, RecruitmentType.REMAINING, RemainingSupplyKind.POST_UNRANKED, null, null);
        Notice remainingNotice = new CheongyakHomeMapper().toNotice(
                new ObjectMapper().readTree("{\"HOUSE_SECD\":\"04\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"}"),
                List.of(), recruitment);
        assertNull(remainingNotice.housingType());
        assertEquals(HousingType.PRIVATE_APT, remainingNotice.recruitment().housingType());
    }

    /** 공백이 포함된 원천 코드도 housingClassification과 housingType을 일관되게 매핑합니다(#404). */
    @Test
    void trimsWhitespaceConsistentlyForHousingClassificationAndHousingType() {
        Notice privateNotice = new CheongyakHomeMapper().toNotice(
                new ObjectMapper().readTree("{\"HOUSE_SECD\":\" 01 \",\"HOUSE_DTL_SECD\":\" 01 \",\"RENT_SECD\":\" 0 \"}"),
                List.of());
        assertEquals("PRIVATE", privateNotice.housingClassification());
        assertEquals(HousingType.PRIVATE_APT, privateNotice.housingType());
        assertTrue(privateNotice.missingFields().isEmpty());

        Notice nationalNotice = new CheongyakHomeMapper().toNotice(
                new ObjectMapper().readTree("{\"HOUSE_SECD\":\" 01 \",\"HOUSE_DTL_SECD\":\" 03 \",\"RENT_SECD\":\" 0 \"}"),
                List.of());
        assertEquals("NATIONAL", nationalNotice.housingClassification());
        assertEquals(HousingType.UNKNOWN, nationalNotice.housingType());
        assertTrue(nationalNotice.missingFields().isEmpty());
    }

    /** 등록된 문자열 코드 조합만 명시적 반증(UNKNOWN)으로 인정하고 비문자열·미등록 코드는 null로 보존합니다(#404). */
    @Test
    void rejectsNonStringAndUnregisteredMainHousingTypeCodes() {
        // 이슈 #404 확인 조합 전부: 01/01/0만 PRIVATE_APT, 나머지 등록 조합은 UNKNOWN
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"",
                HousingType.PRIVATE_APT);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"1\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"2\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"09\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"0\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"1\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"2\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"10\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"0\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"10\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"1\"",
                HousingType.UNKNOWN);
        assertMainHousingType("\"HOUSE_SECD\":\"10\",\"HOUSE_DTL_SECD\":\"03\",\"RENT_SECD\":\"2\"",
                HousingType.UNKNOWN);

        // 비문자열(불리언·숫자) 및 미등록 코드·빈 값·누락 → null(기존 확인 값 보존)
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":true", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":2", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":0", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"9\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"01\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"99\",\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"", null);
        assertMainHousingType("\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":\"99\",\"RENT_SECD\":\"0\"", null);
        assertMainHousingType("\"HOUSE_SECD\":1,\"HOUSE_DTL_SECD\":\"01\",\"RENT_SECD\":\"0\"", null);

        // HOUSE_DTL_SECD가 비문자열이면 housingClassification도 UNKNOWN, housingType도 null
        Notice nonStringDtl = new CheongyakHomeMapper().toNotice(
                new ObjectMapper().readTree("{\"HOUSE_SECD\":\"01\",\"HOUSE_DTL_SECD\":1,\"RENT_SECD\":\"0\"}"),
                List.of());
        assertEquals("UNKNOWN", nonStringDtl.housingClassification());
        assertNull(nonStringDtl.housingType());
    }

    private static void assertMainHousingType(String fields, HousingType expected) {
        Notice notice = new CheongyakHomeMapper().toNotice(new ObjectMapper().readTree("{" + fields + "}"), List.of());

        assertEquals(expected, notice.housingType());
        assertTrue(notice.missingFields().isEmpty());
    }
}
