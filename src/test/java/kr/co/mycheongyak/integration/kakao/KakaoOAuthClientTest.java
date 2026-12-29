package kr.co.mycheongyak.integration.kakao;

import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 로컬 대역 서버로 카카오 로그인 요청 형식과 응답 해석을 확인합니다. 실제 카카오는 호출하지 않습니다. */
@ExtendWith(OutputCaptureExtension.class)
class KakaoOAuthClientTest {
    private static final String REDIRECT = "http://localhost:8080/api/v1/auth/kakao/callback";
    private static final String TOKEN = "{\"token_type\":\"bearer\",\"access_token\":\"fixture-access\",\"expires_in\":1}";

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private HttpServer server;
    private volatile long delayMillis;

    private record Reply(int status, String body) {
    }

    @BeforeEach
    void start() throws IOException {
        replies.put("/oauth/token", new Reply(200, TOKEN));
        replies.put("/v2/user/me", new Reply(200, "{\"id\":123456789}"));
        replies.put("/v1/user/unlink", new Reply(200, "{\"id\":123456789}"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization") + " "
                    + URLDecoder.decode(body, StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            var reply = replies.get(exchange.getRequestURI().getPath());
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            if (reply.status() == 302) {
                exchange.getResponseHeaders().add("Location", "/v2/user/me");
            }
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void authorizationUrlCarriesOnlyDocumentedParametersAndNoSecret() {
        var url = client().authorizationUrl("state-value");

        assertThat(url.toString()).startsWith(base() + "/oauth/authorize?")
                .contains("redirect_uri=http%3A%2F%2Flocalhost%3A8080%2Fapi%2Fv1%2Fauth%2Fkakao%2Fcallback");
        assertThat(UriComponentsBuilder.fromUri(url).build().getQueryParams().toSingleValueMap())
                .containsOnlyKeys("client_id", "redirect_uri", "response_type", "state")
                .containsEntry("client_id", "rest-key").containsEntry("response_type", "code")
                .containsEntry("state", "state-value");
    }

    @Test
    void exchangesTheCodeAndReadsTheVerifiedEmail() {
        replies.put("/v2/user/me", new Reply(200, """
                {"id":123456789,"kakao_account":{"email":"a@example.test","is_email_valid":true,
                "is_email_verified":true}}"""));

        var identity = client().exchangeCode("auth+code");

        assertThat(identity.providerMemberId()).isEqualTo("123456789");
        assertThat(identity.email()).isEqualTo("a@example.test");
        assertThat(identity.emailVerified()).isTrue();
        assertThat(identity).hasToString("Identity");
        assertThat(requests).hasSize(2);
        assertThat(requests.getFirst()).startsWith("POST /oauth/token null ")
                .contains("grant_type=authorization_code", "client_id=rest-key", "client_secret=client-secret",
                        "redirect_uri=" + REDIRECT, "code=auth+code");
        assertThat(requests.getLast()).startsWith("GET /v2/user/me Bearer fixture-access");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "{\"id\":1}                                                                              | -",
            "{\"id\":1,\"kakao_account\":{\"email_needs_agreement\":true}}                           | -",
            "{\"id\":1,\"kakao_account\":{\"email\":null,\"is_email_valid\":true,\"is_email_verified\":true}} | -",
            "{\"id\":1,\"kakao_account\":{\"email\":\"a@b.c\"}}                                      | a@b.c",
            "{\"id\":1,\"kakao_account\":{\"email\":\"a@b.c\",\"is_email_verified\":true}}           | a@b.c",
            "{\"id\":1,\"kakao_account\":{\"email\":\"a@b.c\",\"is_email_valid\":false,\"is_email_verified\":true}} | a@b.c",
            "{\"id\":1,\"kakao_account\":{\"email\":\"a@b.c\",\"is_email_valid\":true,\"is_email_verified\":false}} | a@b.c"})
    void missingOrUnverifiedEmailIsNeverReportedAsVerified(String body, String email) {
        replies.put("/v2/user/me", new Reply(200, body));

        var identity = client().exchangeCode("code");

        assertThat(identity.providerMemberId()).isEqualTo("1");
        assertThat(identity.email()).isEqualTo(email);
        assertThat(identity.emailVerified()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/oauth/token | 400 | {\"error\":\"invalid_grant\",\"error_code\":\"KOE320\"}",
            "/oauth/token | 401 | {\"error\":\"invalid_client\",\"error_code\":\"KOE010\"}",
            "/oauth/token | 500 | oops",
            "/oauth/token | 200 | not json",
            "/oauth/token | 200 | {}",
            "/oauth/token | 200 | {\"access_token\":\"\"}",
            "/oauth/token | 302 | {}",
            "/v2/user/me  | 401 | {\"code\":-401}",
            "/v2/user/me  | 200 | {}",
            "/v2/user/me  | 200 | {\"id\":\"text\"}",
            "/v2/user/me  | 200 | {\"id\":0}"})
    void failedOrMalformedResponsesHideTheProviderError(String path, int status, String body, CapturedOutput output) {
        replies.put(path, new Reply(status, body));

        assertUnavailable(() -> client().exchangeCode("secret-code"));

        assertThat(output.getAll()).contains("카카오").doesNotContain("secret-code", "client-secret", "fixture-access",
                "rest-key", "invalid_");
    }

    @Test
    void slowResponsesTimeOutWithoutRetryingTheSingleUseCode() {
        delayMillis = 800;

        assertUnavailable(() -> client().exchangeCode("code"));

        assertThat(requests).hasSize(1);
    }

    @Test
    void unlinkUsesTheAdminKeyAndTargetsTheMember() {
        client().unlink("123456789");

        assertThat(requests).singleElement().asString()
                .startsWith("POST /v1/user/unlink KakaoAK admin-key ")
                .contains("target_id_type=user_id", "target_id=123456789");
    }

    /** 첫 시도의 응답만 잃었거나 이미 끊긴 연결은 -101(400)로 오며, 원하는 상태이므로 성공입니다. */
    @Test
    void unlinkTreatsAnAlreadyDisconnectedMemberAsDone() {
        replies.put("/v1/user/unlink", new Reply(400, "{\"code\":-101,\"msg\":\"not registered\"}"));

        client().unlink("123456789");

        assertThat(requests).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"400 | {\"code\":-2}", "401 | {\"code\":-401}", "400 | not json", "500 | oops"})
    void unlinkReportsOtherFailuresWithoutTheMemberNumber(int status, String body, CapturedOutput output) {
        replies.put("/v1/user/unlink", new Reply(status, body));

        assertUnavailable(() -> client().unlink("123456789"));

        assertThat(output.getAll()).contains("카카오").doesNotContain("123456789", "admin-key");
    }

    @Test
    void unlinkWithoutAnAdminKeyFailsWithoutCallingKakao() {
        assertUnavailable(() -> client("rest-key", "client-secret", " ", REDIRECT).unlink("1"));
        assertThat(requests).isEmpty();
    }

    /** 어드민 키는 탈퇴에만 쓰므로 없어도 로그인은 됩니다. */
    @Test
    void loginNeedsTheRestKeySecretAndRedirectUri() {
        assertThat(client("rest-key", "client-secret", "", REDIRECT).configured()).isTrue();
        assertThat(client("", "client-secret", "admin-key", REDIRECT).configured()).isFalse();
        assertThat(client("rest-key", " ", "admin-key", REDIRECT).configured()).isFalse();
        assertThat(client("rest-key", "client-secret", "admin-key", "").configured()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"authorize", "exchange"})
    void unconfiguredClientNeverCallsKakao(String operation) {
        var client = client("", "", "", "");
        assertUnavailable(() -> {
            if ("authorize".equals(operation)) {
                client.authorizationUrl("state");
            } else {
                client.exchangeCode("code");
            }
        });
        assertThat(requests).isEmpty();
    }

    private KakaoOAuthClient client() {
        return client("rest-key", "client-secret", "admin-key", REDIRECT);
    }

    private KakaoOAuthClient client(String restKey, String clientSecret, String adminKey, String redirectUri) {
        return new KakaoOAuthClient(base(), base(), restKey, clientSecret, adminKey,
                redirectUri, Duration.ofMillis(400));
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void assertUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.status()).isEqualTo(503);
            assertThat(ex.error().code()).isEqualTo("DEPENDENCY_UNAVAILABLE");
            assertThat(ex).hasNoCause();
        });
    }
}
