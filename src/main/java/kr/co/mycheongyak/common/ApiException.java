package kr.co.mycheongyak.common;

import org.springframework.http.HttpStatus;

public final class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException invalidRequest() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "요청 형식 또는 값이 올바르지 않습니다.");
    }

    public static ApiException invalidOrigin() {
        return new ApiException(HttpStatus.FORBIDDEN, "REQUEST_ORIGIN_REJECTED", "허용되지 않은 요청 출처입니다.");
    }

    public static ApiException resourceNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "요청한 공고 또는 공급 방식을 찾을 수 없습니다.");
    }

    public static ApiException notImplemented() {
        return new ApiException(HttpStatus.NOT_IMPLEMENTED, "NOT_IMPLEMENTED", "아직 구현되지 않은 기능입니다.");
    }

    public HttpStatus status() {
        return status;
    }

    public ApiError error() {
        return new ApiError(code, getMessage());
    }

    public record ApiError(String code, String message) { }
}
