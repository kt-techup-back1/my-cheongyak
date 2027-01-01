package kr.co.mycheongyak.member.answer.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

/** JSON에 남은 필드 유무를 생략·명시적 null 구분에 사용하며, 구조와 공통 교차 필드 규칙을 검증합니다. */
@Component
public class ProfileAnswerValidator {
    private static final Set<String> SINGLE_STATUS = Set.of("SINGLE", "DIVORCED", "WIDOWED");
    private static final Set<String> HOUSEHOLD_OWNERS = Set.of("HOUSEHOLD_MEMBER", "JOINT_WITH_HOUSEHOLD");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final RequestSchemaValidator schemas;
    private final ProfileCollectionPolicy privacy;
    private final Clock clock;

    public ProfileAnswerValidator(RequestSchemaValidator schemas, ProfileCollectionPolicy privacy, Clock clock) {
        this.schemas = schemas;
        this.privacy = privacy;
        this.clock = clock;
    }

    public void validateGuest(JsonNode answers) {
        validate("GuestAnswers", answers);
        GuestAnswerDate.parse(answers.path("birthDate"));
        GuestAnswerDate.parse(answers.path("subscriptionAccount").path("qualifyingJoinedOn"));
        // 회원 저장과 같은 규칙: 본인만 신청하면 배우자의 제58조 답변은 받지 않습니다.
        var spouse = answers.path("spouse");
        if ("ALONE".equals(answers.path("applyingWith").asString("ALONE"))
                && Set.of("hasDisqualifiedWinCancellation", "disqualifiedWonOn").stream()
                    .anyMatch(field -> spouse.has(field) && !spouse.path(field).isNull())) {
            throw ApiException.invalidRequest();
        }
    }

    public void validateMember(JsonNode answers) {
        validate("Profile", answers);
        if (answers.path("spouseResetConfirmed").asBoolean(false) && answers.path("spouse").isObject()
                && !Set.of("MARRIED", "PRE_MARRIED").contains(answers.path("maritalStatus").asString(""))) {
            throw ApiException.invalidRequest();
        }
    }

    private void validate(String schema, JsonNode answers) {
        privacy.requireAllowed(answers);
        schemas.validate(schema, answers);
        validateMaritalStatus(answers);
        var today = LocalDate.now(clock.withZone(SEOUL));
        validateCancellation(answers, today);
        validateCancellation(answers.path("spouse"), today);
        rejectFuture(answers.path("birthDate"), today);
        rejectFuture(answers.path("spouse").path("birthDate"), today);
        for (var member : answers.path("household")) {
            rejectFuture(member.path("birthDate"), today);
        }
        rejectFuture(answers.path("factAsOfDate"), today);
        var dates = answers.path("factConfirmationDates");
        if ("Profile".equals(schema) && (dates.path("incomeReferenceYear").asInt(0) > today.getYear()
                || dates.path("assetReferenceYear").asInt(0) > today.getYear())) {
            throw ApiException.invalidRequest();
        }
        for (String group : Set.of("householdConfirmedOn", "housingConfirmedOn",
                "incomeAssetConfirmedOn", "subscriptionConfirmedOn")) {
            rejectFuture(dates.path(group), today);
        }
        ResidenceValidator.validate(answers.path("residence"), false);
        ResidenceValidator.validate(answers.path("spouse").path("residence"), false);
        validateHomeReferences(answers, "Profile".equals(schema), today);
    }

    /** 새로 수집한 원본 입력은 이미 검사했습니다. 서버가 보존한 주택을 포함한 크기와 복원한 혼인 상태를 확인합니다. */
    public void validateMergedMember(JsonNode answers) {
        schemas.validate("Profile", answers);
        validateMaritalStatus(answers);
        var today = LocalDate.now(clock.withZone(SEOUL));
        validateCancellation(answers, today);
        validateCancellation(answers.path("spouse"), today);
    }

    private static void validateCancellation(JsonNode person, LocalDate today) {
        var date = person.path("disqualifiedWonOn");
        if (date.isString() && !person.path("hasDisqualifiedWinCancellation").asBoolean(false)) {
            throw ApiException.invalidRequest();
        }
        rejectFuture(date, today);
    }

    private static void validateMaritalStatus(JsonNode answers) {
        String maritalStatus = answers.path("maritalStatus").asString("");
        String applyingWith = answers.path("applyingWith").asString("ALONE");
        if ((SINGLE_STATUS.contains(maritalStatus) && !"ALONE".equals(applyingWith))
                || ("MARRIED".equals(maritalStatus) && "FIANCE".equals(applyingWith))
                || ("PRE_MARRIED".equals(maritalStatus) && "SPOUSE".equals(applyingWith))) {
            throw ApiException.invalidRequest();
        }
    }

    private static void validateHomeReferences(JsonNode answers, boolean memberProfile, LocalDate today) {
        var household = answers.path("household");
        var memberKeys = new HashSet<String>();
        for (var member : household) {
            rememberKey(member.path("memberKey"), memberKeys);
        }
        var homeKeys = new HashSet<String>();
        for (var home : answers.path("ownedHomes")) {
            rememberKey(home.path("homeKey"), homeKeys);
            validateReconfirmation(home, memberProfile && answers.path("clientSchemaVersion").asInt(1) == 2, today);
            String ownerRole = home.path("ownerRole").asString();
            var key = home.path("ownerMemberKey");
            var index = home.path("householdMemberIndex");
            boolean hasKey = key.isString();
            boolean hasIndex = index.isIntegralNumber();
            if (home.has("ownershipNeedsReconfirmation")
                    || (!HOUSEHOLD_OWNERS.contains(ownerRole) && (hasKey || hasIndex))
                    || ("HOUSEHOLD_MEMBER".equals(ownerRole) && !hasKey && !hasIndex)
                    || (hasKey && key.asString().isBlank())
                    || (hasKey && household.isArray() && !memberKeys.contains(key.asString()))
                    || (hasIndex && (!household.isArray() || index.intValue() >= household.size()))
                    || (hasIndex && hasKey && !key.equals(household.get(index.intValue()).path("memberKey")))) {
                throw ApiException.invalidRequest();
            }
        }
    }

    private static void validateReconfirmation(JsonNode home, boolean versionTwo, LocalDate today) {
        var resolution = home.path("reconfirmationResolution");
        var disposedOn = home.path("reconfirmedDisposedOn");
        if (!resolution.isString()) {
            if (disposedOn.isString()) {
                throw ApiException.invalidRequest();
            }
            return;
        }
        if (!versionTwo || !home.path("homeKey").isString()) {
            throw ApiException.invalidRequest();
        }
        String role = home.path("ownerRole").asString();
        switch (resolution.asString()) {
            case "KEEP_AS_SOLE_APPLICANT" -> {
                if (!"APPLICANT".equals(role)) {
                    throw ApiException.invalidRequest();
                }
            }
            case "KEEP_AS_JOINT" -> {
                if (!Set.of("JOINT_APPLICANT_SPOUSE", "JOINT_WITH_HOUSEHOLD").contains(role)
                        || ("JOINT_WITH_HOUSEHOLD".equals(role) && !home.path("ownerMemberKey").isString())
                        || !home.path("ownershipSharePercent").isNumber()
                        || home.path("ownershipSharePercent").decimalValue().scale() > 2
                        || !home.path("hasDifferingCoOwnerTerms").isBoolean()) {
                    throw ApiException.invalidRequest();
                }
            }
            case "DISPOSED" -> {
                if (!disposedOn.isString()) {
                    throw ApiException.invalidRequest();
                }
                rejectFuture(disposedOn, today);
            }
            case "STILL_UNCERTAIN" -> { }
            default -> throw ApiException.invalidRequest();
        }
        if (!"DISPOSED".equals(resolution.asString()) && disposedOn.isString()) {
            throw ApiException.invalidRequest();
        }
    }

    private static void rememberKey(JsonNode key, Set<String> seen) {
        if (key.isString() && (key.asString().isBlank() || !seen.add(key.asString()))) {
            throw ApiException.invalidRequest();
        }
    }

    private static void rejectFuture(JsonNode value, LocalDate today) {
        if (value.isString() && LocalDate.parse(value.asString()).isAfter(today)) {
            throw ApiException.invalidRequest();
        }
    }
}
