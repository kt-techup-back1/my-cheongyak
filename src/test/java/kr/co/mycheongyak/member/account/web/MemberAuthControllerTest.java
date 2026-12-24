package kr.co.mycheongyak.member.account.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ratelimit.RequestRateLimiter;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.security.AuthenticatedMember.MemberRole;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.application.MemberAuthService.KakaoMode;
import kr.co.mycheongyak.member.account.application.MemberAuthService.KakaoRedirect;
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
 * 카카오 시작·콜백·연결 요청의 입력 거절과 Service 위임을 확인합니다.
 * 카카오 Service(#180)가 아직 501이라 성공 경로는 HTTP 통합 테스트가 지나갈 수 없어 Service를 대역으로 둡니다.
 */
class MemberAuthControllerTest {
    private static final URI LOCATION = URI.create("https://kauth.example/authorize");

    private final MemberAuthService accounts = mock(MemberAuthService.class);
    private final AuthHttp http = mock(AuthHttp.class);
    private final RequestRateLimiter limiter = mock(RequestRateLimiter.class);
    private final MemberAuthController controller = new MemberAuthController(accounts, http, limiter);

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
        verifyNoInteractions(accounts);
    }

    @Test
    void kakaoSignupPassesBothChoicesAndSetsTheTransactionCookie() {
        when(accounts.startKakaoLogin(KakaoMode.SIGNUP, true, false))
                .thenReturn(new KakaoRedirect(LOCATION, "tx=1; HttpOnly"));

        var response = controller.startKakaoLogin(KakaoMode.SIGNUP, "true", "false");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).isEqualTo(LOCATION);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).containsExactly("tx=1; HttpOnly");
    }

    @Test
    void kakaoLoginStartsWithoutChoicesAndAddsNoCookieWhenServiceReturnsNone() {
        when(accounts.startKakaoLogin(KakaoMode.LOGIN, null, null)).thenReturn(new KakaoRedirect(LOCATION, null));

        var response = controller.startKakaoLogin(KakaoMode.LOGIN, null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().containsHeader(HttpHeaders.SET_COOKIE)).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void kakaoCallbackAndLinkRequireTheBrowserBindingCookie(String cookie) {
        assertRejected(() -> controller.completeKakaoLogin("code", "state", null, cookie), 403, "ACCESS_DENIED");
        assertRejected(() -> controller.completeKakaoLink(member, request, cookie), 403, "ACCESS_DENIED");
        verifyNoInteractions(accounts, http, limiter);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void kakaoCallbackRequiresState(String state) {
        assertRejected(() -> controller.completeKakaoLogin("code", state, null, "binding"), 403, "ACCESS_DENIED");
        verifyNoInteractions(accounts);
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
        verifyNoInteractions(accounts);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "code, -",
            "code, ''",
            "-, access_denied",
            "' ', access_denied",
    })
    void kakaoCallbackRedirectsForEitherCodeOrError(String code, String error) {
        when(accounts.completeKakaoLogin(code, "state", error, "binding"))
                .thenReturn(new KakaoRedirect(LOCATION, "tx=; Max-Age=0"));

        var response = controller.completeKakaoLogin(code, "state", error, "binding");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).isEqualTo(LOCATION);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).containsExactly("tx=; Max-Age=0");
    }

    @Test
    void kakaoLinkChecksBodyAndRateLimitBeforeLinkingTheAuthenticatedSession() {
        controller.completeKakaoLink(member, request, "binding");

        var order = inOrder(http, limiter, accounts);
        order.verify(http).body("KakaoLinkConfirmation", request);
        order.verify(limiter).requireIdentity("account", 7L);
        order.verify(accounts).completeKakaoLink(7L, member.sessionId(), "binding");
    }

    @Test
    void kakaoLinkDoesNotLinkWhenRateLimited() {
        var limited = new IllegalStateException("limit");
        doThrow(limited).when(limiter).requireIdentity("account", 7L);

        assertThatThrownBy(() -> controller.completeKakaoLink(member, request, "binding")).isSameAs(limited);

        verify(http).body("KakaoLinkConfirmation", request);
        verifyNoInteractions(accounts);
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, int status,
                                       String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.status()).isEqualTo(status);
            assertThat(ex.error().code()).isEqualTo(code);
        });
    }
}
