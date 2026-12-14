package kr.co.mycheongyak.common.web;

import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException.ApiError;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * HTTP 응답에 오류 JSON을 직접 써 주는 공용 도구입니다.
 *
 * <h2>왜 필요한가요?</h2>
 * Security 필터({@code PersonalRequestFilter})는 Controller보다 앞에서 실행되므로, Controller에서 쓰는
 * {@code @RestControllerAdvice} 방식의 오류 처리를 사용할 수 없습니다. 그래서 필터와 {@code ApiErrorController}가
 * 같은 형식(상태 코드 + {@code no-store} + JSON 본문)으로 응답하도록 작성 로직을 이 클래스 하나에 모았습니다.
 *
 * <h2>Bean과 생성자 주입</h2>
 * {@code @Component}가 붙은 클래스는 Spring이 시작할 때 객체 하나를 만들어 보관합니다(이 객체를 Bean이라고 함).
 * 이 클래스는 생성자에서 {@code JsonMapper}(Java 객체 ↔ JSON 변환기)를 요구하고, Spring이 이미 만들어 둔
 * JsonMapper를 찾아 넣어 줍니다. 이렇게 필요한 객체를 직접 {@code new}로 만들지 않고 외부에서 받는 방식을
 * 의존성 주입(DI)이라고 합니다. 테스트에서는 {@code new ApiErrorResponse(new JsonMapper())}처럼 직접 넣어
 * Spring 없이도 검증할 수 있습니다.
 */
@Component
public class ApiErrorResponse {
    private final JsonMapper json;

    public ApiErrorResponse(JsonMapper json) {
        this.json = json;
    }

    /**
     * 오류 응답을 씁니다.
     *
     * @param response 응답 객체
     * @param status HTTP 상태 코드(예: 403)
     * @param error 본문에 쓸 {@code {code, message}}
     * @throws IOException 응답 스트림 쓰기에 실패한 경우
     */
    public void write(HttpServletResponse response, int status, ApiError error) throws IOException {
        response.setStatus(status);
        // 오류 응답도 캐시하지 않습니다. 개인 경로의 오류에 입력 흔적이 남지 않도록 하는 보안 요구사항입니다.
        response.setHeader("Cache-Control", "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), error);
    }
}
