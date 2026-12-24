package kr.co.mycheongyak.integration.kakao;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.KakaoIdentityProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * 카카오 로그인 REST API 호출입니다(#180, <a href="https://developers.kakao.com/docs/ko/kakaologin/rest-api">공식 문서</a>).
 *
 * <p>인가 코드는 한 번만 쓸 수 있어 토큰 요청을 재시도하지 않습니다. 카카오 토큰은 회원번호를 읽는 데만 쓰고 버립니다.
 * 키·코드·토큰·회원번호와 카카오 응답 원문은 로그와 예외에 남기지 않습니다.
 */
@Component
class KakaoOAuthClient implements KakaoIdentityProvider {
    private static final Logger LOG = LoggerFactory.getLogger(KakaoOAuthClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    /** 앱과 연결되지 않은 사용자라는 카카오 오류 코드입니다. */
    private static final int NOT_CONNECTED = -101;

    private final RestClient http;
    private final String authBaseUrl;
    private final String apiBaseUrl;
    private final String restKey;
    private final String clientSecret;
    private final String adminKey;
    private final String redirectUri;

    @Autowired
    KakaoOAuthClient(@Value("${my-cheongyak.kakao.login.auth-base-url}") String authBaseUrl,
                     @Value("${my-cheongyak.kakao.login.api-base-url}") String apiBaseUrl,
                     @Value("${my-cheongyak.kakao.rest-api-key}") String restKey,
                     @Value("${my-cheongyak.kakao.login.client-secret}") String clientSecret,
                     @Value("${my-cheongyak.kakao.login.admin-key}") String adminKey,
                     @Value("${my-cheongyak.kakao.login.redirect-uri}") String redirectUri) {
        this(authBaseUrl, apiBaseUrl, restKey, clientSecret, adminKey, redirectUri, TIMEOUT);
    }

    KakaoOAuthClient(String authBaseUrl, String apiBaseUrl, String restKey, String clientSecret, String adminKey,
                     String redirectUri, Duration timeout) {
        // HttpURLConnection은 실패한 POST를 스스로 한 번 더 보낼 수 있어 JDK HttpClient를 씁니다.
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build());
        requests.setReadTimeout(timeout);
        this.http = RestClient.builder().requestFactory(requests).build();
        this.authBaseUrl = authBaseUrl;
        this.apiBaseUrl = apiBaseUrl;
        this.restKey = restKey.strip();
        this.clientSecret = clientSecret.strip();
        this.adminKey = adminKey.strip();
        this.redirectUri = redirectUri.strip();
    }

    @Override
    public boolean configured() {
        return !restKey.isEmpty() && !clientSecret.isEmpty() && !redirectUri.isEmpty();
    }

    @Override
    public URI authorizationUrl(String state) {
        requireConfigured();
        return UriComponentsBuilder.fromUriString(authBaseUrl).path("/oauth/authorize")
                .queryParam("response_type", "code").queryParam("client_id", "{client}")
                .queryParam("redirect_uri", "{redirect}").queryParam("state", "{state}")
                .encode().buildAndExpand(restKey, redirectUri, state).toUri();
    }

    @Override
    public Identity exchangeCode(String code) {
        requireConfigured();
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", restKey);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("code", code);
        JsonNode token = call("토큰 요청", () -> post(authBaseUrl + "/oauth/token", null, form));
        String accessToken = token.path("access_token").asString("");
        if (accessToken.isBlank()) {
            throw malformed("토큰 요청");
        }
        JsonNode user = call("사용자 정보", () -> http.get().uri(apiBaseUrl + "/v2/user/me")
                .headers(headers -> headers.setBearerAuth(accessToken)).retrieve().body(JsonNode.class));
        JsonNode id = user.path("id");
        if (!id.isIntegralNumber() || id.asLong(0) <= 0) {
            throw malformed("사용자 정보");
        }
        JsonNode account = user.path("kakao_account");
        String email = account.path("email").isString() ? account.path("email").stringValue() : null;
        // is_email_valid가 false면 다른 카카오계정이 가져간 주소이므로 확인된 주소로 보지 않습니다.
        boolean verified = email != null && account.path("is_email_valid").asBoolean(false)
                && account.path("is_email_verified").asBoolean(false);
        return new Identity(Long.toString(id.asLong()), email, verified);
    }

    @Override
    public void unlink(String providerMemberId) {
        if (adminKey.isEmpty()) {
            LOG.warn("카카오 어드민 키가 없어 연결 해제를 요청하지 못했습니다.");
            throw ApiException.dependencyUnavailable();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("target_id_type", "user_id");
        form.add("target_id", providerMemberId);
        call("연결 해제", () -> {
            try {
                return post(apiBaseUrl + "/v1/user/unlink", "KakaoAK " + adminKey, form);
            } catch (RestClientResponseException ex) {
                JsonNode error = ex.getResponseBodyAs(JsonNode.class);
                if (error != null && error.path("code").asInt(0) == NOT_CONNECTED) {
                    return error;
                }
                throw ex;
            }
        });
    }

    private JsonNode post(String url, String authorization, MultiValueMap<String, String> form) {
        var request = http.post().uri(url).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        if (authorization != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request.body(form).retrieve().body(JsonNode.class);
    }

    private static JsonNode call(String operation, Supplier<JsonNode> request) {
        JsonNode body;
        try {
            body = request.get();
        } catch (RestClientResponseException ex) {
            LOG.warn("카카오 {} HTTP 오류: status={}", operation, ex.getStatusCode().value());
            throw ApiException.dependencyUnavailable();
        } catch (RuntimeException ex) {
            // 예외 메시지에는 요청이나 응답 원문이 섞일 수 있어 클래스 이름만 남깁니다.
            LOG.warn("카카오 {} 호출 실패: exception={}", operation, ex.getClass().getSimpleName());
            throw ApiException.dependencyUnavailable();
        }
        if (body == null) {
            throw malformed(operation);
        }
        return body;
    }

    private static ApiException malformed(String operation) {
        LOG.warn("카카오 {} 응답에 필요한 값이 없습니다.", operation);
        return ApiException.dependencyUnavailable();
    }

    private void requireConfigured() {
        if (!configured()) {
            throw ApiException.dependencyUnavailable();
        }
    }
}
