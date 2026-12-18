package kr.co.mycheongyak.member.answer.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 회원 프로필 입력의 가족 관계, 거주 지역 코드, 기준일, 보유 주택 처리 값을 확인합니다. */
class ProfileAnswerValidatorTest {
    private final JsonMapper json = new JsonMapper();
    private final ProfileAnswerValidator validator = new ProfileAnswerValidator(new RequestSchemaValidator(),
            new ProfileCollectionPolicy(false, true), Clock.fixed(Instant.parse("2026-12-15T08:00:00Z"), ZoneOffset.UTC));

    ProfileAnswerValidatorTest() throws IOException {
    }

    /** 서로 모순되는 가족·거주·주택 정보는 400으로 거절하는지 확인합니다. */
    @ParameterizedTest
    @MethodSource("invalidProfiles")
    void rejectsInconsistentProfileFacts(String value) {
        assertThatThrownBy(() -> validator.validateMember(json.readTree(value)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(400));
    }

    static Stream<String> invalidProfiles() {
        return Stream.of(
                "{\"maritalStatus\":\"SINGLE\",\"applyingWith\":\"SPOUSE\"}",
                "{\"maritalStatus\":\"PRE_MARRIED\",\"applyingWith\":\"SPOUSE\"}",
                "{\"factConfirmationDates\":{\"householdConfirmedOn\":\"2026-12-16\"}}",
                "{\"ownsHome\":false,\"residence\":{\"current\":{\"sidoCode\":\"11\",\"sigunguCode\":\"41111\"}}}",
                "{\"spouse\":{\"residence\":{\"current\":{\"sidoCode\":\"99\"}}}}",
                "{\"household\":[{\"relationship\":\"OTHER\",\"memberKey\":\"duplicate\"},"
                        + "{\"relationship\":\"OTHER\",\"memberKey\":\"duplicate\"}]}",
                "{\"ownedHomes\":[{\"ownerRole\":\"HOUSEHOLD_MEMBER\"}]}",
                "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"ownerMemberKey\":\"other\"}]}",
                "{\"household\":[],\"ownedHomes\":[{\"ownerRole\":\"HOUSEHOLD_MEMBER\",\"ownerMemberKey\":\"deleted\"}]}",
                "{\"household\":[{\"relationship\":\"OTHER\"}],\"ownedHomes\":["
                        + "{\"ownerRole\":\"HOUSEHOLD_MEMBER\",\"householdMemberIndex\":1}]}",
                "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"ownershipNeedsReconfirmation\":false}]}",
                "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"reconfirmationResolution\":\"STILL_UNCERTAIN\","
                        + "\"homeKey\":\"h\"}]}",
                profileWithResolution("KEEP_AS_JOINT", "JOINT_APPLICANT_SPOUSE", ""),
                profileWithResolution("KEEP_AS_SOLE_APPLICANT", "SPOUSE", ""),
                profileWithResolution("DISPOSED", "JOINT_APPLICANT_SPOUSE", ""),
                profileWithResolution("DISPOSED", "JOINT_APPLICANT_SPOUSE", ",\"reconfirmedDisposedOn\":\"2026-12-16\""),
                profileWithResolution("STILL_UNCERTAIN", "JOINT_APPLICANT_SPOUSE", ",\"reconfirmedDisposedOn\":\"2026-11-01\"")
        );
    }

    /** 재확인 답변과 "모름" 값이 있는 정상 입력을 거절하지 않는지 확인합니다. */
    @ParameterizedTest
    @MethodSource("validProfiles")
    void acceptsExplicitResolutionsAndPreservesUnknownValues(String value) {
        assertThatCode(() -> validator.validateMember(json.readTree(value))).doesNotThrowAnyException();
    }

    static Stream<String> validProfiles() {
        return Stream.of(
                "{\"factConfirmationDates\":{\"housingConfirmedOn\":null},\"unbornChildCount\":null}",
                profileWithResolution("KEEP_AS_SOLE_APPLICANT", "APPLICANT", ""),
                profileWithResolution("KEEP_AS_JOINT", "JOINT_APPLICANT_SPOUSE",
                        ",\"ownershipSharePercent\":45.50,\"hasDifferingCoOwnerTerms\":true"),
                profileWithResolution("DISPOSED", "JOINT_APPLICANT_SPOUSE", ",\"reconfirmedDisposedOn\":\"2026-11-01\""),
                profileWithResolution("STILL_UNCERTAIN", "JOINT_APPLICANT_SPOUSE", "")
        );
    }

    private static String profileWithResolution(String resolution, String role, String extra) {
        return "{\"clientSchemaVersion\":2,\"ownedHomes\":[{\"ownerRole\":\"" + role
                + "\",\"homeKey\":\"h\",\"reconfirmationResolution\":\"" + resolution + "\"" + extra + "}]}";
    }
}
