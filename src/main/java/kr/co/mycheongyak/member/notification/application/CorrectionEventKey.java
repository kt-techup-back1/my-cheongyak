package kr.co.mycheongyak.member.notification.application;

/** 정정 사건을 알림 저장에 사용할 멱등 키로 변환하는 공통 계약입니다. */
public final class CorrectionEventKey {
    private CorrectionEventKey() {
    }

    /**
     * 계보 연결과 동일 공고 개정이 한 사건에 포함되면 계보 연결이 우선합니다.
     * 수집 측에서 같은 사건의 변경을 모아 한 번 호출해야 재수집에서도 같은 키를 얻습니다.
     *
     * @param announcementId 알림 대상 공고 ID. 계보 연결이면 최신 공고의 ID
     * @param revision 개정 뒤 공고 revision
     * @param lineageLinked 이 정정 사건에 계보 연결이 포함됐는지 여부
     * @return CORRECTED 알림의 event_key
     * @throws IllegalArgumentException 공고 ID 또는 revision이 양수가 아니면 발생
     */
    public static String forCorrection(long announcementId, long revision, boolean lineageLinked) {
        if (announcementId <= 0 || revision <= 0) {
            throw new IllegalArgumentException("공고 ID와 revision은 양수여야 합니다.");
        }
        return lineageLinked ? "superseded:" + announcementId : "revision:" + revision;
    }
}
