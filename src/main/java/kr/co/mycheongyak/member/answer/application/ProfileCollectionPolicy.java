package kr.co.mycheongyak.member.answer.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;

/** 민감·가족 정보 수집 가능 여부를 비회원·회원·이관 입구에서 같은 기준으로 확인합니다. */
@Component
public class ProfileCollectionPolicy {
    private static final Set<String> FAMILY_FIELDS = Set.of("spouse", "household", "childCount", "householdSize",
            "householdOwnedHomeCount", "householdMembersComplete");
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

    /**
     * 이미 저장된 비회원 답변을 분석할 때, 지금 수집하지 않는 항목을 미입력으로 바꾼 복사본을 돌려줍니다.
     * 가족 명의가 섞인 주택 목록은 일부만 지우면 "주택 없음"으로 잘못 판정할 수 있어 목록과 완료 여부를 함께 뺍니다.
     */
    public JsonNode withoutDisallowed(JsonNode answers) {
        if (!(answers.deepCopy() instanceof ObjectNode copy)) {
            return answers;
        }
        if (!sensitiveEnabled) {
            copy.remove("unbornChildCount");
        }
        if (!familyEnabled) {
            FAMILY_FIELDS.forEach(copy::remove);
            if (containsFamilyOwner(copy.path("ownedHomes"))) {
                copy.remove("ownedHomes");
                copy.remove("ownedHomesComplete");
            }
            if (containsFamilyOwner(copy.path("winningHistory"))) {
                copy.remove("winningHistory");
                copy.remove("hasWinningHistory");
            }
        }
        return copy;
    }

    public boolean familyEnabled() {
        return familyEnabled;
    }

    private static boolean containsFamilyInformation(JsonNode answers) {
        return FAMILY_FIELDS.stream().anyMatch(name -> supplied(answers.path(name)))
                || containsFamilyOwner(answers.path("ownedHomes")) || containsFamilyOwner(answers.path("winningHistory"));
    }

    private static boolean containsFamilyOwner(JsonNode entries) {
        return entries.valueStream().anyMatch(entry -> FAMILY_OWNER_ROLES.contains(entry.path("ownerRole").asString(""))
                || supplied(entry.path("ownerMemberKey")) || supplied(entry.path("householdMemberIndex")));
    }

    private static boolean supplied(JsonNode value) {
        return !value.isMissingNode() && !value.isNull() && !((value.isArray() || value.isObject()) && value.isEmpty());
    }
}
