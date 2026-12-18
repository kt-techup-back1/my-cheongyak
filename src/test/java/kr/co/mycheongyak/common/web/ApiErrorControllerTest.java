package kr.co.mycheongyak.common.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.ArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.assertj.core.api.Assertions.assertThat;

/** 공통 오류 처리({@code /error})가 상태 코드를 공개 오류 코드로 바꾸고 내부 정보를 숨기는지 검사합니다. 실패하면 ApiErrorController의 상태 표를 봅니다. */
class ApiErrorControllerTest {
    private final JsonMapper json = new JsonMapper();
    private final ApiErrorController controller = new ApiErrorController(new ApiErrorResponse(json));

    /** 사용자가 /error를 직접 호출하면 403인지 확인합니다. */
    @Test
    void rejectsNonErrorDirectDispatch() throws Exception {
        var request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.REQUEST);
        var response = new MockHttpServletResponse();

        controller.safeError(request, response);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(json.readTree(response.getContentAsByteArray()).path("code").asString()).isEqualTo("FORBIDDEN");
    }

    /** 상태 코드마다 정해진 오류 코드를 주고, 응답에 예외 메시지·클래스 이름이 새지 않는지 확인합니다. */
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

    /** 500 로그에 메서드·경로·원인 종류는 남고, 예외 메시지와 쿼리(입력값)는 남지 않는지 확인합니다. */
    @Test
    void logsRequestAndRootCauseTypeWithoutMessageOrQuery() throws Exception {
        var line = logOf(new IllegalStateException("wrapper secret",
                new IllegalArgumentException("middle", new SQLTimeoutException("secret sql detail"))),
                "name=secret-input");

        assertThat(line).contains("POST", "/api/v1/guest/draft",
                "java.lang.IllegalStateException", "java.sql.SQLTimeoutException");
        assertThat(line).doesNotContain("secret", "name=");
    }

    /** DB 오류 로그에 SQLState와 이 앱의 호출 위치만 남고 DB 메시지는 남지 않는지 확인합니다(#104). */
    @Test
    void logsSqlStateAndApplicationFramesWithoutAnyMessage() throws Exception {
        var line = logOf(new IllegalStateException("wrapper secret",
                new SQLException("secret db message, constraint uk_secret", "23505")), null);

        assertThat(line).contains("SQLState 23505");
        // 이 테스트 메서드가 던진 예외라서 스택에 이 클래스의 프레임이 있습니다. 메서드 이름과 줄 번호만 남습니다.
        assertThat(line).containsPattern(
                "at kr\\.co\\.mycheongyak\\.common\\.web\\.ApiErrorControllerTest\\.logsSqlStateAndApplicationFramesWithoutAnyMessage"
                        + "\\(ApiErrorControllerTest\\.java:\\d+\\)");
        assertThat(line).doesNotContain("secret", "uk_secret", "wrapper");
    }

    /** DB 오류가 아니면 원인 종류만 남기고, 호출 위치 줄 수를 제한해 로그가 끝없이 길어지지 않는지 확인합니다. */
    @Test
    void omitsSqlStateWhenAbsentAndBoundsFrames() throws Exception {
        var line = logOf(deepFailure(40), null);

        assertThat(line).contains("(root cause java.lang.IllegalStateException)").doesNotContain("SQLState");
        assertThat(line.lines().filter(row -> row.trim().startsWith("at kr.co.mycheongyak.")).count())
                .isBetween(1L, 10L);
    }

    private static IllegalStateException deepFailure(int depth) {
        return depth == 0 ? new IllegalStateException("deep secret") : deepFailure(depth - 1);
    }

    /** 500 오류를 처리해 컨트롤러가 남긴 로그 한 건(여러 줄 가능)을 돌려줍니다. */
    private String logOf(Throwable error, String query) throws Exception {
        var records = new ArrayList<LogRecord>();
        var handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        // System.Logger는 기본적으로 java.util.logging으로 이어지므로 같은 이름의 JUL 로거에 붙여 기록을 받습니다.
        var logger = Logger.getLogger(ApiErrorController.class.getName());
        logger.addHandler(handler);
        try {
            var request = new MockHttpServletRequest("POST", "/error");
            request.setDispatcherType(DispatcherType.ERROR);
            request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
            request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/guest/draft");
            request.setQueryString(query);
            request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, error);

            controller.unsafeError(request, new MockHttpServletResponse());
        } finally {
            logger.removeHandler(handler);
        }
        assertThat(records).singleElement();
        return new SimpleFormatter().formatMessage(records.get(0));
    }

    /** 예외 원인이 서로를 가리켜도 무한 반복에 빠지지 않는지 확인합니다. */
    @Test
    void logsEvenWhenCauseChainIsCircular() throws Exception {
        var first = new IllegalStateException("a");
        var second = new IllegalArgumentException("b", first);
        first.initCause(second);
        var request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, first);
        var response = new MockHttpServletResponse();

        controller.safeError(request, response);

        assertThat(response.getStatus()).isEqualTo(500);
    }

    /** 상태 코드가 없거나 이상하면 500 INTERNAL_ERROR로 응답하는지 확인합니다. */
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
