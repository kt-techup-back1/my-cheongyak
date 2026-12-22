package kr.co.mycheongyak.integration.mail;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class ResendMailSender implements TransactionalMailSender {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    private final RestClient client;
    private final String apiKey;
    private final String from;

    ResendMailSender(RestClient client, String apiKey, String from) {
        this.client = client;
        this.apiKey = apiKey;
        this.from = from;
    }

    @Override
    public Result send(String idempotencyKey, String recipient, String subject, String message) {
        if (apiKey.isBlank() || from.isBlank()
                || idempotencyKey == null || !idempotencyKey.matches("[!-~]{1,256}")
                || recipient == null || recipient.isBlank() || subject == null || message == null) {
            return Failure.PERMANENT_FAILURE;
        }
        try {
            byte[] body = JSON.writeValueAsBytes(Map.of("from", from, "to", List.of(recipient),
                    "subject", subject, "text", message));
            return client.post().uri("https://api.resend.com/emails")
                    .headers(headers -> headers.setBearerAuth(apiKey))
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, response) -> classify(response));
        } catch (RestClientException | JacksonException | IllegalArgumentException ex) {
            // 전송 이후의 예외에는 요청·응답 원문이 포함될 수 있어 기록하지 않는다.
            return Failure.ACCEPTANCE_UNKNOWN;
        }
    }

    private Result classify(ClientHttpResponse response) throws IOException {
        // 200과 유효한 ID는 공급자 접수만 의미한다. 5xx도 접수 후 발생할 수 있다.
        return switch (response.getStatusCode().value()) {
            case 200 -> accepted(JSON.readTree(response.getBody()));
            case 400, 401, 403, 404, 405, 413, 415, 422 -> Failure.PERMANENT_FAILURE;
            case 429 -> Failure.RETRYABLE_FAILURE;
            case 409 -> switch (JSON.readTree(response.getBody()).path("name").asString("")) {
                case "concurrent_idempotent_requests" -> Failure.CONCURRENT_IDEMPOTENT_REQUEST;
                case "invalid_idempotent_request" -> Failure.IDEMPOTENCY_PAYLOAD_CONFLICT;
                default -> Failure.ACCEPTANCE_UNKNOWN;
            };
            default -> Failure.ACCEPTANCE_UNKNOWN;
        };
    }

    private Result accepted(JsonNode response) {
        JsonNode id = response.path("id");
        if (!id.isString() || response.has("error")) {
            return Failure.ACCEPTANCE_UNKNOWN;
        }
        return new Accepted(id.stringValue());
    }
}
