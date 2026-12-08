package kr.co.mycheongyak.common;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiException.ApiError> handle(ApiException exception) {
        return ResponseEntity.status(exception.status()).body(exception.error());
    }
}
