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

/**
 * 요청 본문 읽기 단계의 형식·크기 방어를 검사합니다(내용 규칙은 GuestAnswersValidatorTest 담당).
 *
 * <ul>
 *   <li>rejectsMalformedJson: 중복 키, JSON 두 개 연속({@code {}{}}), 깨진 JSON, 빈 본문 → 400.</li>
 *   <li>checksMediaTypeAndActualByteLimit: 상한을 1024바이트로 낮춰 경계를 확인합니다.
 *       text/plain → 400, 1025바이트 → 400, 정확히 1024바이트이고 charset이 붙은 JSON → 통과.
 *       "상한 이하/초과"의 바로 양옆 값을 고르는 것이 경계값 테스트의 기본입니다.</li>
 * </ul>
 * Mock 요청 객체에는 Content-Length가 실제 본문과 같게 들어가므로, 실제 읽은 바이트 검사까지 함께 거칩니다.
 */
class GuestAnswersRequestTest {
    private final GuestAnswersRequest reader;

    GuestAnswersRequestTest() throws IOException {
        var extended = new ProfileAnswerValidator(new RequestSchemaValidator(), new ProfileCollectionPolicy(false, false),
                Clock.systemUTC());
        reader = new GuestAnswersRequest(new GuestAnswersValidator(), new StrictJsonRequest(new JsonMapper(), 1024), extended);
    }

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

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"unbornChildCount\":0}", "{\"spouse\":{\"ownsHome\":false}}",
        "{\"ownedHomes\":[{\"ownerRole\":\"SPOUSE\"}]}",
        "{\"maritalStatus\":\"MARRIED\",\"applyingWith\":\"FIANCE\"}"
    })
    void blocksExtendedInputsThatViolateCollectionOrMaritalPolicy(String body) {
        assertThatThrownBy(() -> reader.read(request("application/json", body))).isInstanceOf(ApiException.class);
    }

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
