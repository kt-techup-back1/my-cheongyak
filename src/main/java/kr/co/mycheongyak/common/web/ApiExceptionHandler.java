package kr.co.mycheongyak.common.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ratelimit.RateLimitExceeded;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;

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

    @ExceptionHandler(RateLimitExceeded.class)
    ResponseEntity<ApiException.ApiError> handleRateLimit(RateLimitExceeded exception) {
        return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(exception.retryAfterSeconds()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(exception.error());
    }

    /**
     * 트랜잭션을 열지 못한 DB 장애(예: 연결이 끊김)를 500으로 처리합니다(#113).
     *
     * <p>Spring MVC는 원인 사슬에 {@code EOFException}이 있으면 "클라이언트가 연결을 끊었다"고 보고 예외를 삼킨 채 빈 본문의
     * 200을 돌려줍니다. PostgreSQL 연결이 닫히면 JDBC가 {@code EOFException}을 던지는데, Spring은 {@code DataAccessException}만
     * 이 판정에서 제외하고 {@code TransactionException}은 제외하지 않아 DB 장애가 성공처럼 보였습니다.
     * 여기서 {@code sendError(500)}으로 직접 마무리하면 Tomcat이 {@code /error}로 전달해 {@code ApiErrorController}가
     * 다른 500과 같은 JSON·로그를 만듭니다. 로그에 원인을 남길 수 있도록 원래 예외를 요청 속성에 둡니다.
     */
    @ExceptionHandler(TransactionException.class)
    void handleTransactionFailure(TransactionException exception, HttpServletRequest request,
                                  HttpServletResponse response) throws IOException {
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, exception);
        response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
    }
}
