package kr.co.mycheongyak.common.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException.ApiError;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;

/**
 * Controller 바깥에서 생긴 모든 오류(404 경로 없음, 405, 406, 보안 거절, 처리되지 않은 500 등)를
 * 계약된 {@code {code, message}} JSON으로 바꾸는 "최종 오류 창구"입니다.
 *
 * <h2>왜 필요한가요?</h2>
 * {@code ApiExceptionHandler}는 Controller·Service가 던진 {@code ApiException}만 처리합니다. 하지만 오류는 그 밖에서도
 * 생깁니다. 예를 들어 없는 URL(404), 지원하지 않는 응답 형식(406), Security의 거절, DB 장애로 인한 예외는
 * Tomcat이 {@code /error}로 내부 전달(ERROR 디스패치)합니다. Spring Boot 기본 오류 페이지는 형식이 다르고
 * 경로·예외 정보가 섞일 수 있어서, 이 클래스가 그 역할을 대신합니다({@code ErrorController} 구현).
 *
 * <h2>지키는 보안 원칙</h2>
 * <ul>
 *   <li>응답에는 상태별 고정 메시지만 넣습니다. 예외 메시지·SQL·스택은 절대 넣지 않습니다
 *       ({@code ApiErrorControllerTest}가 "secret internal detail"이 새지 않는지 검사).</li>
 *   <li>500대 오류는 서버 로그에 <b>요청 메서드·경로와 예외 클래스 이름(최상위·근본 원인)만</b> 남깁니다. 예외 메시지와
 *       쿼리 문자열에는 사용자 입력이나 SQL이 들어 있을 수 있기 때문입니다. 원인 추적용 전체 스택은 Tomcat이 서버 로그에
 *       따로 남깁니다(2026-12-08 실측).</li>
 *   <li>외부에서 {@code /error}를 직접 호출하면(ERROR 디스패치가 아니면) 403으로 거절합니다.</li>
 * </ul>
 *
 * <h2>왜 같은 경로를 메서드 두 개로 나눴나요?</h2>
 * 오류는 어떤 HTTP 메서드의 요청에서든 생길 수 있어서 모두 받아야 합니다. 다만 안전한 메서드(GET 등)와
 * 데이터를 바꾸는 메서드(POST 등)를 한 매핑에 섞으면 SonarCloud가 보안 위험으로 표시하므로 둘로 나눴습니다.
 * 두 메서드의 동작은 같습니다.
 */
@RestController
class ApiErrorController implements ErrorController {
    private static final System.Logger LOG = System.getLogger(ApiErrorController.class.getName());
    private final ApiErrorResponse errors;

    ApiErrorController(ApiErrorResponse errors) {
        this.errors = errors;
    }

    /** 안전한 메서드(GET·HEAD·OPTIONS) 요청에서 생긴 오류를 처리합니다. */
    @RequestMapping(path = "/error", method = {RequestMethod.GET, RequestMethod.HEAD, RequestMethod.OPTIONS})
    void safeError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        render(request, response);
    }

    /** 데이터를 바꾸는 메서드(POST·PUT·DELETE·PATCH) 요청에서 생긴 오류를 처리합니다. */
    @RequestMapping(path = "/error", method = {
            RequestMethod.POST, RequestMethod.PUT, RequestMethod.DELETE, RequestMethod.PATCH
    })
    void unsafeError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        render(request, response);
    }

    /**
     * 원인 사슬(cause)의 맨 끝 예외를 돌려줍니다. Spring·Hibernate가 DB 예외를 여러 겹으로 감싸므로, 로그에는 가장 안쪽 타입이 필요합니다.
     * 순환 참조가 있어도 멈추도록 이미 지나온 예외는 다시 따라가지 않습니다.
     */
    private static Throwable rootCause(Throwable error) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        var current = error;
        while (current.getCause() != null && seen.add(current)) {
            current = current.getCause();
        }
        return current;
    }

    /**
     * 원래 상태 코드를 읽어 계약된 오류 코드로 바꿉니다.
     *
     * <pre>
     *   400 → INVALID_REQUEST        403 → FORBIDDEN            404 → RESOURCE_NOT_FOUND
     *   405 → METHOD_NOT_ALLOWED     406 → NOT_ACCEPTABLE       415 → UNSUPPORTED_MEDIA_TYPE
     *   500~599 → INTERNAL_ERROR     그 밖의 4xx → INVALID_REQUEST
     *   상태가 없거나 400~599 밖 → 500 INTERNAL_ERROR (모르는 상황은 안전하게 서버 오류로 취급)
     * </pre>
     */
    private void render(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // 사용자가 브라우저에서 /error를 직접 연 경우: 내부 전달이 아니므로 거절합니다.
        if (request.getDispatcherType() != DispatcherType.ERROR) {
            errors.write(response, 403, new ApiError("FORBIDDEN", "접근이 허용되지 않습니다."));
            return;
        }
        // Tomcat이 내부 전달할 때 원래 상태 코드를 요청 속성에 담아 줍니다.
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer original
                && original >= 400 && original < 600 ? original : 500;
        if (status >= 500 && request.getAttribute(RequestDispatcher.ERROR_EXCEPTION) instanceof Throwable cause) {
            // 메시지(cause.getMessage())와 쿼리 문자열은 일부러 기록하지 않습니다. 개인정보·SQL이 섞일 수 있기 때문입니다.
            // 요청 메서드·경로는 어느 요청이 실패했는지, 근본 원인 타입은 왜 실패했는지(예: DB 대기 초과)를 알려 줍니다.
            LOG.log(System.Logger.Level.ERROR, "Request {0} {1} failed with {2} (root cause {3})",
                    request.getMethod(), request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI),
                    cause.getClass().getName(), rootCause(cause).getClass().getName());
        }
        // switch 식(Java 14+): 각 case가 값을 바로 돌려주는 문법입니다. default는 위에 정의하지 않은 모든 상태입니다.
        errors.write(response, status, switch (status) {
            case 400 -> new ApiError("INVALID_REQUEST", "요청 형식 또는 값이 올바르지 않습니다.");
            case 403 -> new ApiError("FORBIDDEN", "접근이 허용되지 않습니다.");
            case 404 -> new ApiError("RESOURCE_NOT_FOUND", "요청한 리소스를 찾을 수 없습니다.");
            case 405 -> new ApiError("METHOD_NOT_ALLOWED", "허용되지 않은 HTTP 메서드입니다.");
            case 406 -> new ApiError("NOT_ACCEPTABLE", "요청한 응답 형식을 제공할 수 없습니다.");
            case 415 -> new ApiError("UNSUPPORTED_MEDIA_TYPE", "지원하지 않는 요청 형식입니다.");
            default -> status >= 500
                    ? new ApiError("INTERNAL_ERROR", "요청을 처리하는 중 문제가 발생했습니다.")
                    : new ApiError("INVALID_REQUEST", "요청을 처리할 수 없습니다.");
        });
    }
}
