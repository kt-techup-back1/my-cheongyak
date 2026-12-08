package kr.co.mycheongyak.housing.application;

import java.net.URI;

/**
 * DB에 저장된 공고 링크 중 <b>안전하게 공개할 수 있는 주소만</b> 응답에 내보내는 검사기입니다.
 *
 * <h2>왜 필요한가요?</h2>
 * 공고 원문 링크는 외부 원천에서 수집합니다. 만약 {@code javascript:alert(1)} 같은 값이 저장되고 화면이 이것을
 * 그대로 링크로 만들면, 사용자가 클릭할 때 악성 스크립트가 실행될 수 있습니다(XSS). DB가 막지 못한 값도
 * 응답 직전에 한 번 더 거르는 다층 방어입니다.
 *
 * <h2>통과 조건</h2>
 * 문자열이고, URI로 해석되며, http 또는 https이고, 호스트가 있고, {@code user@host}처럼 계정 정보가 없을 것.
 * <pre>
 *   "https://example.test/public.pdf#page=1" → 그대로 반환
 *   "javascript:alert(1)", "/notice.pdf", "http://user@example.test", "ftp://…" → null(응답에서 생략)
 * </pre>
 * 1차 감사 Mutation 실험(M1)에서 이 검사를 무력화해도 테스트가 통과했던 문제가 있어, 지금은 {@code NoticeLinksTest}가
 * 각 경우를 직접 검증합니다.
 */
final class NoticeLinks {
    private NoticeLinks() { }

    /**
     * @param value DB에서 읽은 링크 값(JSON 근거에서 꺼낸 경우 문자열이 아닐 수도 있어 Object로 받음)
     * @return 공개 가능한 링크, 아니면 {@code null}
     */
    static String publicLink(Object value) {
        // instanceof 패턴: 문자열이면 link라는 이름으로 바로 꺼내 씁니다. 문자열이 아니면(null 포함) 공개하지 않습니다.
        if (!(value instanceof String link)) {
            return null;
        }
        try {
            URI uri = URI.create(link);
            if (uri.getHost() != null && uri.getUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                return link;
            }
        } catch (IllegalArgumentException ignored) {
            // Invalid stored links are omitted from the public response.
            // (번역) URI 형식이 아닌 저장값은 오류를 내지 않고 공개 응답에서만 생략합니다.
        }
        return null;
    }
}
