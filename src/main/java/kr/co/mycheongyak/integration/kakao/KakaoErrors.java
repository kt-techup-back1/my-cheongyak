package kr.co.mycheongyak.integration.kakao;

import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/** 카카오맵 REST API의 오류 응답을 해석합니다. */
final class KakaoErrors {
    private KakaoErrors() {
    }

    /** 한도 초과는 429 또는 카카오 오류 코드 -10(호출 횟수)·-11(금액 한도)입니다. */
    static boolean quotaExceeded(RestClientResponseException error) {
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
