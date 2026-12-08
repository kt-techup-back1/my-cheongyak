package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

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
