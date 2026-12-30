package kr.co.mycheongyak.member.guest.web;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 요청 본문을 읽는 단계의 형식·크기 검사를 확인합니다. 답변 내용 규칙은 {@code GuestAnswersValidatorTest}가 봅니다. */
class GuestAnswersRequestTest {
    private final GuestAnswersRequest reader;

    GuestAnswersRequestTest() throws IOException {
        var extended = new ProfileAnswerValidator(new RequestSchemaValidator(), new ProfileCollectionPolicy(false, false),
                Clock.systemUTC());
        reader = new GuestAnswersRequest(new GuestAnswersValidator(Clock.systemUTC()), new StrictJsonRequest(new JsonMapper(), 1024), extended);
    }

    /** 같은 항목이 두 번 있거나 깨진 JSON, 빈 본문은 거절하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"birthDate\":null,\"birthDate\":null}", "{}{}", "{", "", " "})
    void rejectsMalformedJson(String body) {
        assertThatThrownBy(() -> reader.read(request("application/json", body))).isInstanceOf(ApiException.class);
    }

    /** JSON이 아닌 형식은 거절하고, 크기 상한은 1바이트 차이까지 정확한지 확인합니다. */
    @Test
    void checksMediaTypeAndActualByteLimit() {
        assertThatThrownBy(() -> reader.read(request("text/plain", "{}"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> reader.read(request("application/json", " ".repeat(1023) + "{}")))
                .isInstanceOf(ApiException.class);
        assertThat(reader.read(request("application/json; charset=UTF-8", " ".repeat(1022) + "{}"))
                .json().isObject()).isTrue();
    }

    /** 수집을 끈 가족 정보나 혼인 상태와 안 맞는 입력은 거절하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {
        "{\"unbornChildCount\":0}", "{\"spouse\":{\"ownsHome\":false}}",
        "{\"ownedHomes\":[{\"ownerRole\":\"SPOUSE\"}]}",
        "{\"maritalStatus\":\"MARRIED\",\"applyingWith\":\"FIANCE\"}"
    })
    void blocksExtendedInputsThatViolateCollectionOrMaritalPolicy(String body) {
        assertThatThrownBy(() -> reader.read(request("application/json", body))).isInstanceOf(ApiException.class);
    }

    /** 가족 정보 수집이 꺼져 있어도 본인 주택 정보는 받는지 확인합니다. */
    @Test
    void acceptsApprovedOwnedHomeCodesWithCollectionOffForSelf() {
        var body = """
                {"ownedHomes":[{"ownerRole":"APPLICANT","assetKind":"HOUSE","housingKind":"MULTI_USER"}]}
                """;
        assertThat(reader.read(request("application/json", body)).json().path("ownedHomes").size()).isEqualTo(1);
    }

    private static MockHttpServletRequest request(String type, String body) {
        var request = new MockHttpServletRequest();
        request.setContentType(type);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
