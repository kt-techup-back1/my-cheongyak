package kr.co.mycheongyak.member.account.application;

import java.net.URI;

/**
 * 카카오와의 통신 경계입니다. OAuth 거래 검증과 계정 연결은 계정 도메인이 처리합니다.
 *
 * <p>통신이나 응답 해석에 실패하면 원문 없이 {@code ApiException.dependencyUnavailable()}만 던집니다.
 */
public interface KakaoIdentityProvider {
    /** 로그인에 필요한 키와 Redirect URI가 모두 있는지 봅니다. 없으면 카카오 로그인 API만 503입니다. */
    boolean configured();

    URI authorizationUrl(String state);

    Identity exchangeCode(String code);

    /** 이미 연결이 끊긴 회원번호는 성공으로 봅니다. */
    void unlink(String providerMemberId);

    /** {@code email}은 동의하지 않았으면 null이고, {@code emailVerified}는 카카오가 유효하고 인증됐다고 답한 경우만 true입니다. */
    record Identity(String providerMemberId, String email, boolean emailVerified) {
        @Override
        public String toString() {
            return "Identity";
        }
    }
}
