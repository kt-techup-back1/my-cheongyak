package kr.co.mycheongyak.common.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/** API 본문을 크기·형식 제한과 함께 읽습니다. 객체의 업무 계약은 호출자에게 맡깁니다. */
@Component
public class StrictJsonRequest {
    private final JsonMapper json;
    private final int limit;

    public StrictJsonRequest(JsonMapper json, @Value("${my-cheongyak.max-json-bytes}") int limit) {
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        this.limit = limit;
    }

    public JsonNode readObject(HttpServletRequest request) {
        try {
            String type = request.getContentType();
            if (type == null || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(type))
                    || request.getContentLengthLong() > limit) {
                throw ApiException.invalidRequest();
            }
            byte[] body = request.getInputStream().readNBytes(limit + 1);
            if (body.length == 0 || body.length > limit) {
                throw ApiException.invalidRequest();
            }
            JsonNode data = json.readTree(body);
            if (!data.isObject()) {
                throw ApiException.invalidRequest();
            }
            return data;
        } catch (IOException | IllegalArgumentException | JacksonException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
