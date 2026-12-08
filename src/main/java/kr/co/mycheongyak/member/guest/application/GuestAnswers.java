package kr.co.mycheongyak.member.guest.application;

import tools.jackson.databind.JsonNode;

/**
 * JSON 객체를 방어 복사해 누락 키와 명시적 null을 유지한다.
 *
 * <h2>왜 Java 클래스(필드)로 바꾸지 않고 JSON 그대로 들고 있나요?</h2>
 * 자격 판단에서는 "답하지 않음(키 자체가 없음)"과 "모름(값이 null)"이 다른 뜻입니다(06 청약 규칙 151행).
 * <pre>
 *   {"birthDate": "1990-01-01"}                 → residence 키 없음  → 거주 조건 NOT_ANSWERED
 *   {"birthDate": "1990-01-01", "residence": null} → residence가 null → 거주 조건 UNKNOWN
 * </pre>
 * 일반 Java 객체로 바꾸면 두 경우 모두 필드가 null이 되어 구분이 사라집니다. 그래서 검증을 통과한 JSON 트리를 그대로 보관합니다.
 *
 * <h2>방어 복사(deepCopy)란?</h2>
 * JsonNode는 내용을 바꿀 수 있는 객체입니다. 받은 객체를 그대로 저장하면, 호출한 쪽이 나중에 그 JSON을 고칠 때
 * 이미 검증된 답변까지 같이 바뀝니다. 생성할 때와 꺼낼 때 모두 깊은 복사를 해서 "한 번 검증된 답변은 바뀌지 않음"을 보장합니다.
 * 이 클래스는 반드시 {@link GuestAnswersValidator#validate}를 거쳐 만들어야 합니다.
 */
public final class GuestAnswers {
    private final JsonNode answers;

    /** @param answers 검증을 통과한 답변 JSON 객체. 복사본을 저장합니다 */
    public GuestAnswers(JsonNode answers) {
        this.answers = answers.deepCopy();
    }

    /** @return 답변 JSON의 복사본. 수정해도 원본에는 영향이 없습니다 */
    public JsonNode json() {
        return answers.deepCopy();
    }
}
