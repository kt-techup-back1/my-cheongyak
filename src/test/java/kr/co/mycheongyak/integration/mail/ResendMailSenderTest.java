package kr.co.mycheongyak.integration.mail;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;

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
    private final RestClient client = builder.build();
    private final ResendMailSender sender = new ResendMailSender(client, " re_stub ", " origin@example.invalid ");

    @Test
    void acceptsOnlyWithProviderId() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(header("Idempotency-Key", "event/1"))
                .andExpect(request -> assertTrue("Bearer re_stub".equals(request.getHeaders().getFirst("Authorization"))))
                .andExpect(request -> {
                    var payload = new JsonMapper().readTree(((MockClientHttpRequest) request).getBodyAsBytes());
                    assertTrue("origin@example.invalid".equals(payload.path("from").stringValue()));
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
        assertFalse(logs.contains("private-") || logs.contains("Bearer re_stub"));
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
    void retriesOnlyKnownConnectionFailures() {
        for (IOException failure : List.of(new ConnectException(), new UnknownHostException(),
                new NoRouteToHostException(), new HttpConnectTimeoutException("connect"),
                new IOException(new ConnectException()))) {
            expectTransportFailure(failure, Failure.RETRYABLE_FAILURE);
        }
        expectTransportFailure(new HttpTimeoutException("response"), Failure.ACCEPTANCE_UNKNOWN);
        expectTransportFailure(new IOException("connect timed out"), Failure.ACCEPTANCE_UNKNOWN);
        var ambiguous = new SocketTimeoutException();
        ambiguous.initCause(new ConnectException());
        expectTransportFailure(ambiguous, Failure.ACCEPTANCE_UNKNOWN);
    }

    private void expectTransportFailure(IOException failure, Failure expected) {
        server.reset();
        server.expect(requestTo("https://api.resend.com/emails")).andRespond(request -> {
            throw failure;
        });
        assertEquals(expected, sender.send("key", "target", "title", "content"));
        server.verify();
    }

    @Test
    void errorAlongsideIdIsNotAcceptance() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatusCode.valueOf(200)).body("{\"id\":\"abc\",\"error\":\"rejected\"}"));
        assertEquals(Failure.ACCEPTANCE_UNKNOWN, sender.send("key", "target", "title", "content"));
        server.verify();
    }

    @Test
    void acceptsDisplayNameAndMaximumIdempotencyKey() {
        var named = new ResendMailSender(client, "re_stub", " 마이청약 <origin@example.invalid> ");
        String key = "x".repeat(256);
        server.expect(requestTo("https://api.resend.com/emails")).andExpect(header("Idempotency-Key", key))
                .andRespond(withStatus(HttpStatusCode.valueOf(200)).body("{\"id\":\"accepted\"}"));
        assertEquals(new Accepted("accepted"), named.send(key, "target", "title", "content"));
        server.verify();
    }

    @Test
    void rejectsMalformedSettingsBeforeHttp() {
        for (String key : List.of("", " ", "re_", "other", "re_a b", "re_a\nb")) {
            var invalid = new ResendMailSender(client, key, "origin@example.invalid");
            assertEquals(Failure.PERMANENT_FAILURE, invalid.send("key", "target", "title", "content"));
        }
        for (String from : List.of("", " ", "invalid", "a@@example.invalid", "a@-x.invalid",
                "a..b@example.invalid", "a@example.", "a@example.invalid\nbcc:x", "Name <a@example.invalid")) {
            var invalid = new ResendMailSender(client, "re_stub", from);
            assertEquals(Failure.PERMANENT_FAILURE, invalid.send("key", "target", "title", "content"));
        }
    }

    @Test
    void rejectsBlankInputsBeforeHttp() {
        for (String empty : new String[] {null, "", " \t"}) {
            assertEquals(Failure.PERMANENT_FAILURE, sender.send("key", empty, "title", "content"));
            assertEquals(Failure.PERMANENT_FAILURE, sender.send("key", "target", empty, "content"));
            assertEquals(Failure.PERMANENT_FAILURE, sender.send("key", "target", "title", empty));
        }
    }

    @Test
    void rejectsInvalidKeysBeforeHttp() {
        for (String key : new String[] {"", "a\nb", "x".repeat(257)}) {
            assertEquals(Failure.PERMANENT_FAILURE, sender.send(key, "target", "title", "content"));
        }
    }
}
