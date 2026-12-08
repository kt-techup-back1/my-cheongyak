package kr.co.mycheongyak.common.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorControllerTest {
    private final JsonMapper json = new JsonMapper();
    private final ApiErrorController controller = new ApiErrorController(new ApiErrorResponse(json));

    @Test
    void rejectsNonErrorDirectDispatch() throws Exception {
        var request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.REQUEST);
        var response = new MockHttpServletResponse();

        controller.safeError(request, response);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(json.readTree(response.getContentAsByteArray()).path("code").asString()).isEqualTo("FORBIDDEN");
    }

    @ParameterizedTest
    @CsvSource({
            "400, INVALID_REQUEST",
            "403, FORBIDDEN",
            "404, RESOURCE_NOT_FOUND",
            "405, METHOD_NOT_ALLOWED",
            "406, NOT_ACCEPTABLE",
            "415, UNSUPPORTED_MEDIA_TYPE",
            "422, INVALID_REQUEST",
            "503, INTERNAL_ERROR"
    })
    void mapsErrorStatusCodesWithoutLeakingDetails(int status, String code) throws Exception {
        var request = new MockHttpServletRequest("POST", "/error");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("secret internal detail"));
        var response = new MockHttpServletResponse();

        controller.unsafeError(request, response);

        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        var body = response.getContentAsString();
        assertThat(body).doesNotContain("secret internal detail", "IllegalStateException");
        assertThat(json.readTree(body).path("code").asString()).isEqualTo(code);
    }

    @Test
    void fallsBackToInternalErrorWhenStatusMissingOrOutOfRange() throws Exception {
        var request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 200);
        var response = new MockHttpServletResponse();

        controller.safeError(request, response);

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(json.readTree(response.getContentAsByteArray()).path("code").asString())
                .isEqualTo("INTERNAL_ERROR");
    }
}
