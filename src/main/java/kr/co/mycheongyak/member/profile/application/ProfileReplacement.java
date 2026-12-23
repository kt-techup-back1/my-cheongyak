package kr.co.mycheongyak.member.profile.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;

@Component
class ProfileReplacement {
    private static final Set<String> OWNERSHIP_FIELDS = Set.of("ownerRole", "ownerMemberKey", "householdMemberIndex",
            "ownershipSharePercent", "hasDifferingCoOwnerTerms");
    private final ProfileAnswerValidator validator;
    private final ProfileConfirmationPolicy confirmations;
    private final ProfileWritePreflight preflight;
    private final ProfileDraftMapper mapper;
    private final ProfileDraftStorage storage;
    private final OwnedHomeReconfirmationStore store;
    private final MemberProfileRepository profiles;
    private final ProfileAnswerReader reader;
    private final ProfileResponseMapper responses;
    private final EntityManager entities;

    ProfileReplacement(ProfileAnswerValidator validator, ProfileWritePreflight preflight, ProfileDraftMapper mapper,
                       ProfileDraftStorage storage, OwnedHomeReconfirmationStore store, MemberProfileRepository profiles,
                       ProfileAnswerReader reader, ProfileResponseMapper responses, EntityManager entities,
                       ProfileConfirmationPolicy confirmations) {
        this.validator = validator;
        this.confirmations = confirmations;
        this.preflight = preflight;
        this.mapper = mapper;
        this.storage = storage;
        this.store = store;
        this.profiles = profiles;
        this.reader = reader;
        this.responses = responses;
        this.entities = entities;
    }

    /** 회원 잠금 후 읽은 프로필을 기준으로 처리합니다. 루트는 JDBC와 하위 행 작업이 끝날 때까지 변경하지 않습니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void replace(long memberId, JsonNode before, JsonNode request, OffsetDateTime now) {
        validator.validateMember(request);
        if (before.isEmpty() || !request.path("revision").isIntegralNumber()) {
            throw ApiException.stateConflict();
        }
        long revision = request.path("revision").longValue();
        preflight.check(memberId, new MemberProfileService.ProfileUpdate(revision,
                request.path("clientSchemaVersion").asInt(1), request.path("spouseResetConfirmed").asBoolean(false), request));
        applyReplacement(memberId, before, request, now, revision);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void replaceFromDraft(long memberId, JsonNode before, JsonNode answers, OffsetDateTime now) {
        validator.validateGuest(answers);
        // 회원의 기존 세대원이 병합되기 전에 초안 자체의 소유자 참조를 검증합니다.
        if (!answers.path("household").isArray() && answers.path("ownedHomes").valueStream()
                .anyMatch(home -> home.path("ownerMemberKey").isString())) {
            throw ApiException.invalidRequest();
        }
        preflight.checkDraft(memberId, answers);
        ObjectNode request = (ObjectNode) answers.deepCopy();
        request.remove("preferences");
        // 첫 통합 초안에서만 받던 호환 필드는 회원 프로필에 저장하지 않습니다.
        request.remove("firstTimeBuyer");
        applyReplacement(memberId, before, request, now, before.required("revision").longValue());
    }

    private void applyReplacement(long memberId, JsonNode before, JsonNode request, OffsetDateTime now, long revision) {
        var next = ProfileReplacementInput.merge(before, request);
        boolean reset = ProfileReplacementInput.resetsPartner(before, request);
        var pending = ProfileReplacementInput.pendingView(before, next, reset);
        validator.validateMergedMember(next);
        mergePendingFacts(pending, next);
        var ids = storage.replaceChildren(memberId, mapper.mapValidatedMember(next), reset);
        entities.flush();
        boolean disposed = resolveHomes(memberId, revision, pending, request, ids);
        if (disposed) {
            // 하위 변경은 위에서 flush했습니다. JDBC가 갱신한 집계값을 1차 캐시에서 다시 읽지 않도록 합니다.
            entities.clear();
        }
        // 서버가 부여한 키와 실제 저장값을 기준으로 확인일 무효화를 판단합니다.
        var saved = reader.findVersionedAnswers(memberId).orElseThrow(ApiException::stateConflict);
        var current = responses.map(saved.revision(), saved.answers());
        for (var name : Set.of("household", "ownedHomes", "winningHistory", "spouse")) {
            if (current.has(name)) {
                next.set(name, current.get(name));
            } else {
                next.remove(name);
            }
        }
        if (!disposed && !request.has("ownsHome") && request.path("ownedHomes").valueStream()
                .anyMatch(row -> "KEEP_AS_SOLE_APPLICANT".equals(row.path("reconfirmationResolution").asString("")))) {
            // 단독 소유 재확인은 명의만 바꿉니다. 보유 여부를 생략하면 교체 전 답변을 유지합니다.
            next.set("ownsHome", before.get("ownsHome"));
        }
        if (disposed) {
            applyDisposal(before, request, next, current);
        }
        confirmations.apply(before, request, next);
        var draft = mapper.mapValidatedMember(next);
        var profile = profiles.findById(memberId).orElseThrow(ApiException::stateConflict);
        if (profile.revision() != revision) {
            throw ApiException.stateConflict();
        }
        profile.recordMaritalStatus(draft.maritalStatus(), draft.applyingWith(), now);
        profile.replaceFacts(draft.facts(), draft.dates(), draft.residence(), draft.subscription(), now);
        entities.flush();
        // 고정 시계에서 updatedAt까지 같으면 Hibernate가 UPDATE를 생략합니다. 이 경우에만 버전 잠금을 씁니다.
        if (profile.revision() == revision) {
            entities.lock(profile, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        }
        // Reload all-null embeddables in the same form as a subsequent GET.
        entities.refresh(profile);
    }

    private static void applyDisposal(JsonNode before, JsonNode request, ObjectNode next, ObjectNode current) {
        // 처분 쿼리는 기존 완전성을 사용하므로 최종 목록과 요청의 완전성으로 다시 판단합니다.
        if (!request.has("ownedHomesComplete") && before.has("ownedHomesComplete")) {
            next.set("ownedHomesComplete", before.get("ownedHomesComplete"));
        }
        boolean retained = current.path("ownedHomes").valueStream().anyMatch(home ->
                Set.of("APPLICANT", "JOINT_APPLICANT_SPOUSE", "JOINT_WITH_HOUSEHOLD")
                        .contains(home.path("ownerRole").asString()));
        if (next.path("ownedHomesComplete").asBoolean(false) && !retained) {
            current.put("ownsHome", false);
        } else {
            current.set("ownsHome", before.get("ownsHome"));
        }
        for (var name : Set.of("ownsHome", "householdOwnedHomeCount", "ownedHomePreviously", "disposedHomeOn")) {
            if ("householdOwnedHomeCount".equals(name) && !before.path(name).isNumber()) {
                continue;
            }
            if (request.has(name) && !ProfileConfirmationPolicy.same(request.path(name), current.path(name))) {
                throw ApiException.invalidRequest();
            }
            next.set(name, current.get(name));
        }
    }

    private boolean resolveHomes(long memberId, long revision, JsonNode before, JsonNode request, Map<String, Long> ids) {
        boolean disposed = false;
        for (var home : request.path("ownedHomes")) {
            var old = ProfileReplacementInput.byKey(before.path("ownedHomes"), "homeKey", home);
            var resolution = home.path("reconfirmationResolution");
            if (old == null || !old.path("ownershipNeedsReconfirmation").asBoolean(false)) {
                if (resolution.isString()) {
                    throw ApiException.stateConflict();
                }
                continue;
            }
            var action = resolution.asString("STILL_UNCERTAIN");
            checkPendingFields(old, home, action);
            var ownerKey = home.path("ownerMemberKey");
            Long owner = ownerKey.isString() ? ids.get(ownerKey.asString()) : null;
            if ("KEEP_AS_JOINT".equals(action) && ownerKey.isString() && owner == null) {
                throw ApiException.invalidRequest();
            }
            OwnedHomeReconfirmationStore.Change change = switch (action) {
                case "KEEP_AS_SOLE_APPLICANT" -> new OwnedHomeReconfirmationStore.KeepSole();
                case "KEEP_AS_JOINT" -> new OwnedHomeReconfirmationStore.KeepJoint(
                        owner, home.path("ownershipSharePercent").decimalValue(),
                        home.path("hasDifferingCoOwnerTerms").asBoolean());
                case "DISPOSED" -> new OwnedHomeReconfirmationStore.Disposed(
                        LocalDate.parse(home.path("reconfirmedDisposedOn").asString()));
                case "STILL_UNCERTAIN" -> new OwnedHomeReconfirmationStore.StillUncertain();
                default -> throw ApiException.invalidRequest();
            };
            store.apply(memberId, revision, home.path("homeKey").asString(), change);
            disposed |= change instanceof OwnedHomeReconfirmationStore.Disposed;
        }
        return disposed;
    }

    // 재확인 지시의 소유권 변경은 Store에서만 처리하고 JPA에는 기존 소유권과 일반 사실만 넘깁니다.
    private static void mergePendingFacts(JsonNode before, ObjectNode next) {
        for (var home : next.path("ownedHomes")) {
            var old = ProfileReplacementInput.byKey(before.path("ownedHomes"), "homeKey", home);
            if (old == null || !old.path("ownershipNeedsReconfirmation").asBoolean(false)) {
                continue;
            }
            var row = (ObjectNode) home;
            for (var field : old.properties()) {
                if (!row.has(field.getKey()) || OWNERSHIP_FIELDS.contains(field.getKey())) {
                    row.set(field.getKey(), field.getValue());
                }
            }
            for (var field : OWNERSHIP_FIELDS) {
                if (!old.has(field)) {
                    row.remove(field);
                }
            }
        }
    }

    private static void checkPendingFields(JsonNode old, JsonNode home, String action) {
        for (var field : home.properties()) {
            String name = field.getKey();
            if (Set.of("reconfirmationResolution", "reconfirmedDisposedOn").contains(name)
                    || ProfileConfirmationPolicy.same(old.path(name), field.getValue())) {
                continue;
            }
            if (!"DISPOSED".equals(action)
                    && !OWNERSHIP_FIELDS.contains(name)) {
                continue;
            }
            if ("KEEP_AS_SOLE_APPLICANT".equals(action) && ("ownerRole".equals(name)
                    || ("ownershipSharePercent".equals(name) && field.getValue().isNumber()
                        && field.getValue().decimalValue().compareTo(java.math.BigDecimal.valueOf(100)) == 0)
                    || ("hasDifferingCoOwnerTerms".equals(name) && field.getValue().isBoolean() && !field.getValue().asBoolean()))) {
                continue;
            }
            if ("KEEP_AS_JOINT".equals(action) && Set.of("ownerRole", "ownerMemberKey",
                    "ownershipSharePercent", "hasDifferingCoOwnerTerms").contains(name)) {
                continue;
            }
            throw ApiException.invalidRequest();
        }
    }
}
