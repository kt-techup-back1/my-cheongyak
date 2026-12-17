package kr.co.mycheongyak.member.profile.web;

import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.DraftImport;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.ImportResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 초안 이관 결과에 따라 응답 쿠키가 달라지는 HTTP 변환을 확인합니다. */
class MemberProfileControllerTest {
    private static final JsonMapper JSON = new JsonMapper();

    /** 처음 이관에 성공한 응답은 임시 초안 쿠키를 지우고, 재전송 응답은 정해진 시나리오대로 처리하는지 확인합니다(S07). */
    @ParameterizedTest(name = "{0}")
    @MethodSource("successfulImports")
    void importOutcomeControlsCookieHeader(String scenarioId, JsonNode scenario) throws IOException {
        var profiles = mock(MemberProfileService.class);
        var controller = new MemberProfileController(profiles, new StrictJsonRequest(JSON, 1024),
                mock(ProfileAnswerValidator.class), new RequestSchemaValidator(), JSON);
        var member = new AuthenticatedMember(1L, AuthenticatedMember.MemberRole.USER, java.util.UUID.randomUUID());
        var key = UUID.randomUUID();
        var requestBody = scenario.path("body");
        String cookie = scenario.path("draftExists").asBoolean() ? "fixture" : null;
        var revision = requestBody.path("revision");
        var input = new DraftImport(requestBody.path("overwriteExisting").asBoolean(), revision.isNull()
                || revision.isMissingNode() ? null : revision.longValue());
        var profile = JSON.createObjectNode().put("revision", scenario.path("expected").path("profileRevisionAfter").asInt(1));
        boolean expires = scenario.path("expected").path("expireCookie").asBoolean();
        when(profiles.importDraft(member.memberId(), key, input, cookie)).thenReturn(new ImportResult(profile, expires));
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.setContent(JSON.writeValueAsBytes(requestBody));

        var response = controller.importGuestDraft(member, key.toString(), cookie, request);

        assertThat(response.getStatusCode().value()).as(scenarioId).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(profile);
        if (expires) {
            assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                    .startsWith("mycheongyak_draft=;").contains("Max-Age=0", "Path=/api/v1", "Secure", "HttpOnly", "SameSite=Lax");
        } else {
            assertThat(response.getHeaders().containsHeader(HttpHeaders.SET_COOKIE)).isFalse();
        }
    }

    static Stream<Arguments> successfulImports() throws IOException {
        try (var input = MemberProfileControllerTest.class.getResourceAsStream("/fixtures/s07-profile-import.json")) {
            return JSON.readTree(input).path("scenarios").valueStream()
                    .filter(scenario -> scenario.path("expected").path("status").asInt() == 200)
                    .map(scenario -> Arguments.of(scenario.path("id").asString(), scenario));
        }
    }
}
