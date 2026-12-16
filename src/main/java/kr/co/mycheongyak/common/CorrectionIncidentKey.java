package kr.co.mycheongyak.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 공고와 알림이 같은 확정 근거를 같은 사건으로 저장합니다. */
public final class CorrectionIncidentKey {
    private CorrectionIncidentKey() {
    }

    public static String fromEvidence(String authority, String reference) {
        requireCanonical(authority);
        requireCanonical(reference);
        String evidence = authority.length() + ":" + authority + reference;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(evidence.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", ex);
        }
    }

    public static void requireCanonical(String value) {
        if (value == null || value.isBlank() || !value.equals(value.strip()) || value.indexOf(0) >= 0
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new IllegalArgumentException("확정된 정정 근거의 정규화된 기관과 식별자가 필요합니다.");
        }
    }
}
