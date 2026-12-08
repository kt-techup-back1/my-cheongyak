package kr.co.mycheongyak.member.guest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

@Component
class GuestAnswersRequest {
    private final GuestAnswersValidator validator;
    private final JsonMapper json;
    private final int limit;

    GuestAnswersRequest(GuestAnswersValidator validator, JsonMapper json,
                        @Value("${my-cheongyak.max-json-bytes}") int limit) {
        this.validator = validator;
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        this.limit = limit;
    }

    GuestAnswers read(HttpServletRequest request) {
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
            return validator.validate(json.readTree(body));
        } catch (IOException | IllegalArgumentException | JacksonException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
