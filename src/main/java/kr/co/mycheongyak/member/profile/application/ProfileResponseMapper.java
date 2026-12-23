package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.HashMap;

/** 분석용 답변을 소유자별 이력과 안정 키가 있는 Profile 응답으로 조립합니다. */
@Component
class ProfileResponseMapper {
    private final JsonMapper json;

    ProfileResponseMapper(JsonMapper json) {
        this.json = json;
    }

    ObjectNode map(long revision, ProfileAnswersSnapshot answers) {
        var profile = facts(answers.applicant());
        profile.put("revision", revision);
        profile.put("applyingWith", answers.applyingWith().name());
        profile.set("maritalStatus", json.valueToTree(answers.maritalStatus()));
        if (answers.confirmationDates() != null) {
            var dates = facts(answers.confirmationDates());
            if (answers.confirmationDates().factAsOfDate() != null) {
                profile.set("factAsOfDate", dates.get("factAsOfDate"));
            }
            dates.remove("factAsOfDate");
            if (answers.confirmationDates().factAsOfDate() == null
                    || dates.properties().stream().anyMatch(field -> !field.getValue().isNull())) {
                profile.set("factConfirmationDates", dates);
            }
        }
        addDetails(profile, answers.residence(), answers.subscription());

        var spouse = answers.spouse();
        if (spouse != null) {
            var partner = facts(spouse.facts());
            addDetails(partner, spouse.residence(), spouse.subscription());
            profile.set("spouse", partner);
        }
        var members = new HashMap<String, ObjectNode>();
        var household = profile.putArray("household");
        for (var member : answers.household()) {
            var row = facts(member.facts()).put("memberKey", member.memberKey());
            if (row.has("ownedHomePreviously")) {
                row.set("ownsHomePreviously", row.remove("ownedHomePreviously"));
            }
            row.putArray("winningHistory");
            members.put(member.memberKey(), row);
            household.add(row);
        }
        for (var win : answers.winnings()) {
            var owner = switch (win.role()) {
                case APPLICANT -> profile;
                case SPOUSE -> profile.withObject("spouse");
                case HOUSEHOLD_MEMBER -> members.get(win.memberKey());
            };
            owner.withArray("winningHistory").add(facts(win.facts()));
        }
        var homes = profile.putArray("ownedHomes");
        for (var home : answers.homes()) {
            var row = facts(home.facts()).put("homeKey", home.homeKey())
                    .put("ownerRole", home.role().name())
                    .put("ownershipNeedsReconfirmation", home.ownershipNeedsReconfirmation());
            if (home.memberKey() != null) {
                row.put("ownerMemberKey", home.memberKey());
            }
            homes.add(row);
        }
        return profile;
    }

    private ObjectNode facts(Record facts) {
        ObjectNode node = facts == null ? json.createObjectNode() : json.valueToTree(facts);
        if (node.has("paidIncomeTaxFiveYears")) {
            node.set("paidIncomeTaxForFiveYears", node.remove("paidIncomeTaxFiveYears"));
        }
        return node;
    }

    private void addDetails(ObjectNode person, Residence residence, Subscription subscription) {
        person.putArray("winningHistory");
        if (residence != null) {
            var address = person.putObject("residence");
            address.putObject("current").put("sidoCode", residence.currentSidoCode())
                    .put("sigunguCode", residence.currentSigunguCode());
            address.set("overseasStayExceeded", json.valueToTree(residence.overseasStayExceeded()));
            address.set("overseasStayBusinessExempt", json.valueToTree(residence.overseasStayBusinessExempt()));
            address.set("currentlyInKorea", json.valueToTree(residence.currentlyInKorea()));
            var periods = address.putArray("continuousSince");
            if (residence.continuousSidoCode() != null) {
                periods.addObject().put("level", "SIDO").put("regionCode", residence.continuousSidoCode())
                        .set("since", json.valueToTree(residence.continuousSidoSince()));
            }
            if (residence.continuousHousingAreaCode() != null) {
                periods.addObject().put("level", "HOUSING_AREA").put("regionCode", residence.continuousHousingAreaCode())
                        .set("since", json.valueToTree(residence.continuousHousingAreaSince()));
            }
        }
        if (subscription != null) {
            var account = person.putObject("subscriptionAccount");
            facts(subscription).properties().forEach(field -> {
                String name = field.getKey().substring("account".length());
                account.set(Character.toLowerCase(name.charAt(0)) + name.substring(1), field.getValue());
            });
        }
    }
}
