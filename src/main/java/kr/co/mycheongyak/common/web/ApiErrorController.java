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

@RestController
class ApiErrorController implements ErrorController {
    private static final System.Logger LOG = System.getLogger(ApiErrorController.class.getName());
    private final ApiErrorResponse errors;

    ApiErrorController(ApiErrorResponse errors) {
        this.errors = errors;
    }

    @RequestMapping(path = "/error", method = {RequestMethod.GET, RequestMethod.HEAD, RequestMethod.OPTIONS})
    void safeError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        render(request, response);
    }

    @RequestMapping(path = "/error", method = {
            RequestMethod.POST, RequestMethod.PUT, RequestMethod.DELETE, RequestMethod.PATCH
    })
    void unsafeError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        render(request, response);
    }

    private void render(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getDispatcherType() != DispatcherType.ERROR) {
            errors.write(response, 403, new ApiError("FORBIDDEN", "접근이 허용되지 않습니다."));
            return;
        }
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer original
                && original >= 400 && original < 600 ? original : 500;
        if (status >= 500 && request.getAttribute(RequestDispatcher.ERROR_EXCEPTION) instanceof Throwable cause) {
            LOG.log(System.Logger.Level.ERROR, "Request failed with exception type {0}", cause.getClass().getName());
        }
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
