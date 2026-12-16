package kr.co.mycheongyak.member.account.application;

import java.net.URI;

/** OAuth 거래 검증과 계정 연결은 계정 도메인이 처리합니다. */
public interface KakaoIdentityProvider {
    URI authorizationUrl(String state);

    Identity exchangeCode(String code);

    void unlink(String providerMemberId);

    record Identity(String providerMemberId, String email, boolean emailVerified) {
        @Override
        public String toString() {
            return "Identity";
        }
    }
}
