package kr.co.mycheongyak.integration.kakao;

import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Point;
import kr.co.mycheongyak.common.integration.WalkingRouteProvider.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 로컬 Mock 서버로 카카오 도보 응답 해석을 확인합니다. 실제 카카오는 호출하지 않습니다. */
class KakaoWalkingRouteProviderTest {
    private static final Point ORIGIN = new Point(new BigDecimal("37.5"), new BigDecimal("126.9"));
    private static final Point DESTINATION = new Point(new BigDecimal("37.51"), new BigDecimal("126.91"));
    private static final String OK = """
            {"status":"OK","route":{"properties":{"totalDistance":673,"totalTime":693}}}""";

    private final List<String> requests = new ArrayList<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String body = OK;
    private volatile long delayMillis;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("Authorization"));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sendsLongitudeAsXWithKeyHeaderAndReadsDistanceAndTime() {
        assertThat(provider("test-key").findRoute(ORIGIN, DESTINATION)).isEqualTo(new Result.Route(673, 693));
        assertThat(requests).containsExactly(
                "/v2/routing/walk?start_x=126.9&start_y=37.5&end_x=126.91&end_y=37.51 KakaoAK test-key");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"TOO_FAR_AWAY\"}",
            "{\"status\":\"ROUTE_RESULT_NOT_FOUND\"}",
            "{\"status\":\"TOO_FAR_AWAY\",\"route\":{\"properties\":{\"totalDistance\":0,\"totalTime\":0}}}",
            "{\"status\":\"OK\"}",
            "{\"status\":\"OK\",\"route\":{\"properties\":{\"totalDistance\":0,\"totalTime\":10}}}",
            "{\"status\":\"OK\",\"route\":{\"properties\":{\"totalDistance\":10}}}",
            "not json"})
    void unusableSuccessResponsesAreRouteFailures(String response) {
        body = response;

        assertThat(provider("test-key").findRoute(ORIGIN, DESTINATION)).isEqualTo(Result.Unavailable.ROUTE_FAILED);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "429 | {}                | QUOTA_EXCEEDED",
            "400 | {\"code\":-10}    | QUOTA_EXCEEDED",
            "400 | {\"code\":-11}    | QUOTA_EXCEEDED",
            "400 | {\"code\":-2}     | ROUTE_FAILED",
            "401 | {\"code\":-401}   | ROUTE_FAILED",
            "500 | oops              | ROUTE_FAILED"})
    void httpErrorsSeparateQuotaFromFailure(int code, String response, Result.Unavailable expected) {
        status = code;
        body = response;

        assertThat(provider("test-key").findRoute(ORIGIN, DESTINATION)).isEqualTo(expected);
        assertThat(requests).hasSize(1);
    }

    @Test
    void timeoutIsRouteFailureWithoutRetry() {
        delayMillis = 500;

        assertThat(provider("test-key").findRoute(ORIGIN, DESTINATION)).isEqualTo(Result.Unavailable.ROUTE_FAILED);
        assertThat(requests).hasSize(1);
    }

    @Test
    void missingKeyDoesNotCallKakao() {
        assertThat(provider(" ").findRoute(ORIGIN, DESTINATION)).isEqualTo(Result.Unavailable.ROUTE_FAILED);
        assertThat(requests).isEmpty();
    }

    private KakaoWalkingRouteProvider provider(String key) {
        return new KakaoWalkingRouteProvider("http://127.0.0.1:" + server.getAddress().getPort(), key,
                Duration.ofMillis(200));
    }
}
