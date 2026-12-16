package kr.co.mycheongyak.member.notification.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 수집 과정에서 확인한 정정 근거의 식별자입니다.
 * 권위 있는 정정 기록이나 대조 결과가 같은 사건을 가리킬 때 두 처리 경로에 같은 정규화된 값을 전달합니다.
 */
public record ConfirmedCorrectionIncident(String evidenceAuthority, String evidenceReference) {
    public ConfirmedCorrectionIncident {
        requireCanonical(evidenceAuthority);
        requireCanonical(evidenceReference);
    }

    String storageKey() {
        // 앞부분 길이를 포함해 기관·근거 경계가 다른 조합이 같은 문자열로 결합되지 않게 합니다.
        String evidence = evidenceAuthority.length() + ":" + evidenceAuthority + evidenceReference;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(evidence.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", ex);
        }
    }

    private static void requireCanonical(String value) {
        if (value == null || value.isBlank() || !value.equals(value.strip())
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new IllegalArgumentException("확정된 정정 근거의 정규화된 기관과 식별자가 필요합니다.");
        }
    }
}
