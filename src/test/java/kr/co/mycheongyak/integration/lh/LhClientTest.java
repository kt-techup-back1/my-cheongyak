package kr.co.mycheongyak.integration.lh;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.integration.lh.LhClient.AnnouncementStatus;
import kr.co.mycheongyak.integration.lh.LhClient.AnnouncementTypeCode;
import kr.co.mycheongyak.integration.lh.LhClient.NoticeKey;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
import kr.co.mycheongyak.integration.lh.LhClient.RegionCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LH 일반 공고 3종 Client를 로컬 HTTP 대역으로 검증합니다. 실제 공공데이터포털은 호출하지 않습니다.
 *
 * <p>응답 본문은 LH 형식(최상위 배열 안 {@code dsList}·{@code resHeader})을 흉내 낸 가상 값이며, 실제 공고·키가 아닙니다.
 */
class LhClientTest {
    private static final String LIST_PATH = "/lhLeaseNoticeInfo1/lhLeaseNoticeInfo1";
    private static final String DETAIL_PATH = "/lhLeaseNoticeDtlInfo1/getLeaseNoticeDtlInfo1";
    private static final String SUPPLY_PATH = "/lhLeaseNoticeSplInfo1/getLeaseNoticeSplInfo1";
    private static final String LIST_OK = """
            [{"dsSch":[{"PAGE":"1"}]},
             {"dsList":[
                {"PAN_ID":"2026120100001","PAN_NM":"테스트 행복주택","UPP_AIS_TP_CD":"06","ALL_CNT":"2"},
                {"PAN_ID":"2026120100002","PAN_NM":"테스트 국민임대","UPP_AIS_TP_CD":"06","ALL_CNT":"2"}],
              "resHeader":[{"SS_CODE":"Y","RS_DTTM":"20261201090000"}]}]
            """;
    private static final String LIST_EMPTY = """
            [{"dsSch":[{"PAGE":"9"}]},{"dsList":[],"resHeader":[{"SS_CODE":"Y"}]}]
            """;
    private static final String DETAIL_OK = """
            [{"dsSch":[{"PAN_ID":"2026120100001"}]},
             {"dsSbd":[{"LCT_ARA_ADR":"서울특별시 강남구"}],"dsSplScdl":[],"resHeader":[{"SS_CODE":"Y"}]}]
            """;
    private static final String INTERNAL_FAILURE = """
            [{"resHeader":[{"SS_CODE":"N","RS_DTTM":"20261201090000"}]}]
            """;
    private static final NoticeKey KEY = new NoticeKey("2026120100001", "050", "03", "06", null);

    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    private final AtomicReference<String> body = new AtomicReference<>(LIST_OK);
    private final AtomicInteger delayMillis = new AtomicInteger();
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            queries.add(decodeQuery(exchange));
            if (delayMillis.get() > 0) {
                try {
                    Thread.sleep(delayMillis.get());
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            writeResponse(exchange, status.get(), body.get());
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void readsListRowsAndTotalCountWithAllConditions() {
        // Given: 공고 2건과 ALL_CNT=2를 주는 정상 목록 응답.
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        // When: 서울·임대주택·공고중·12월 조건으로 1페이지를 조회.
        RawPage page = client.fetchAnnouncements(AnnouncementTypeCode.RENTAL_HOUSING, RegionCode.SEOUL,
                AnnouncementStatus.ANNOUNCING, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1);

        // Then: 행과 건수를 그대로 돌려주고, 명세의 파라미터 이름·형식으로 요청.
        assertTrue(page.succeeded());
        assertEquals(1, page.page());
        assertEquals(2, page.allCount());
        assertEquals(2, page.rows().size());
        assertEquals("2026120100001", page.rows().getFirst().get("PAN_ID").asString());

        assertEquals(LIST_PATH, paths.getFirst());
        String query = queries.getFirst();
        assertTrue(query.contains("ServiceKey=fake-key"));
        assertTrue(query.contains("PG_SZ=50"));
        assertTrue(query.contains("PAGE=1"));
        assertTrue(query.contains("UPP_AIS_TP_CD=06"));
        assertTrue(query.contains("CNP_CD=11"));
        assertTrue(query.contains("PAN_SS=공고중"));
        assertTrue(query.contains("PAN_NT_ST_DT=2026.12.01"));
        assertTrue(query.contains("CLSG_DT=2026.12.31"));
    }

    @Test
    void omitsNullConditionsFromListQuery() {
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        client.fetchAnnouncements(null, null, null, null, null, 2);

        String query = queries.getFirst();
        assertTrue(query.contains("PAGE=2"));
        assertFalse(query.contains("UPP_AIS_TP_CD"));
        assertFalse(query.contains("CNP_CD"));
        assertFalse(query.contains("PAN_SS"));
        assertFalse(query.contains("PAN_NT_ST_DT"));
        assertFalse(query.contains("CLSG_DT"));
    }

    @Test
    void treatsEmptyListAsSuccessNotFailure() {
        // Given: 범위를 넘는 페이지처럼 SS_CODE=Y이지만 행이 없는 응답.
        body.set(LIST_EMPTY);
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        RawPage page = client.fetchAnnouncements(null, RegionCode.GYEONGGI, null, null, null, 9);

        // Then: 성공 + 빈 행. 건수 필드가 없으면 null.
        assertTrue(page.succeeded());
        assertTrue(page.rows().isEmpty());
        assertNull(page.allCount());
    }

    @Test
    void distinguishesFailuresFromEmptyPage() {
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofMillis(150), 1);

        // HTTP 200이지만 SS_CODE=N(07 §5 내부 오류)
        body.set(INTERNAL_FAILURE);
        assertFailed(client.fetchAnnouncements(null, null, null, null, null, 1));

        // 5xx
        status.set(500);
        body.set("{\"message\":\"internal error\"}");
        assertFailed(client.fetchAnnouncements(null, null, null, null, null, 1));

        // 깨진 JSON
        status.set(200);
        body.set("{broken-json");
        assertFailed(client.fetchAnnouncements(null, null, null, null, null, 1));

        // 타임아웃
        body.set(LIST_OK);
        delayMillis.set(400);
        assertFailed(client.fetchAnnouncements(null, null, null, null, null, 1));
    }

    @Test
    void retriesServerErrorsButNotClientErrors() {
        // Given: 최대 3회 시도 클라이언트.
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofSeconds(1), 3);

        // When / Then: 키 오류(403)는 다시 보내도 같으므로 1회만 호출.
        status.set(403);
        body.set("{}");
        assertFalse(client.fetchAnnouncements(null, null, null, null, null, 1).succeeded());
        assertEquals(1, queries.size());

        // When / Then: 5xx는 최대 시도 횟수만큼 재시도.
        queries.clear();
        status.set(503);
        assertFalse(client.fetchAnnouncements(null, null, null, null, null, 1).succeeded());
        assertEquals(3, queries.size());

        // When / Then: SS_CODE=N도 일시 오류일 수 있어 재시도 대상.
        queries.clear();
        status.set(200);
        body.set(INTERNAL_FAILURE);
        assertFalse(client.fetchAnnouncements(null, null, null, null, null, 1).succeeded());
        assertEquals(3, queries.size());
    }

    @Test
    void encodesReservedCharactersInServiceKey() {
        AtomicReference<String> rawQuery = new AtomicReference<>();
        server.removeContext("/");
        server.createContext("/", exchange -> {
            rawQuery.set(exchange.getRequestURI().getRawQuery());
            writeResponse(exchange, 200, LIST_OK);
        });
        LhClient client = new LhClient(baseUrl, "ab+c/d=e", Duration.ofSeconds(1), 1);

        assertTrue(client.fetchAnnouncements(null, null, AnnouncementStatus.OPEN, null, null, 1).succeeded());

        assertTrue(rawQuery.get().contains("ServiceKey=ab%2Bc%2Fd%3De"));
        assertTrue(URLDecoder.decode(rawQuery.get(), StandardCharsets.UTF_8).contains("PAN_SS=접수중"));
    }

    @Test
    void sendsNoticeKeyToDetailAndReturnsWholeBody() {
        // Given: 여러 데이터셋이 섞인 상세 응답.
        body.set(DETAIL_OK);
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        // When: 선택 코드 AIS_TP_CD 없이 상세 조회.
        RawResponse detail = client.fetchDetail(KEY);

        // Then: 본문 전체를 해석 없이 돌려주고, 목록에서 받은 식별 코드를 그대로 보낸다.
        assertTrue(detail.succeeded());
        assertEquals("서울특별시 강남구",
                detail.body().get(1).get("dsSbd").get(0).get("LCT_ARA_ADR").asString());
        assertEquals(DETAIL_PATH, paths.getFirst());
        String query = queries.getFirst();
        assertTrue(query.contains("serviceKey=fake-key"));
        assertTrue(query.contains("PAN_ID=2026120100001"));
        assertTrue(query.contains("SPL_INF_TP_CD=050"));
        assertTrue(query.contains("CCR_CNNT_SYS_DS_CD=03"));
        assertTrue(query.contains("UPP_AIS_TP_CD=06"));
        assertFalse(query.replace("UPP_AIS_TP_CD=06", "").contains("AIS_TP_CD"));
    }

    @Test
    void sendsOptionalTypeCodeToSupplyAndReportsFailure() {
        LhClient client = new LhClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);
        NoticeKey withType = new NoticeKey("2026120100001", "050", "03", "06", "07");

        // When: 매물유형코드까지 넣어 공급 조회.
        body.set(DETAIL_OK);
        RawResponse supply = client.fetchSupply(withType);

        // Then: 공급 경로로 AIS_TP_CD 포함 요청.
        assertTrue(supply.succeeded());
        assertEquals(SUPPLY_PATH, paths.getFirst());
        assertTrue(queries.getFirst().contains("ServiceKey=fake-key"));
        assertTrue(queries.getFirst().replace("UPP_AIS_TP_CD=06", "").contains("AIS_TP_CD=07"));

        // When / Then: 내부 오류 응답이면 body=null로 실패.
        body.set(INTERNAL_FAILURE);
        RawResponse failed = client.fetchSupply(withType);
        assertFalse(failed.succeeded());
        assertNull(failed.body());
    }

    @Test
    void rejectsNoticeKeyWithoutRequiredCodes() {
        assertThrows(IllegalArgumentException.class, () -> new NoticeKey(" ", "050", "03", "06", null));
        assertThrows(IllegalArgumentException.class, () -> new NoticeKey("2026120100001", null, "03", "06", null));
        assertThrows(IllegalArgumentException.class, () -> new NoticeKey("2026120100001", "050", "", "06", null));
        assertThrows(IllegalArgumentException.class, () -> new NoticeKey("2026120100001", "050", "03", null, null));
    }

    private static void assertFailed(RawPage page) {
        assertFalse(page.succeeded());
        assertTrue(page.rows().isEmpty());
        assertNull(page.allCount());
    }

    private static String decodeQuery(HttpExchange exchange) {
        String rawQuery = exchange.getRequestURI().getRawQuery();
        return URLDecoder.decode(rawQuery == null ? "" : rawQuery, StandardCharsets.UTF_8);
    }

    private static void writeResponse(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
