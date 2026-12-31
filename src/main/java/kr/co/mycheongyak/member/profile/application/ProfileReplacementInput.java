package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;

final class ProfileReplacementInput {
    static final Set<String> CANCELLATION_FIELDS = Set.of("hasDisqualifiedWinCancellation", "disqualifiedWonOn");
    private static final Set<String> EXTENSIONS = Set.of("maritalStatus", "householdMembersComplete",
            "householdOwnedHomeCount", "ownedHomesComplete", "ownedHomes", "monthlyApplicantIncomeWon",
            "unbornChildCount", "isSingleParentHousehold", "employmentStartedOn", "totalEmploymentMonths",
            "household", "winningHistory", "spouse", "hasDisqualifiedWinCancellation", "disqualifiedWonOn");
    private static final Set<String> PARTNER = Set.of("remarriedToSamePerson", "sameResidentRegisterAsApplicant", "ownedHomePreviously",
            "disposedHomeOn", "hasWinningHistory", "winningHistory", "monthlyIncomeWon", "paidIncomeTaxForFiveYears",
            "hasDisqualifiedWinCancellation", "disqualifiedWonOn");
    private static final Set<String> MEMBER = Set.of("ownsHomePreviously", "disposedHomeOn", "sameResidentRegister",
            "registeredWith", "actuallyResidingTogether", "isUnmarried", "overseasStayExceeded", "spouseOwnsHome",
            "isAdopted", "adoptedOn", "winningHistory");

    private ProfileReplacementInput() { }

    /** v1의 생략된 명의를 먼저 복원하고, 저장된 값이 섞이기 전에 직접 제출한 답변만 검사합니다. */
    static ObjectNode prepare(JsonNode before, JsonNode request) {
        ObjectNode next = (ObjectNode) request.deepCopy();
        if (request.path("clientSchemaVersion").asInt(1) == 1 && !request.has("applyingWith") && before.has("applyingWith")) {
            next.set("applyingWith", before.get("applyingWith"));
        }
        var spouse = request.path("spouse");
        if ("ALONE".equals(next.path("applyingWith").asString("ALONE"))
                && CANCELLATION_FIELDS.stream().anyMatch(field -> spouse.has(field) && !spouse.path(field).isNull())) {
            throw ApiException.invalidRequest();
        }
        return next;
    }

    static ObjectNode merge(JsonNode before, JsonNode request) {
        ObjectNode next = prepare(before, request);
        boolean legacy = request.path("clientSchemaVersion").asInt(1) == 1;
        boolean reset = resetsPartner(before, request);
        if (!legacy && !reset && before.has("spouse")) {
            // 배우자를 복원하기 전에 원본 요청에서 공동 소유 주택의 동시 누락을 확인합니다.
            if (!request.path("spouse").isObject() && before.path("ownedHomes").valueStream()
                    .anyMatch(home -> "JOINT_APPLICANT_SPOUSE".equals(home.path("ownerRole").asString())
                            && byKey(request.path("ownedHomes"), "homeKey", home) == null)) {
                throw ApiException.stateConflict();
            }
        }
        if (legacy) {
            if (request.path("spouse").isNull() && before.has("spouse") && !reset) {
                throw ApiException.stateConflict();
            }
            preserve(before, next, EXTENSIONS);
            preserveDetails(before, next);
            if (!reset && next.path("spouse") instanceof ObjectNode partner) {
                preserve(before.path("spouse"), partner, PARTNER);
                preserveDetails(before.path("spouse"), partner);
            }
            for (var person : next.path("household")) {
                var old = byKey(before.path("household"), "memberKey", person);
                if (old != null) {
                    preserve(old, (ObjectNode) person, MEMBER);
                }
            }
            for (var home : before.path("ownedHomes")) {
                if (reset && Set.of("SPOUSE", "JOINT_APPLICANT_SPOUSE").contains(home.path("ownerRole").asString())) {
                    continue;
                }
                if (byKey(next.path("ownedHomes"), "homeKey", home) == null) {
                    throw ApiException.stateConflict();
                }
            }
        }
        var status = next.path("maritalStatus").asString("");
        var mode = next.path("applyingWith").asString("ALONE");
        if (reset) {
            resetPartnerHomes(before, request, next);
            // 새 배우자에게 이전 배우자의 통장·소득·당첨 이력이 섞이지 않도록 원본 요청만 사용합니다.
            next.remove("spouse");
            if (request.path("spouse").isObject()) {
                if (!request.path("spouseResetConfirmed").asBoolean(false)) {
                    throw ApiException.invalidRequest();
                }
                next.set("spouse", request.get("spouse").deepCopy());
            }
            return next;
        }
        // v1은 생략한 혼인 상태를 복원한 뒤에도 불명확하면 기존 배우자를 삭제할 수 없습니다.
        if ("ALONE".equals(mode) && before.has("spouse") && !next.path("maritalStatus").isString()) {
            throw ApiException.stateConflict();
        }
        if ("ALONE".equals(mode) && Set.of("MARRIED", "PRE_MARRIED").contains(status) && before.has("spouse")) {
            if (!next.path("spouse").isObject()) {
                next.set("spouse", before.path("spouse").deepCopy());
            }
            var partner = (ObjectNode) next.path("spouse");
            var previous = before.path("spouse");
            if (!"ALONE".equals(before.path("applyingWith").asString("ALONE"))) {
                // 명의만 바꾸는 경우 배우자의 법적 세대 정보와 통장은 생략해도 유지합니다.
                preserve(previous, partner, Set.of("marriedOn", "remarriedToSamePerson", "ownsHome", "ownedHomePreviously", "disposedHomeOn",
                        "sameResidentRegisterAsApplicant", "winningHistory", "hasWinningHistory"));
            }
            preserve(previous, partner, Set.of("subscriptionAccount"));
            CANCELLATION_FIELDS.forEach(partner::remove);
        }
        return next;
    }

    private static void resetPartnerHomes(JsonNode before, JsonNode request, ObjectNode next) {
        // 배우자 단독 주택은 이전 배우자의 키를 재사용하지 않습니다.
        var retained = next.putArray("ownedHomes");
        var requested = request.path("ownedHomes");
        if (requested.isMissingNode()) {
            for (var home : before.path("ownedHomes")) {
                if (!"SPOUSE".equals(home.path("ownerRole").asString())) {
                    retained.add(home.deepCopy());
                }
            }
            return;
        }
        for (var home : requested) {
            var old = byKey(before.path("ownedHomes"), "homeKey", home);
            if (old != null && "SPOUSE".equals(old.path("ownerRole").asString())) {
                throw ApiException.invalidRequest();
            }
            String role = home.path("ownerRole").asString("");
            boolean assignsPartner = "SPOUSE".equals(role)
                    || ("JOINT_APPLICANT_SPOUSE".equals(role) && (old == null
                    || "KEEP_AS_JOINT".equals(home.path("reconfirmationResolution").asString(""))));
            if (assignsPartner && Set.of("SINGLE", "DIVORCED", "WIDOWED")
                    .contains(next.path("maritalStatus").asString(""))) {
                throw ApiException.invalidRequest();
            }
            retained.add(home.deepCopy());
        }
    }

    /** 삭제로 새로 재확인 대상이 되는 주택도 같은 요청에서 명시적으로 처리할 수 있습니다. */
    static JsonNode pendingView(JsonNode before, ObjectNode next, boolean reset) {
        var view = before.deepCopy();
        var members = next.path("household").valueStream().map(row -> row.path("memberKey").asString(""))
                .collect(java.util.stream.Collectors.toSet());
        int retained = 0;
        for (var row : view.path("ownedHomes")) {
            String role = row.path("ownerRole").asString();
            var owner = row.path("ownerMemberKey");
            boolean leaving = owner.isString() && !members.contains(owner.asString());
            var submitted = byKey(next.path("ownedHomes"), "homeKey", row);
            if (leaving && "HOUSEHOLD_MEMBER".equals(role) && submitted != null) {
                throw ApiException.invalidRequest();
            }
            if ((reset && "JOINT_APPLICANT_SPOUSE".equals(role)) || (leaving && "JOINT_WITH_HOUSEHOLD".equals(role))) {
                var pending = (ObjectNode) row;
                pending.put("ownershipNeedsReconfirmation", true);
                pending.remove("ownerMemberKey");
                if (submitted == null) {
                    if (!next.path("ownedHomes").isArray()) {
                        next.putArray("ownedHomes");
                    }
                    next.withArray("ownedHomes").insert(retained++, pending.deepCopy());
                }
            }
        }
        return view;
    }

    static boolean resetsPartner(JsonNode before, JsonNode request) {
        return request.path("spouseResetConfirmed").asBoolean(false)
                || Set.of("DIVORCED", "WIDOWED", "SINGLE").contains(request.path("maritalStatus").asString(""))
                && (before.has("spouse") || Set.of("MARRIED", "PRE_MARRIED").contains(before.path("maritalStatus").asString("")));
    }

    static JsonNode byKey(JsonNode rows, String field, JsonNode item) {
        var key = item.path(field);
        return rows.valueStream().filter(row -> key.isString() && key.equals(row.path(field)))
                .findFirst().orElse(null);
    }

    private static void preserveDetails(JsonNode before, ObjectNode next) {
        preserveNested(before, next, "subscriptionAccount", Set.of("wasUsedForWinning"));
        preserveNested(before, next, "residence", Set.of("overseasStayBusinessExempt", "currentlyInKorea"));
    }

    private static void preserveNested(JsonNode before, ObjectNode next, String name, Set<String> fields) {
        if (!next.has(name)) {
            preserve(before, next, Set.of(name));
        } else if (next.path(name) instanceof ObjectNode child) {
            preserve(before.path(name), child, fields);
        }
    }

    private static void preserve(JsonNode before, ObjectNode next, Set<String> fields) {
        for (var field : fields) {
            if (!next.has(field) && before.has(field)) {
                next.set(field, before.get(field).deepCopy());
            }
        }
    }
}
