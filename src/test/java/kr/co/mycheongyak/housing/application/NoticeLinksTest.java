package kr.co.mycheongyak.housing.application;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공고 원문 링크 필터({@code NoticeLinks.publicLink})가 http/https 절대 URL만 통과시키는지 검사합니다.
 *
 * <p>왜: 이 값은 화면의 링크(href)가 됩니다. {@code javascript:}·{@code data:} 링크가 통과하면 클릭 한 번으로 스크립트가 실행될 수 있고(XSS),
 * {@code user@host} 형태는 사용자를 다른 사이트로 속일 수 있습니다.
 * <ul>
 *   <li>omitsNonPublicUrls: 위험·불완전한 값(상대 경로, 공백 포함, ftp 등)과 null·빈 문자열은 null(링크 생략)이 되어야 함.</li>
 *   <li>preservesPublicHttpLinks: 정상 링크는 대소문자·#fragment까지 원본 그대로 유지(PDF 페이지 이동 등).</li>
 * </ul>
 * 1차 감사 Mutation M1(호스트 검사 무력화)을 {@code expected null but was "jav..."}로 잡아냅니다.
 */
class NoticeLinksTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"javascript:alert(1)", "data:text/plain,hello", "//example.test",
            "/notice.pdf", "http://user@example.test", "https://example.test/not a url", "https:notice",
            "ftp://example.test/notice", ""})
    void omitsNonPublicUrls(String value) {
        assertThat(NoticeLinks.publicLink(value)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.test/public.pdf#page=1", "HTTP://example.test/official"})
    void preservesPublicHttpLinks(String value) {
        assertThat(NoticeLinks.publicLink(value)).isEqualTo(value);
    }
}
