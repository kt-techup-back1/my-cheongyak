package kr.co.mycheongyak.member.answer.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** 수집을 끈 뒤에도 이미 저장된 비회원 답변이 분석에 쓰이지 않는지 확인합니다. */
class ProfileCollectionPolicyTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String STORED = """
            {"birthDate":"1990-01-01","ownsHome":false,"unbornChildCount":1,"childCount":2,"householdSize":4,
             "householdMembersComplete":true,"household":[{"relationship":"LINEAL_DESCENDANT"}],
             "householdOwnedHomeCount":1,"spouse":{"ownsHome":true}}""";

    @Test
    void keepsEveryAnswerWhileCollectionIsOpen() {
        var stored = JSON.readTree(STORED);

        assertThat(new ProfileCollectionPolicy(true, true).withoutDisallowed(stored)).isEqualTo(stored);
    }

    @Test
    void removesClosedAnswersInsteadOfTurningThemIntoZero() {
        var stored = JSON.readTree(STORED);

        var usable = new ProfileCollectionPolicy(false, false).withoutDisallowed(stored);

        assertThat(usable).isEqualTo(JSON.readTree("{\"birthDate\":\"1990-01-01\",\"ownsHome\":false}"));
        assertThat(stored).isEqualTo(JSON.readTree(STORED));
    }

    /** 가족 명의만 지우고 목록을 남기면 "가진 주택을 모두 적었다"는 답과 함께 무주택으로 읽힙니다. */
    @ParameterizedTest
    @ValueSource(strings = {"SPOUSE", "JOINT_APPLICANT_SPOUSE", "HOUSEHOLD_MEMBER", "JOINT_WITH_HOUSEHOLD"})
    void removesTheWholeHomeListWhenAnyOwnerIsFamily(String owner) {
        var usable = homes("{\"ownerRole\":\"APPLICANT\"},{\"ownerRole\":\"" + owner + "\"}");

        assertThat(usable.has("ownedHomes")).isFalse();
        assertThat(usable.has("ownedHomesComplete")).isFalse();
    }

    @Test
    void keepsHomesOwnedOnlyByTheApplicant() {
        assertThat(homes("{\"ownerRole\":\"APPLICANT\"}").path("ownedHomes").size()).isEqualTo(1);
    }

    private static JsonNode homes(String entries) {
        return new ProfileCollectionPolicy(false, false).withoutDisallowed(
                JSON.readTree("{\"ownedHomesComplete\":true,\"ownedHomes\":[" + entries + "]}"));
    }
}
