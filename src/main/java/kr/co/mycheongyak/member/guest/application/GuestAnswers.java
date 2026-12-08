package kr.co.mycheongyak.member.guest.application;

import tools.jackson.databind.JsonNode;

/** JSON 객체를 방어 복사해 누락 키와 명시적 null을 유지한다. */
public final class GuestAnswers {
    private final JsonNode answers;

    public GuestAnswers(JsonNode answers) {
        this.answers = answers.deepCopy();
    }

    public JsonNode json() {
        return answers.deepCopy();
    }
}
