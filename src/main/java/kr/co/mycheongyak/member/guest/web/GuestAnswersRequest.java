package kr.co.mycheongyak.member.guest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * 초안 API의 요청 본문을 안전하게 읽어 {@link GuestAnswers}로 바꾸는 도우미입니다.
 *
 * <h2>왜 {@code @RequestBody}를 쓰지 않나요?</h2>
 * 일반 자동 변환은 같은 키가 두 번 나오면 뒤의 값으로 덮어쓰고, JSON 뒤에 붙은 쓰레기 문자도 무시할 수 있습니다.
 * 개인 답변은 자격 판정 입력이라 애매한 본문을 조용히 받아들이면 안 되므로 직접 엄격하게 읽습니다.
 *
 * <h2>검사 순서</h2>
 * <ol>
 *   <li>Content-Type이 JSON인지 확인(예: text/plain → 400).</li>
 *   <li>크기 상한({@code my-cheongyak.max-json-bytes}, 기본 16384바이트) 확인. 헤더 값과 실제 읽은 바이트를 모두 봅니다.
 *       상한보다 1바이트 더 읽어 보는 이유는, 헤더가 없거나 거짓이어도 초과 여부를 알아내기 위해서입니다.</li>
 *   <li>중복 키(STRICT_DUPLICATE_DETECTION)·뒤에 붙은 내용(FAIL_ON_TRAILING_TOKENS)이 있으면 400.</li>
 *   <li>{@link GuestAnswersValidator}로 내용 규칙 검사.</li>
 * </ol>
 * 컨트롤러는 501을 던지기 전에 이 메서드를 먼저 부릅니다. 그래서 기능이 구현되기 전에도 잘못된 입력은 400으로 거절되고,
 * 입력 계약을 {@code GuestAnswersRequestTest}와 통합 테스트로 검증할 수 있습니다.
 */
@Component
class GuestAnswersRequest {
    private final GuestAnswersValidator validator;
    private final JsonMapper json;
    private final int limit;

    GuestAnswersRequest(GuestAnswersValidator validator, JsonMapper json,
                        @Value("${my-cheongyak.max-json-bytes}") int limit) {
        this.validator = validator;
        // 공용 JsonMapper 설정은 그대로 두고, 이 요청용 복사본에만 엄격 옵션을 켭니다.
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        this.limit = limit;
    }

    /**
     * @param request 초안 생성·교체 요청
     * @return 검증된 답변
     * @throws ApiException 형식·크기·내용 위반 시 400. 파싱 중 어떤 예외든 400으로 통일해 내부 정보를 드러내지 않습니다
     */
    GuestAnswers read(HttpServletRequest request) {
        try {
            String type = request.getContentType();
            if (type == null || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(type))
                    || request.getContentLengthLong() > limit) {
                throw ApiException.invalidRequest();
            }
            byte[] body = request.getInputStream().readNBytes(limit + 1);
            if (body.length == 0 || body.length > limit) {
                throw ApiException.invalidRequest();
            }
            return validator.validate(json.readTree(body));
        } catch (IOException | IllegalArgumentException | JacksonException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
