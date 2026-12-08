package kr.co.mycheongyak.member.guest.web;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GuestAnswersRequestTest {
    private final GuestAnswersRequest reader = new GuestAnswersRequest(new GuestAnswersValidator(), new JsonMapper(), 1024);

    @ParameterizedTest
    @ValueSource(strings = {"{\"birthDate\":null,\"birthDate\":null}", "{}{}", "{", "", " "})
    void rejectsMalformedJson(String body) {
        assertThatThrownBy(() -> reader.read(request("application/json", body))).isInstanceOf(ApiException.class);
    }

    @Test
    void checksMediaTypeAndActualByteLimit() {
        assertThatThrownBy(() -> reader.read(request("text/plain", "{}"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> reader.read(request("application/json", " ".repeat(1023) + "{}")))
                .isInstanceOf(ApiException.class);
        assertThat(reader.read(request("application/json; charset=UTF-8", " ".repeat(1022) + "{}"))
                .json().isObject()).isTrue();
    }

    private static MockHttpServletRequest request(String type, String body) {
        var request = new MockHttpServletRequest();
        request.setContentType(type);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
