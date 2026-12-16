package kr.co.mycheongyak;

import java.security.SecureRandom;
import java.util.Base64;

/** 프로필 없이(운영과 같은 설정) 앱을 띄우는 테스트가 쓰는, 실행마다 새로 만드는 테스트 전용 키입니다. */
final class TestJwtKey {
    static final String BASE64 = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));

    private TestJwtKey() {
    }
}
