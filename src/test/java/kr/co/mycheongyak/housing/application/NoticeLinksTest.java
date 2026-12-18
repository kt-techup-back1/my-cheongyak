package kr.co.mycheongyak.housing.application;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공고 원문 링크 필터({@code NoticeLinks.publicLink})는 http/https 전체 주소만 통과시켜야 합니다.
 * <p>이 값은 화면의 클릭 링크가 되므로, {@code javascript:} 링크가 통과하면 클릭 한 번에 스크립트가 실행되고(XSS)
 * {@code user@host} 형태는 다른 사이트로 속일 수 있습니다.
 */
class NoticeLinksTest {
    /** javascript:, data:, 상대 경로, 계정이 낀 주소 등 위험하거나 불완전한 링크는 내보내지 않는지 확인합니다. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"javascript:alert(1)", "data:text/plain,hello", "//example.test",
            "/notice.pdf", "http://user@example.test", "https://example.test/not a url", "https:notice",
            "ftp://example.test/notice", ""})
    void omitsNonPublicUrls(String value) {
        assertThat(NoticeLinks.publicLink(value)).isNull();
    }

    /** 정상 http(s) 링크는 대소문자와 #page=1까지 그대로 유지하는지 확인합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"https://example.test/public.pdf#page=1", "HTTP://example.test/official"})
    void preservesPublicHttpLinks(String value) {
        assertThat(NoticeLinks.publicLink(value)).isEqualTo(value);
    }
}
