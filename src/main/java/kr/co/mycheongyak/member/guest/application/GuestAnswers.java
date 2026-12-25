package kr.co.mycheongyak.member.guest.application;

import tools.jackson.databind.JsonNode;

/**
 * 검증을 통과한 비회원 답변 JSON을 방어 복사해 보관합니다.
 *
 * <h2>왜 Java 클래스(필드)로 바꾸지 않고 JSON 그대로 들고 있나요?</h2>
 * 임시 답변은 받은 모양 그대로 저장하고 돌려줍니다. 첫 통합 답변과 항목이 늘어난 확장 답변을 한 곳에 보관하며,
 * 필드가 정해진 객체로 바꾸면 보내지 않은 항목까지 null로 채워져 조회 응답이 저장한 답변과 달라집니다.
 * <p>
 * 자격 판정은 키 생략과 null을 구분하지 않습니다. 둘 다 미입력이라 아래 두 답변의 거주 조건은 모두 NOT_ANSWERED입니다.
 * <pre>
 *   {"birthDate": "1990-01-01"}
 *   {"birthDate": "1990-01-01", "residence": null}
 * </pre>
 *
 * <h2>방어 복사(deepCopy)란?</h2>
 * JsonNode는 내용을 바꿀 수 있는 객체입니다. 받은 객체를 그대로 저장하면, 호출한 쪽이 나중에 그 JSON을 고칠 때
 * 이미 검증된 답변까지 같이 바뀝니다. 생성할 때와 꺼낼 때 모두 깊은 복사를 해서 "한 번 검증된 답변은 바뀌지 않음"을 보장합니다.
 * 새 답변은 반드시 검증을 거쳐 만듭니다. 첫 통합 답변은 {@link GuestAnswersValidator#validate}, 확장 답변은
 * {@code ProfileAnswerValidator#validateGuest}가 검사합니다.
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
