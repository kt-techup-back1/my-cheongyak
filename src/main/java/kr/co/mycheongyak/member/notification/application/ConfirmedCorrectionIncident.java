package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.common.CorrectionIncidentKey;

/**
 * 수집 과정에서 확인한 정정 근거의 식별자입니다.
 * 권위 있는 정정 기록이나 대조 결과가 같은 사건을 가리킬 때 두 처리 경로에 같은 정규화된 값을 전달합니다.
 */
public record ConfirmedCorrectionIncident(String evidenceAuthority, String evidenceReference) {
    public ConfirmedCorrectionIncident {
        CorrectionIncidentKey.requireCanonical(evidenceAuthority);
        CorrectionIncidentKey.requireCanonical(evidenceReference);
    }

    String storageKey() {
        return CorrectionIncidentKey.fromEvidence(evidenceAuthority, evidenceReference);
    }
}
