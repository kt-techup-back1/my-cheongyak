package kr.co.mycheongyak.common.web;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.EOFException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * DB 연결이 끊겨 근본 원인이 {@link EOFException}인 예외도 200이 아닌 500 오류 디스패치로 이어지는지 검사합니다(#113).
 *
 * <p>배경: Spring MVC는 원인 사슬에 EOFException이 있으면 "클라이언트가 연결을 끊었다"고 보고 예외를 조용히 삼킨 채
 * 빈 본문의 200을 돌려줍니다. PostgreSQL 연결이 서버 쪽에서 닫히면 JDBC가 EOFException을 던지므로, 처리하지 않으면
 * DB 장애가 성공처럼 보입니다.
 *
 * <p>Given DB 연결 끊김 예외를 던지는 Controller → When 요청 → Then 500으로 응답하고, {@code /error}가 로그에 쓸 수 있도록
 * 원래 예외를 요청 속성에 남긴다.
 */
class ApiExceptionHandlerTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @Test
    void reportsDatabaseDisconnectAsServerError() throws Exception {
        var result = mvc.perform(get("/transaction")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(500);
        assertThat(result.getRequest().getAttribute(RequestDispatcher.ERROR_EXCEPTION))
                .isInstanceOf(CannotCreateTransactionException.class);
    }

    @RestController
    static class FailingController {
        @GetMapping("/transaction")
        String transaction() {
            throw new CannotCreateTransactionException("open failed", new EOFException());
        }
    }
}
