package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 개인 정보 경로의 필터가 Origin 헤더 값 "null"을 어떤 설정에서도 허용하지 않는지 검사합니다.
 * <p>브라우저는 파일로 연 페이지 등 출처를 알 수 없을 때 "null"을 보냅니다. 이를 허용하면 그런 페이지가 비회원 초안을 바꿀 수 있습니다.
 * <p>Spring 없이 필터 하나만 실행합니다. 생성자의 {@code request -> true} 두 개는 "개인 경로이다", "임시 답변 경로이다"로, {@code true}는 "이 환경에서 열었다"로 고정한 것입니다.
 */
class PersonalRequestFilterTest {
    /** 허용 주소를 실수로 "null"로 설정해도, 출처를 알 수 없는 페이지의 요청은 403인지 확인합니다. */
    @Test
    void anOpaqueOriginCannotBeAllowedEvenByInvalidConfiguration() throws Exception {
        var json = new JsonMapper();
        var filter = new PersonalRequestFilter(request -> true, request -> true, true, "null",
                new ApiErrorResponse(json));
        var request = new MockHttpServletRequest("POST", "/api/v1/guest/draft");
        request.addHeader("Origin", "null");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(json.readTree(response.getContentAsByteArray()).path("code").asString())
                .isEqualTo("REQUEST_ORIGIN_REJECTED");
        assertThat(chain.getRequest()).isNull();
    }
}
