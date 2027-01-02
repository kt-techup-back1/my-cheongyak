package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Set;

/** 확인일은 요청에 실제로 있는 필드로 검증하고, 무효화는 병합 후 저장될 사실을 비교합니다. */
@Component
final class ProfileConfirmationPolicy {
    private static final Set<String> YEARS = Set.of("incomeReferenceYear", "assetReferenceYear");
    private static final Group HOUSEHOLD = new Group("householdConfirmedOn",
            Set.of("applyingWith", "birthDate", "maritalStatus", "marriagePlannedOn", "isHouseholder", "householdSize",
                    "childCount", "unbornChildCount", "isSingleParentHousehold", "householdMembersComplete", "household"),
            Set.of("birthDate", "marriedOn", "remarriedToSamePerson", "isHouseholder", "sameResidentRegisterAsApplicant"),
            Set.of("relationship", "birthDate", "joinedHouseholdOn", "sameResidentRegister", "registeredWith",
                    "actuallyResidingTogether", "isUnmarried", "overseasStayExceeded", "isAdopted", "adoptedOn"));
    private static final Group HOUSING = new Group("housingConfirmedOn",
            Set.of("ownsHome", "ownedHomePreviously", "disposedHomeOn", "hasWinningHistory", "winningHistory",
                    "hasDisqualifiedWinCancellation", "disqualifiedWonOn",
                    "householdOwnedHomeCount", "ownedHomesComplete", "ownedHomes"),
            Set.of("ownsHome", "ownedHomePreviously", "disposedHomeOn", "hasWinningHistory", "winningHistory",
                    "hasDisqualifiedWinCancellation", "disqualifiedWonOn"),
            Set.of("ownsHome", "ownsHomePreviously", "disposedHomeOn", "spouseOwnsHome", "winningHistory"));
    private static final Group INCOME = new Group("incomeAssetConfirmedOn",
            Set.of("youthStatus", "monthlyApplicantIncomeWon", "monthlyHouseholdIncomeWon", "householdAssetsWon", "realEstateAssetsWon",
                    "carValueWon", "monthlyParentIncomeWon", "parentAssetsWon", "dualIncome", "employmentStartedOn",
                    "totalEmploymentMonths", "paidIncomeTaxForFiveYears"),
            Set.of("monthlyIncomeWon", "paidIncomeTaxForFiveYears"), Set.of());
    private static final Group SUBSCRIPTION = new Group("subscriptionConfirmedOn",
            Set.of("subscriptionAccount", "residence"), Set.of("subscriptionAccount", "residence"), Set.of());
    private static final List<Group> GROUPS = List.of(HOUSEHOLD, HOUSING, INCOME, SUBSCRIPTION);

    private final ProfileCollectionPolicy gates;

    ProfileConfirmationPolicy(ProfileCollectionPolicy gates) {
        this.gates = gates;
    }

    void apply(JsonNode before, JsonNode request, ObjectNode next) {
        var previous = before.path("factConfirmationDates");
        var supplied = request.path("factConfirmationDates");
        var dates = JsonNodeFactory.instance.objectNode();
        boolean clearAll = supplied.isNull();
        boolean legacy = request.path("clientSchemaVersion").asInt(1) == 1 && supplied.isMissingNode();
        boolean changed = false;
        for (var group : GROUPS) {
            boolean different = group.changed(before, next);
            if (group == INCOME && !before.isEmpty()) {
                different |= YEARS.stream().anyMatch(year -> supplied.has(year)
                        && !same(previous.path(year), supplied.path(year)));
            }
            changed |= different;
            var date = supplied.path(group.date());
            boolean fresh = date.isString() && !date.equals(previous.path(group.date()));
            if (fresh && !complete(group, request, next)) {
                throw ApiException.invalidRequest();
            }
            boolean clear = clearAll || date.isNull() || (different && !fresh && !before.isEmpty());
            if (!clear) {
                copy(dates, group.date(), supplied, previous);
                if (group == INCOME) {
                    for (var year : YEARS) {
                        copy(dates, year, supplied, previous);
                    }
                }
            }
        }
        if (legacy && !changed && !request.has("factAsOfDate") && before.has("factAsOfDate")) {
            next.set("factAsOfDate", before.get("factAsOfDate"));
        }
        if (!legacy || !dates.isEmpty() || (changed && !before.isEmpty())) {
            next.remove("factAsOfDate");
        }
        if (dates.isEmpty()) {
            next.remove("factConfirmationDates");
        } else {
            next.set("factConfirmationDates", dates);
        }
    }

    private static void copy(ObjectNode target, String field, JsonNode input, JsonNode previous) {
        var value = input.has(field) ? input.get(field) : previous.path(field);
        if (!value.isMissingNode() && !value.isNull()) {
            target.set(field, value);
        }
    }

    private boolean complete(Group group, JsonNode input, JsonNode next) {
        if (group == HOUSEHOLD) {
            // 태아 수는 별도 동의를 거부할 수 있는 선택 항목이라 비어 있어도 확인일을 막지 않습니다.
            if (!answered(input, "maritalStatus", "applyingWith")) {
                return false;
            }
            if (gates.familyEnabled()) {
                if (!answered(input, "householdSize", "childCount", "householdMembersComplete")
                        || input.path("household").size() != next.path("household").size()
                        || input.path("household").valueStream()
                            .anyMatch(row -> !answered(row, "relationship", "birthDate", "sameResidentRegister"))) {
                    return false;
                }
                if ("MARRIED".equals(input.path("maritalStatus").asString())
                        && !answered(input.path("spouse"), "marriedOn", "sameResidentRegisterAsApplicant")) {
                    return false;
                }
            }
            return !"PRE_MARRIED".equals(input.path("maritalStatus").asString()) || answered(input, "marriagePlannedOn");
        }
        if (group == HOUSING) {
            if (!answered(input, "ownsHome", "ownedHomePreviously", "hasWinningHistory")
                    || (gates.familyEnabled() && !answered(input, "householdOwnedHomeCount"))
                    || (input.path("ownedHomePreviously").asBoolean(false) && !answered(input, "disposedHomeOn"))
                    || (input.path("hasWinningHistory").asBoolean(false) && input.path("winningHistory").isEmpty())) {
                return false;
            }
            return !input.path("ownsHome").asBoolean(false) || (answered(input, "ownedHomesComplete")
                    && !input.path("ownedHomes").isEmpty()
                    && input.path("ownedHomes").valueStream().allMatch(row -> answered(row, "ownerRole", "assetKind", "housingKind")));
        }
        if (group == INCOME) {
            return answered(input, "monthlyHouseholdIncomeWon", "householdAssetsWon", "realEstateAssetsWon", "carValueWon")
                    && answered(input.path("factConfirmationDates"), "incomeReferenceYear", "assetReferenceYear")
                    && (!"SPOUSE".equals(next.path("applyingWith").asString("")) || answered(input, "dualIncome"))
                    && (!gates.familyEnabled() || !input.path("dualIncome").asBoolean(false)
                        || answered(input.path("spouse"), "monthlyIncomeWon"))
                    && (!answered(input, "youthStatus") || answered(input, "employmentStartedOn", "totalEmploymentMonths"));
        }
        return completeSubscription(input.path("subscriptionAccount"), input.path("residence"));
    }

    private static boolean completeSubscription(JsonNode account, JsonNode residence) {
        var current = residence.path("current");
        if (!answered(account, "hasAccount") || !answered(current, "sidoCode", "sigunguCode")) {
            return false;
        }
        if (Set.of("11", "41").contains(current.path("sidoCode").asString())
                && (residence.path("continuousSince").isEmpty()
                    || residence.path("continuousSince").valueStream().anyMatch(row -> !answered(row, "since")))) {
            return false;
        }
        if ("YES".equals(residence.path("overseasStayExceeded").asString(""))
                && !answered(residence, "overseasStayBusinessExempt", "currentlyInKorea")) {
            return false;
        }
        if (!account.path("hasAccount").asBoolean()) {
            return true;
        }
        if (!answered(account, "type", "openedOn")) {
            return false;
        }
        return switch (account.path("type").asString()) {
            case "SUBSCRIPTION_DEPOSIT" -> answered(account, "depositWon");
            case "SUBSCRIPTION_INSTALLMENT", "HOUSING_SUBSCRIPTION_SAVINGS" ->
                    answered(account, "recognizedPaymentCount", "recognizedPaymentWon");
            default -> false;
        };
    }

    private static boolean answered(JsonNode row, String... fields) {
        for (var name : fields) {
            if (!row.has(name) || row.path(name).isNull()) {
                return false;
            }
        }
        return true;
    }

    private record Group(String date, Set<String> fields, Set<String> spouse, Set<String> household) {
        boolean changed(JsonNode before, JsonNode next) {
            for (var field : fields) {
                if ("applyingWith".equals(field) && !next.has(field) && "ALONE".equals(before.path(field).asString(""))) {
                    continue;
                }
                // 동의를 철회해 태아 수만 지우는 것은 가구 사실 변경이 아닙니다.
                if ("unbornChildCount".equals(field) && !answered(next, field)) {
                    continue;
                }
                if (!"household".equals(field) && !same(before.path(field), next.path(field))) {
                    return true;
                }
            }
            for (var field : spouse) {
                // ALONE 전환으로 배우자 제58조 답변만 비우는 것은 주택 사실 변경이 아닙니다.
                if (ProfileReplacementInput.CANCELLATION_FIELDS.contains(field)
                        && "ALONE".equals(next.path("applyingWith").asString("ALONE"))
                        && (!next.path("spouse").has(field) || next.path("spouse").path(field).isNull())) {
                    continue;
                }
                if (!same(before.path("spouse").path(field), next.path("spouse").path(field))) {
                    return true;
                }
            }
            if (!household.isEmpty()) {
                var old = before.path("household");
                var current = next.path("household");
                if (old.size() != current.size()) {
                    return true;
                }
                for (var member : current) {
                    var key = member.path("memberKey");
                    var prior = old.valueStream().filter(row -> key.isString() && key.equals(row.path("memberKey")))
                            .findFirst();
                    if (prior.isEmpty() || household.stream().anyMatch(f -> !same(prior.get().path(f), member.path(f)))) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    // 미입력은 null/생략으로 표현될 수 있습니다. 0과 false는 실제 입력입니다.
    static boolean same(JsonNode a, JsonNode b) {
        if (a.isNumber() && b.isNumber()) {
            return a.decimalValue().compareTo(b.decimalValue()) == 0;
        }
        if (a.isObject() || b.isObject()) {
            return a.properties().stream().allMatch(e -> same(e.getValue(), b.path(e.getKey())))
                    && b.properties().stream().allMatch(e -> same(a.path(e.getKey()), e.getValue()));
        }
        if (a.isArray() || b.isArray()) {
            if (a.size() != b.size()) {
                return false;
            }
            for (int i = 0; i < a.size(); i++) {
                if (!same(a.path(i), b.path(i))) {
                    return false;
                }
            }
            return true;
        }
        return a.equals(b) || ((a.isMissingNode() || a.isNull()) && (b.isMissingNode() || b.isNull()));
    }
}
