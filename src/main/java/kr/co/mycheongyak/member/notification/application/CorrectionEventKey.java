package kr.co.mycheongyak.member.notification.application;

/** 확정된 정정 알림의 계보·개정 분류를 저장 형식으로 표현합니다. */
final class CorrectionEventKey {
    private CorrectionEventKey() {
    }

    /**
     * 계보 연결과 동일 공고 개정이 한 사건에 포함되면 계보 연결이 우선합니다.
     * 저장소는 별도의 공통 사건 키로 중복을 방지합니다.
     *
     * @param announcementId 알림 대상 공고 ID. 계보 연결이면 최신 공고의 ID
     * @param revision 개정 뒤 공고 revision
     * @param lineageLinked 이 정정 사건에 계보 연결이 포함됐는지 여부
     * @return CORRECTED 알림의 event_key
     * @throws IllegalArgumentException 공고 ID 또는 revision이 양수가 아니면 발생
     */
    static String forCorrection(long announcementId, long revision, boolean lineageLinked) {
        if (announcementId <= 0 || revision <= 0) {
            throw new IllegalArgumentException("공고 ID와 revision은 양수여야 합니다.");
        }
        return lineageLinked ? "superseded:" + announcementId : "revision:" + revision;
    }
}
