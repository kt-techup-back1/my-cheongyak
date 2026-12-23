package kr.co.mycheongyak.integration.mail;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;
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
    private final boolean configured;
    private final String apiKey;
    private final String from;

    ResendMailSender(RestClient client, String apiKey, String from) {
        this.client = client;
        this.apiKey = apiKey.strip();
        this.from = from.strip();
        this.configured = this.apiKey.matches("re_[A-Za-z0-9_-]+") && validSender(this.from);
    }

    @Override
    public Result send(String idempotencyKey, String recipient, String subject, String message) {
        if (!configured
                || idempotencyKey == null || !idempotencyKey.matches("[!-~]{1,256}")
                || recipient == null || recipient.isBlank()
                || subject == null || subject.isBlank() || message == null || message.isBlank()) {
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
        } catch (ResourceAccessException ex) {
            return connectionFailed(ex) ? Failure.RETRYABLE_FAILURE : Failure.ACCEPTANCE_UNKNOWN;
        } catch (RestClientException | JacksonException | IllegalArgumentException ex) {
            // 전송 이후의 예외에는 요청·응답 원문이 포함될 수 있어 기록하지 않는다.
            return Failure.ACCEPTANCE_UNKNOWN;
        }
    }

    private static boolean validSender(String sender) {
        if (sender.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        String address = sender;
        int bracket = sender.indexOf('<');
        if (bracket >= 0) {
            if (!sender.endsWith(">") || !sender.substring(0, bracket).matches("[^<>,@]+")) {
                return false;
            }
            address = sender.substring(bracket + 1, sender.length() - 1);
        }
        return validAddress(address);
    }

    private static boolean validAddress(String address) {
        int at = address.indexOf('@');
        if (at < 1 || at > 64 || address.length() > 254) {
            return false;
        }
        String local = address.substring(0, at);
        String domain = address.substring(at + 1);
        if (local.startsWith(".") || local.endsWith(".") || local.contains("..")
                || !local.matches("[A-Za-z0-9.!#$%&'*+/=?^_{}|~-]+") || !domain.contains(".")) {
            return false;
        }
        return validDomain(domain);
    }

    private static boolean validDomain(String domain) {
        for (String label : domain.split("\\.", -1)) {
            if (!label.matches("[A-Za-z0-9-]{1,63}") || label.startsWith("-") || label.endsWith("-")) {
                return false;
            }
        }
        return true;
    }

    // 메시지 문자열로 연결·읽기 타임아웃을 추측하지 않는다.
    private static boolean connectionFailed(ResourceAccessException ex) {
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException
                    || cause instanceof UnknownHostException || cause instanceof NoRouteToHostException) {
                return true;
            }
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return false;
            }
        }
        return false;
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
