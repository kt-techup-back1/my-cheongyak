package kr.co.mycheongyak.housing.application;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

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
