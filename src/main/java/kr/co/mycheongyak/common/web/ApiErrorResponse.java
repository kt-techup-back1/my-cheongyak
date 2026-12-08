package kr.co.mycheongyak.common.web;

import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException.ApiError;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

@Component
public class ApiErrorResponse {
    private final JsonMapper json;

    public ApiErrorResponse(JsonMapper json) {
        this.json = json;
    }

    public void write(HttpServletResponse response, int status, ApiError error) throws IOException {
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), error);
    }
}
