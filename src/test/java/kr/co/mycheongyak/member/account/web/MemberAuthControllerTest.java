package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.security.AuthenticatedMember.MemberRole;
import kr.co.mycheongyak.member.account.application.KakaoLoginService;
import kr.co.mycheongyak.member.account.application.KakaoLoginService.KakaoMode;
import kr.co.mycheongyak.member.account.application.KakaoLoginService.Pending;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import java.net.URI;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 카카오 시작·콜백·연결 요청의 입력 거절과 Service 위임, 결과별 이동 주소와 쿠키를 확인합니다.
 * 실제 처리와 저장은 KakaoLoginIntegrationTest가 확인합니다.
 */
class MemberAuthControllerTest {
    private static final URI LOCATION = URI.create("https://kauth.example/authorize");

    private final MemberAuthService accounts = mock(MemberAuthService.class);
    private final KakaoLoginService kakao = mock(KakaoLoginService.class);
    private final AuthHttp http = mock(AuthHttp.class);
    private final RequestRateLimiter limiter = mock(RequestRateLimiter.class);
    private final MemberAuthController controller = new MemberAuthController(accounts, kakao, http, limiter,
            "https://service.example");

    private final AuthenticatedMember member = new AuthenticatedMember(7L, MemberRole.USER, UUID.randomUUID());
    private final HttpServletRequest request = new MockHttpServletRequest();

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "SIGNUP, -, -",
            "SIGNUP, -, true",
            "SIGNUP, true, -",
            "SIGNUP, yes, true",
            "SIGNUP, true, TRUE",
            "LOGIN, true, -",
            "LOGIN, -, false",
    })
    void kakaoStartRejectsNotificationChoicesThatDoNotMatchTheMode(KakaoMode mode, String inApp, String email) {
        assertRejected(() -> controller.startKakaoLogin(mode, inApp, email), 400, "INVALID_REQUEST");
        verifyNoInteractions(kakao);
    }

    @Test
    void kakaoSignupPassesBothChoicesAndSetsTheTransactionCookie() {
        when(kakao.start(KakaoMode.SIGNUP, true, false)).thenReturn(new KakaoLoginService.Start(LOCATION, "binding"));

        var response = controller.startKakaoLogin(KakaoMode.SIGNUP, "true", "false");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).isEqualTo(LOCATION);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).singleElement().asString()
                .startsWith("mycheongyak_kakao_tx=binding;").contains("Max-Age=600");
    }

    /** 이름의 "쿠키 없음"은 구현 전 동작입니다. 지금은 시작할 때마다 거래 쿠키를 발행하며, 여기서는 알림 선택 없이 시작되는지만 봅니다. */
    @Test
    void kakaoLoginStartsWithoutChoicesAndAddsNoCookieWhenServiceReturnsNone() {
        when(kakao.start(KakaoMode.LOGIN, null, null)).thenReturn(new KakaoLoginService.Start(LOCATION, "binding"));

        assertThat(controller.startKakaoLogin(KakaoMode.LOGIN, null, null).getHeaders().getLocation()).isEqualTo(LOCATION);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void kakaoCallbackAndLinkRequireTheBrowserBindingCookie(String cookie) {
        assertRejected(() -> controller.completeKakaoLogin("code", "state", null, cookie), 403, "ACCESS_DENIED");
        assertRejected(() -> controller.completeKakaoLink(member, request, cookie), 403, "ACCESS_DENIED");
        verifyNoInteractions(kakao, http, limiter);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void kakaoCallbackRequiresState(String state) {
        assertRejected(() -> controller.completeKakaoLogin("code", state, null, "binding"), 403, "ACCESS_DENIED");
        verifyNoInteractions(kakao);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "-, -",
            "'', -",
            "' ', ' '",
            "-, ''",
            "code, access_denied",
    })
    void kakaoCallbackRequiresExactlyOneOfCodeAndError(String code, String error) {
        assertRejected(() -> controller.completeKakaoLogin(code, "state", error, "binding"), 400, "INVALID_REQUEST");
        verifyNoInteractions(kakao);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "code, -",
            "code, ''",
            "-, access_denied",
            "' ', access_denied",
    })
    void kakaoCallbackRedirectsForEitherCodeOrError(String code, String error) {
        when(kakao.complete(code, "state", error, "binding")).thenReturn(Pending.FAILED);

        var response = controller.completeKakaoLogin(code, "state", error, "binding");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasToString("https://service.example/account?kakao=failed");
    }

    /** 연결 대기만 거래 쿠키를 연장하고, 나머지 결과는 지웁니다. */
    @ParameterizedTest
    @CsvSource({
            "SIGNUP_REQUIRED, /signup?kakao=signup-required, '', 0",
            "LINK_REQUIRED, /account?kakao=link-required, binding, 600",
            "FAILED, /account?kakao=failed, '', 0",
    })
    void kakaoCallbackMapsEachResultToAFixedScreen(Pending result, String path, String cookie, int maxAge) {
        when(kakao.complete("code", "state", null, "binding")).thenReturn(result);

        var response = controller.completeKakaoLogin("code", "state", null, "binding");

        assertThat(response.getHeaders().getLocation()).hasToString("https://service.example" + path);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).singleElement().asString()
                .startsWith("mycheongyak_kakao_tx=" + cookie + ";").contains("Max-Age=" + maxAge);
    }

    @Test
    void kakaoLinkChecksBodyAndRateLimitBeforeLinkingTheAuthenticatedSession() {
        controller.completeKakaoLink(member, request, "binding");

        var order = inOrder(http, limiter, kakao);
        order.verify(http).body("KakaoLinkConfirmation", request);
        order.verify(limiter).requireIdentity("account", 7L);
        order.verify(kakao).link(7L, member.sessionId(), "binding");
    }

    @Test
    void kakaoLinkDoesNotLinkWhenRateLimited() {
        var limited = new IllegalStateException("limit");
        doThrow(limited).when(limiter).requireIdentity("account", 7L);

        assertThatThrownBy(() -> controller.completeKakaoLink(member, request, "binding")).isSameAs(limited);

        verify(http).body("KakaoLinkConfirmation", request);
        verifyNoInteractions(kakao);
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, int status,
                                       String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.status()).isEqualTo(status);
            assertThat(ex.error().code()).isEqualTo(code);
        });
    }
}
