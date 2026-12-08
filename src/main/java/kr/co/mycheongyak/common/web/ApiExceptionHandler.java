package kr.co.mycheongyak.common.web;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Controller·Service가 던진 {@link ApiException}을 HTTP 응답으로 바꾸는 공통 예외 처리기입니다.
 *
 * <h2>동작 원리</h2>
 * {@code @RestControllerAdvice}는 "모든 Controller에 공통으로 적용할 처리"를 담는 클래스라는 표시입니다.
 * 어느 Controller에서든 {@code ApiException}이 밖으로 던져지면 Spring MVC가 아래 {@code handle} 메서드를 찾아 호출합니다.
 * <pre>
 *   AnnouncementQueryService: throw ApiException.resourceNotFound()
 *     → (Controller를 거쳐 밖으로 전파)
 *     → ApiExceptionHandler.handle → 404 {"code":"RESOURCE_NOT_FOUND", ...}
 * </pre>
 * 덕분에 각 Controller에 try-catch를 반복해서 쓰지 않아도 됩니다.
 *
 * <p>이 처리기가 잡지 못하는 오류(필터에서 생긴 오류, 예상하지 못한 예외)는 {@code ApiErrorController}가 처리합니다.
 */
@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiException.ApiError> handle(ApiException exception) {
        return ResponseEntity.status(exception.status()).body(exception.error());
    }
}
