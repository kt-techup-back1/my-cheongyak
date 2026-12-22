package kr.co.mycheongyak.integration.mail;

import java.net.SocketTimeoutException;

import kr.co.mycheongyak.common.integration.TransactionalMailSender.Accepted;
import kr.co.mycheongyak.common.integration.TransactionalMailSender.Failure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.http.client.MockClientHttpRequest;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class ResendMailSenderTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final ResendMailSender sender = new ResendMailSender(builder.build(), "stub", "origin");

    @Test
    void acceptsOnlyWithProviderId() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(header("Idempotency-Key", "event/1"))
                .andExpect(request -> assertTrue("Bearer stub".equals(request.getHeaders().getFirst("Authorization"))))
                .andExpect(request -> {
                    var payload = new JsonMapper().readTree(((MockClientHttpRequest) request).getBodyAsBytes());
                    assertTrue("origin".equals(payload.path("from").stringValue()));
                    assertTrue("target".equals(payload.path("to").path(0).stringValue()));
                    assertTrue("title".equals(payload.path("subject").stringValue()));
                    assertTrue("content".equals(payload.path("text").stringValue()));
                })
                .andRespond(withStatus(HttpStatusCode.valueOf(200)).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"abc-123\"}"));
        assertEquals(new Accepted("abc-123"), sender.send("event/1", "target", "title", "content"));
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({
            "400,{},PERMANENT_FAILURE", "401,{},PERMANENT_FAILURE", "403,{},PERMANENT_FAILURE",
            "422,{},PERMANENT_FAILURE", "429,{},RETRYABLE_FAILURE",
            "409,{\"name\":\"invalid_idempotent_request\"},IDEMPOTENCY_PAYLOAD_CONFLICT",
            "409,{\"name\":\"concurrent_idempotent_requests\"},CONCURRENT_IDEMPOTENT_REQUEST",
            "409,{},ACCEPTANCE_UNKNOWN", "500,{},ACCEPTANCE_UNKNOWN", "503,{},ACCEPTANCE_UNKNOWN",
            "408,{},ACCEPTANCE_UNKNOWN", "200,{},ACCEPTANCE_UNKNOWN", "200,broken,ACCEPTANCE_UNKNOWN",
            "200,{\"id\":123},ACCEPTANCE_UNKNOWN", "200,{\"id\":\"bad id\"},ACCEPTANCE_UNKNOWN",
            "202,{\"id\":\"abc\"},ACCEPTANCE_UNKNOWN", "204,'',ACCEPTANCE_UNKNOWN"
    })
    void classifiesResponse(int status, String body, Failure expected) {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatusCode.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                        .body(body));
        assertEquals(expected, sender.send("key", "target", "title", "content"));
        server.verify();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void malformedResponseStaysPrivate(CapturedOutput output) {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatusCode.valueOf(200)).body("private-response"));
        assertEquals(Failure.ACCEPTANCE_UNKNOWN, sender.send("key", "private-target", "private-title", "private-body"));
        String logs = output.getAll();
        assertFalse(logs.contains("private-") || logs.contains("Bearer stub"));
    }

    @Test
    void timeoutLeavesAcceptanceUnknown() {
        server.expect(requestTo("https://api.resend.com/emails")).andRespond(request -> {
            throw new SocketTimeoutException();
        });
        assertEquals(Failure.ACCEPTANCE_UNKNOWN, sender.send("key", "target", "title", "content"));
        server.verify();
    }

    @Test
    void rejectsInvalidKeysBeforeHttp() {
        for (String key : new String[] {"", "a\nb", "x".repeat(257)}) {
            assertEquals(Failure.PERMANENT_FAILURE, sender.send(key, "target", "title", "content"));
        }
    }
}
