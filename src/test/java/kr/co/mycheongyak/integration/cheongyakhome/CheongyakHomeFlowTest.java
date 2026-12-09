package kr.co.mycheongyak.integration.cheongyakhome;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Disabled;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 외부 HTTP·정규화·수집 증거를 DB 없이 검증하는 시작점입니다. 구현한 시나리오부터 활성화합니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 */
class CheongyakHomeFlowTest {
    private static final String DETAIL_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail";
    private static final int EMPTY_PORT = 0; // 비어있는 포트 아무거나
    private static final String MODEL_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancMdl";

    @Test
    void usesFilteredCountAndDistinguishesFailureFromAnEmptyPage() throws IOException {
        // Given: 127.0.0.1의 빈 포트에 HTTP 대역(예: JDK HttpServer)을 띄우고, 그 주소와 가짜 서비스 키로
        //   CheongyakHomeClient를 만든다. 응답 필드 이름은 공식 API 명세를 확인해 작성한다.
        //   - matchCount=0, totalCount>0인 정상 응답
        //   - 500 응답, 늦은 응답(타임아웃), 깨진 JSON
        //   타임아웃 설정은 아직 생성자에 없으므로 구현할 때 테스트에서 짧게 줄 방법을 함께 만든다.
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

            // When: fetchAnnouncements(기간, 지역, 페이지)와 fetchModels(2026000560, 2026000560, 1)을 호출한다.
            //   지역 인자의 값 형식은 공식 명세로 확인한다.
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
            //   - 정상 빈 페이지: succeeded=true, matchCount 0, rows 빈 목록.
            //   - 실패 응답: succeeded=false(빈 성공으로 바뀌지 않는다).
            //   - 대역이 받은 쿼리를 URL 디코딩해 보면 공고 조회에는 cond[RCRIT_PBLANC_DE::GTE]·cond[RCRIT_PBLANC_DE::LTE] 일자와 지역,
            //     주택형 조회에는 HOUSE_MANAGE_NO·PBLANC_NO 값이 있다.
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

    @Test
    @Disabled("[수집 1] 원천 응답을 정규화할 때 작성합니다.")
    void preservesSourceIdentityAndDistinguishesZeroFromUnknownQuantity() {
        // TODO(강영훈, #63): [수집 1] 가상 공고·주택형 JSON에 선행 0이 있는 원천 키, 주소 원문, 수량 0/null을 넣는다.
        //   키·주소가 보존되고 분류가 UNKNOWN이면 임의 추정하지 않는지 확인한다.
        //   역전 일정은 빠지고 missingFields에 근거가 남아야 한다.

        // Given: 가상 공고 JSON과 주택형 JSON을 만든다. 필드 이름은 ERD 2~3절과 공식 명세를 따른다.
        //   - HOUSE_MANAGE_NO·PBLANC_NO에 앞자리 0이 있는 문자열, HSSPLY_ADRES 주소 원문
        //   - 주택형 MODEL_NO, SUPLY_HSHLDCO는 0, LFE_FRST_HSHLDCO는 null
        //   - HOUSE_DTL_SECD는 01, 03, 알 수 없는 값 세 경우
        //   - 종료일이 시작일보다 앞선 일정 1개
        // When: CheongyakHomeMapper.toNotice(공고, 주택형 목록)을 호출한다.
        // Then:
        //   - key의 두 번호가 앞자리 0까지 그대로이고 sourceAddress가 원문과 같다.
        //   - sourceSupplyCounts에서 0은 0, null은 키가 남은 null이다.
        //   - 01 → PRIVATE, 03 → NATIONAL, 그 밖 → UNKNOWN.
        //   - 역전된 일정은 schedules에 없고 missingFields에 사유가 남는다.

        fail("가상 응답과 정규화 단언을 작성하세요.");
    }

    @Test
    @Disabled("[수집 1] 배치 조립을 구현할 때 작성합니다.")
    void marksOnlyCompleteInScopeCollectionAsComplete() {
        // TODO(강영훈, #63): [수집 1] Client·Mapper 대역과 ImportService 호출 캡처로 배치 증거를 비교한다.
        //   기대 건수·고유 키·성공 페이지가 일치할 때만 COMPLETE가 되는지 확인한다.
        //   중복 키, 범위 밖 행, 건수 변동, 주택형 페이지 실패는 각각 COMPLETE를 막아야 한다.

        // Given: CheongyakHomeClient·CheongyakHomeMapper·AnnouncementImportService를 Mock으로 만든다.
        //   정상 경우는 matchCount와 같은 수의 고유 공고가 모든 페이지 성공으로 오고, 주택형 페이지도 성공한다.
        //   Scope는 문래 공고일 2026-11-13과 SEOUL을 포함하게 둔다.
        //   실패 경우는 하나씩만 어긋나게 만든다: 페이지 간 중복 키, 범위 밖 행, 페이지마다 다른 matchCount,
        //   주택형 페이지 succeeded=false.
        // When: AnnouncementSyncJob.sync(scope, 빈 취소 목록)를 호출한다.
        // Then: ArgumentCaptor로 importService.apply에 넘어간 배치를 꺼낸다.
        //   - 정상: evidence.outcome COMPLETE, expectedRows·receivedRows·distinctKeys가 일치한다.
        //   - 각 실패: outcome이 COMPLETE가 아니다. PARTIAL과 FAILED의 구분 기준은 문서에 없으므로 합의 후 고정한다.

        fail("대역과 수집 증거 단언을 작성하세요.");
    }
}
