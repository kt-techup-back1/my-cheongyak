package kr.co.mycheongyak.integration.lhpresubscription;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LH 사전청약 공고 3종 Client를 로컬 HTTP 대역으로 검증합니다. 실제 공공데이터포털은 호출하지 않습니다.
 *
 * <p>사전청약 응답이 일반 LH와 같은 {@code dsList}·{@code SS_CODE} 구조라는 가정은 실호출로 확인하지 않았습니다.
 * 가정이 틀리면 Client와 함께 이 테스트의 응답 본문을 고칩니다.
 */
class LhPresubscriptionClientTest {
    private static final String LIST_PATH = "/lhLeaseNoticeBfhInfo1/lhLeaseNoticeBfhInfo1";
    private static final String DETAIL_PATH = "/lhLeaseNoticeBfhDtlInfo1/getLeaseNoticeBfhDtlInfo1";
    private static final String SUPPLY_PATH = "/lhLeaseNoticeBfhSplInfo1/getLeaseNoticeBfhSplInfo1";
    private static final String LIST_OK = """
            [{"dsSch":[{"PAGE":"1"}]},
             {"dsList":[{"PAN_ID":"2026120100009","PAN_NM":"테스트 사전청약","ALL_CNT":"1"}],
              "resHeader":[{"SS_CODE":"Y"}]}]
            """;
    private static final String INTERNAL_FAILURE = """
            [{"resHeader":[{"SS_CODE":"N"}]}]
            """;

    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    private final AtomicReference<String> body = new AtomicReference<>(LIST_OK);
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            String rawQuery = exchange.getRequestURI().getRawQuery();
            queries.add(URLDecoder.decode(rawQuery == null ? "" : rawQuery, StandardCharsets.UTF_8));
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
    void readsListWithBasicIsoPeriod() {
        LhPresubscriptionClient client = new LhPresubscriptionClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        // When: 2026년 12월 게시 공고 1페이지 조회.
        RawPage page = client.fetchAnnouncements(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1);

        // Then: 행·건수를 돌려주고, 게시 기간은 yyyyMMdd로 보낸다.
        assertTrue(page.succeeded());
        assertEquals(1, page.allCount());
        assertEquals("2026120100009", page.rows().getFirst().get("PAN_ID").asString());
        assertEquals(LIST_PATH, paths.getFirst());
        String query = queries.getFirst();
        assertTrue(query.contains("serviceKey=fake-key"));
        assertTrue(query.contains("PG_SZ=50"));
        assertTrue(query.contains("PAGE=1"));
        assertTrue(query.contains("PAN_ST_DT=20261201"));
        assertTrue(query.contains("PAN_ED_DT=20261231"));
    }

    @Test
    void requiresPeriodForList() {
        LhPresubscriptionClient client = new LhPresubscriptionClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        assertThrows(NullPointerException.class, () -> client.fetchAnnouncements(null, LocalDate.of(2026, 12, 31), 1));
        assertThrows(NullPointerException.class, () -> client.fetchAnnouncements(LocalDate.of(2026, 12, 1), null, 1));
        assertTrue(queries.isEmpty());
    }

    @Test
    void distinguishesFailureAndStopsOnClientError() {
        LhPresubscriptionClient client = new LhPresubscriptionClient(baseUrl, "fake-key", Duration.ofSeconds(1), 2);
        LocalDate from = LocalDate.of(2026, 12, 1);
        LocalDate to = LocalDate.of(2026, 12, 31);

        // When / Then: SS_CODE=N은 실패이며 최대 시도 횟수만큼 재시도.
        body.set(INTERNAL_FAILURE);
        RawPage internal = client.fetchAnnouncements(from, to, 1);
        assertFalse(internal.succeeded());
        assertTrue(internal.rows().isEmpty());
        assertEquals(2, queries.size());

        // When / Then: 키 오류(403)는 1회만 호출 후 실패.
        queries.clear();
        status.set(403);
        body.set("{}");
        assertFalse(client.fetchAnnouncements(from, to, 1).succeeded());
        assertEquals(1, queries.size());
    }

    @Test
    void sendsOnlyPanIdToDetailAndSupply() {
        LhPresubscriptionClient client = new LhPresubscriptionClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        RawResponse detail = client.fetchDetail("2026120100009");
        RawResponse supply = client.fetchSupply("2026120100009");

        assertTrue(detail.succeeded());
        assertTrue(supply.succeeded());
        assertEquals(List.of(DETAIL_PATH, SUPPLY_PATH), paths);
        for (String query : queries) {
            assertTrue(query.contains("serviceKey=fake-key"));
            assertTrue(query.contains("PAN_ID=2026120100009"));
            assertFalse(query.contains("UPP_AIS_TP_CD"));
        }
    }

    @Test
    void reportsDetailFailureAndRejectsBlankPanId() {
        LhPresubscriptionClient client = new LhPresubscriptionClient(baseUrl, "fake-key", Duration.ofSeconds(1), 1);

        body.set(INTERNAL_FAILURE);
        RawResponse failed = client.fetchDetail("2026120100009");
        assertFalse(failed.succeeded());
        assertNull(failed.body());

        queries.clear();
        assertThrows(IllegalArgumentException.class, () -> client.fetchDetail(" "));
        assertThrows(IllegalArgumentException.class, () -> client.fetchSupply(null));
        assertTrue(queries.isEmpty());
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
