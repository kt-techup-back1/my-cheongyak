package kr.co.mycheongyak.housing.application;

import java.net.URI;

final class NoticeLinks {
    private NoticeLinks() { }

    static String publicLink(Object value) {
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
        }
        return null;
    }
}
