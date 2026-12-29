package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMember;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberProfile;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouse;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecord;
import kr.co.mycheongyak.member.profile.persistence.ProfileResidence;
import kr.co.mycheongyak.member.profile.persistence.ProfileSubscription;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 각 입력 스키마로 검증한 후 안정 키와 명시적 사실을 첫 저장 형식으로 변환합니다. */
@Component
class ProfileDraftMapper {
    private final JsonMapper mapper;
    private final ProfileAnswerValidator validator;
    private final ProfileConfirmationPolicy confirmations;

    public ProfileDraftMapper(JsonMapper mapper, ProfileAnswerValidator validator, ProfileConfirmationPolicy confirmations) {
        this.mapper = mapper;
        this.validator = validator;
        this.confirmations = confirmations;
    }

    /**
     * 비회원 첫 통합 답변은 통장 종류만 받고 분석은 보유 여부({@code hasAccount})가 true일 때만 통장을 읽습니다.
     * 그래서 분석하거나 이관하기 전에 종류로 보유 여부를 정합니다. 예: NONE → false, 그 밖의 종류 → true.
     * 종류에 답하지 않았으면 비워 두고, 답변에 이미 있는 보유 여부는 바꾸지 않습니다.
     */
    static JsonNode withAccountOwnership(JsonNode answers) {
        if (answers.path("subscriptionAccount") instanceof ObjectNode account
                && account.path("type").isString() && !account.has("hasAccount")) {
            account.put("hasAccount", !"NONE".equals(account.path("type").asString()));
        }
        return answers;
    }

    ProfileDraftStorage.Draft map(JsonNode answers) {
        validator.validateGuest(answers);
        return mapValidated(answers);
    }

    ProfileDraftStorage.Draft mapForImport(JsonNode answers) {
        validator.validateGuest(answers);
        return mapNewProfile(answers);
    }

    ProfileDraftStorage.Draft mapMember(JsonNode answers) {
        validator.validateMember(answers);
        return mapNewProfile(answers);
    }

    private ProfileDraftStorage.Draft mapNewProfile(JsonNode answers) {
        var before = mapper.createObjectNode();
        var next = ProfileReplacementInput.prepare(before, answers);
        confirmations.apply(before, answers, next);
        return mapValidatedMember(next);
    }

    ProfileDraftStorage.Draft mapValidatedMember(JsonNode answers) {
        return mapValidated(answers);
    }

    private ProfileDraftStorage.Draft mapValidated(JsonNode answers) {
        var household = new ArrayList<ProfileDraftStorage.HouseholdMember>();
        var winnings = new ArrayList<ProfileDraftStorage.Winning>();
        readWins(winnings, answers, MemberWinningRecord.OwnerRole.APPLICANT, null);
        for (var member : answers.path("household")) {
            String key = member.path("memberKey").isString()
                    ? member.path("memberKey").asString() : UUID.randomUUID().toString();
            household.add(new ProfileDraftStorage.HouseholdMember(key, facts(member, MemberHouseholdMember.Facts.class)));
            readWins(winnings, member, MemberWinningRecord.OwnerRole.HOUSEHOLD_MEMBER, key);
        }

        var homes = new ArrayList<ProfileDraftStorage.Home>();
        for (var home : answers.path("ownedHomes")) {
            String memberKey = text(home.path("ownerMemberKey"));
            if (memberKey == null && home.path("householdMemberIndex").isIntegralNumber()) {
                memberKey = household.get(home.path("householdMemberIndex").intValue()).memberKey();
            }
            homes.add(new ProfileDraftStorage.Home(text(home.path("homeKey")),
                    MemberOwnedHome.OwnerRole.valueOf(home.path("ownerRole").asString()), memberKey,
                    facts(home, MemberOwnedHome.Facts.class)));
        }
        var mode = MemberProfile.ApplyingWith.valueOf(answers.path("applyingWith").asString("ALONE"));
        String maritalStatus = text(answers.path("maritalStatus"));
        var marital = maritalStatus == null ? null : MemberProfile.MaritalStatus.valueOf(maritalStatus);
        var partner = answers.path("spouse");
        ProfileDraftStorage.Spouse spouse = null;
        if (partner.isObject() && retainsSpouse(mode, marital)) {
            spouse = new ProfileDraftStorage.Spouse(facts(partner, MemberProfileSpouse.Facts.class),
                    residence(partner.path("residence")), subscription(partner.path("subscriptionAccount")));
            readWins(winnings, partner, MemberWinningRecord.OwnerRole.SPOUSE, null);
        }
        var confirmation = mapper.createObjectNode();
        answers.path("factConfirmationDates").properties()
                .forEach(field -> confirmation.set(field.getKey(), field.getValue()));
        if (!answers.has("factConfirmationDates") && answers.has("factAsOfDate")) {
            confirmation.set("factAsOfDate", answers.path("factAsOfDate"));
        }
        return new ProfileDraftStorage.Draft(mode, marital, facts(answers, MemberProfile.Facts.class), facts(confirmation, MemberProfile.ConfirmationDates.class),
                residence(answers.path("residence")), subscription(answers.path("subscriptionAccount")),
                spouse, household, homes, winnings);
    }

    private static boolean retainsSpouse(MemberProfile.ApplyingWith mode, MemberProfile.MaritalStatus marital) {
        return mode != MemberProfile.ApplyingWith.ALONE
                || marital == MemberProfile.MaritalStatus.MARRIED || marital == MemberProfile.MaritalStatus.PRE_MARRIED;
    }

    private void readWins(List<ProfileDraftStorage.Winning> output, JsonNode node,
                          MemberWinningRecord.OwnerRole role, String memberKey) {
        for (var win : node.path("winningHistory")) {
            output.add(new ProfileDraftStorage.Winning(role, memberKey, facts(win, MemberWinningRecord.Facts.class)));
        }
    }

    private <T extends Record> T facts(JsonNode source, Class<T> type) {
        var target = mapper.createObjectNode();
        for (var component : type.getRecordComponents()) {
            String name = component.getName();
            if (source.has(name)) {
                target.set(name, source.path(name));
            }
        }
        return target.isEmpty() ? null : mapper.treeToValue(target, type);
    }

    private static ProfileResidence residence(JsonNode data) {
        if (!data.isObject()) {
            return null;
        }
        String sidoCode = null;
        LocalDate sidoSince = null;
        String housingCode = null;
        LocalDate housingSince = null;
        for (var entry : data.path("continuousSince")) {
            if ("SIDO".equals(entry.path("level").asString())) {
                sidoCode = text(entry.path("regionCode"));
                sidoSince = date(entry.path("since"));
            } else {
                housingCode = text(entry.path("regionCode"));
                housingSince = date(entry.path("since"));
            }
        }
        String overseas = text(data.path("overseasStayExceeded"));
        return new ProfileResidence(text(data.path("current").path("sidoCode")),
                text(data.path("current").path("sigunguCode")),
                overseas == null ? null : ProfileResidence.OverseasStay.valueOf(overseas),
                bool(data.path("overseasStayBusinessExempt")), bool(data.path("currentlyInKorea")),
                sidoCode, sidoSince, housingCode, housingSince);
    }

    private ProfileSubscription subscription(JsonNode data) {
        if (!data.isObject()) {
            return null;
        }
        var target = mapper.createObjectNode();
        data.properties().forEach(field -> {
            String name = field.getKey();
            target.set("account" + Character.toUpperCase(name.charAt(0)) + name.substring(1), field.getValue());
        });
        return mapper.treeToValue(target, ProfileSubscription.class);
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : null;
    }

    private static Boolean bool(JsonNode node) {
        return node.isBoolean() ? node.asBoolean() : null;
    }

    private static LocalDate date(JsonNode node) {
        return node.isString() ? LocalDate.parse(node.asString()) : null;
    }
}
