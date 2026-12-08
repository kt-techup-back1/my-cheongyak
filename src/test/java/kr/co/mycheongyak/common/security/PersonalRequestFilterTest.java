package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 개인 경로 필터가 브라우저의 불투명 Origin {@code "null"}을 어떤 설정에서도 허용하지 않는지 검사합니다.
 *
 * <h2>왜 필요한가요?</h2>
 * 샌드박스 iframe·파일 열기 등에서 브라우저는 Origin 헤더에 문자 그대로 "null"을 보냅니다. 누군가 실수로 허용 Origin 설정을
 * "null"로 적으면, 출처를 알 수 없는 페이지가 비회원 초안을 바꿀 수 있게 됩니다.
 *
 * <p>Given 허용 Origin 설정을 일부러 "null"로 잘못 준 필터 → When Origin: null인 POST →
 * Then 403 REQUEST_ORIGIN_REJECTED, 그리고 다음 필터·Controller로 요청이 넘어가지 않음({@code chain.getRequest()}가 null).
 *
 * <p>Spring 없이 Mock 요청·응답 객체로 필터 하나만 실행하는 단위 테스트입니다. 생성자의 {@code request -> true} 두 개는
 * "개인 경로이다", "개발 프로필이다"를 고정한 가짜 판단 함수입니다.
 * 1차 감사 Mutation M8("null" 허용으로 바꾸기)은 이 테스트가 없을 때 살아남았고, 지금은 {@code expected 403 but was 200}으로 잡힙니다.
 */
class PersonalRequestFilterTest {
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
