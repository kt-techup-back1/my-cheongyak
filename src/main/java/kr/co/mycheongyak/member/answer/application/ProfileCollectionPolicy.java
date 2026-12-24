package kr.co.mycheongyak.member.answer.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/** 민감·가족 정보 수집 가능 여부를 비회원·회원·이관 입구에서 같은 기준으로 확인합니다. */
@Component
public class ProfileCollectionPolicy {
    private static final Set<String> FAMILY_OWNER_ROLES = Set.of(
            "SPOUSE", "JOINT_APPLICANT_SPOUSE", "HOUSEHOLD_MEMBER", "JOINT_WITH_HOUSEHOLD");

    private final boolean sensitiveEnabled;
    private final boolean familyEnabled;

    public ProfileCollectionPolicy(
            @Value("${my-cheongyak.privacy.sensitive-profile-collection-enabled:false}") boolean sensitiveEnabled,
            @Value("${my-cheongyak.privacy.family-profile-collection-enabled:false}") boolean familyEnabled) {
        this.sensitiveEnabled = sensitiveEnabled;
        this.familyEnabled = familyEnabled;
    }

    /** 전송 또는 이관하려는 답변만 검사합니다. 누락·null·빈 가족 목록은 기존 가족 사실을 수집하지 않습니다. */
    public void requireAllowed(JsonNode answers) {
        if (!sensitiveEnabled && supplied(answers.path("unbornChildCount"))) {
            throw ApiException.invalidRequest();
        }
        if (!familyEnabled && containsFamilyInformation(answers)) {
            throw ApiException.invalidRequest();
        }
    }

    public boolean familyEnabled() {
        return familyEnabled;
    }

    public boolean sensitiveEnabled() {
        return sensitiveEnabled;
    }

    private static boolean containsFamilyInformation(JsonNode answers) {
        for (String name : Set.of("spouse", "household", "childCount", "householdSize",
                "householdOwnedHomeCount", "householdMembersComplete")) {
            if (supplied(answers.path(name))) {
                return true;
            }
        }
        for (String name : Set.of("ownedHomes", "winningHistory")) {
            for (JsonNode entry : answers.path(name)) {
                if (FAMILY_OWNER_ROLES.contains(entry.path("ownerRole").asString(""))
                        || supplied(entry.path("ownerMemberKey")) || supplied(entry.path("householdMemberIndex"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean supplied(JsonNode value) {
        return !value.isMissingNode() && !value.isNull() && !((value.isArray() || value.isObject()) && value.isEmpty());
    }
}
