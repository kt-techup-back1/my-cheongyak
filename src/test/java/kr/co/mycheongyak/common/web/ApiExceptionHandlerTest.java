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
 * DB 연결 끊김이 성공(200)처럼 보이지 않는지 검사합니다(#113).
 * <p>Spring MVC는 원인에 {@link EOFException}이 있으면 "사용자가 연결을 끊었다"고 보고 빈 200을 돌려줍니다.
 * DB가 연결을 닫아도 같은 예외가 나므로, 500으로 처리하고 원래 예외를 로그용 요청 속성에 남겨야 합니다.
 */
class ApiExceptionHandlerTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new ApiExceptionHandler()).build();

    /** DB 연결이 끊겼을 때 빈 200이 아니라 500이 나가는지 확인합니다(#113). */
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
