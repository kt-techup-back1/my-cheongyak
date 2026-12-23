package kr.co.mycheongyak.integration.kakao;

import kr.co.mycheongyak.common.integration.WalkingRouteProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.time.Duration;

/**
 * 카카오맵 REST 도보 길찾기({@code GET /v2/routing/walk}) 호출입니다(#190).
 * <p>호출 한도를 아끼기 위해 재시도하지 않습니다. HTTP 200이어도 {@code status}가 {@code OK}가 아니거나
 * 거리·시간이 양수가 아니면 경로 실패입니다. REST 키는 헤더로만 보내고 로그에 남기지 않습니다.
 */
@Component
class KakaoWalkingRouteProvider implements WalkingRouteProvider {
    private static final Logger LOG = LoggerFactory.getLogger(KakaoWalkingRouteProvider.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final RestClient http;
    private final String restKey;

    @Autowired
    KakaoWalkingRouteProvider(@Value("${my-cheongyak.kakao.base-url}") String baseUrl,
                              @Value("${my-cheongyak.kakao.rest-api-key}") String restKey) {
        this(baseUrl, restKey, TIMEOUT);
    }

    KakaoWalkingRouteProvider(String baseUrl, String restKey, Duration timeout) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(timeout);
        requests.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
        this.restKey = restKey;
    }

    @Override
    public Result findRoute(Point origin, Point destination) {
        if (restKey.isBlank()) {
            LOG.warn("카카오 REST 키가 없어 도보 경로를 조회하지 않습니다.");
            return Result.Unavailable.ROUTE_FAILED;
        }
        try {
            JsonNode body = http.get()
                    .uri("/v2/routing/walk?start_x={startX}&start_y={startY}&end_x={endX}&end_y={endY}",
                            origin.longitude().toPlainString(), origin.latitude().toPlainString(),
                            destination.longitude().toPlainString(), destination.latitude().toPlainString())
                    .header(HttpHeaders.AUTHORIZATION, "KakaoAK " + restKey)
                    .retrieve().body(JsonNode.class);
            return parse(body);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            LOG.warn("카카오 도보 HTTP 오류: status={}", status);
            return quotaExceeded(e) ? Result.Unavailable.QUOTA_EXCEEDED : Result.Unavailable.ROUTE_FAILED;
        } catch (RuntimeException e) {
            // 예외 메시지에는 좌표가 든 URL이 있을 수 있어 클래스 이름만 남깁니다.
            LOG.warn("카카오 도보 호출 실패: exception={}", e.getClass().getSimpleName());
            return Result.Unavailable.ROUTE_FAILED;
        }
    }

    private static Result parse(JsonNode body) {
        if (body == null || !"OK".equals(body.path("status").asString(""))) {
            return Result.Unavailable.ROUTE_FAILED;
        }
        JsonNode properties = body.path("route").path("properties");
        int distance = properties.path("totalDistance").asInt(0);
        int duration = properties.path("totalTime").asInt(0);
        return distance > 0 && duration > 0
                ? new Result.Route(distance, duration) : Result.Unavailable.ROUTE_FAILED;
    }

    /** 한도 초과는 429 또는 카카오 오류 코드 -10(호출 횟수)·-11(금액 한도)입니다. */
    private static boolean quotaExceeded(RestClientResponseException error) {
        if (error.getStatusCode().value() == 429) {
            return true;
        }
        try {
            JsonNode body = error.getResponseBodyAs(JsonNode.class);
            int code = body == null ? 0 : body.path("code").asInt(0);
            return code == -10 || code == -11;
        } catch (RuntimeException unreadable) {
            return false;
        }
    }
}
