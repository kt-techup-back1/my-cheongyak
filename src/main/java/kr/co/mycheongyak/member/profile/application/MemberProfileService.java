package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.persistence.MemberPreference;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImport;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImportRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberPreferenceRepository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** 인증된 회원의 프로필·선호·이관 계약입니다. 저장소의 회원 범위는 principal과 같아야 합니다. */
@Service
public class MemberProfileService {
    private final GuestDraftService drafts;
    private final ProfileCollectionPolicy privacy;
    private final ProfileDraftImportRepository imports;
    private final ProfileDraftStorage profileStorage;
    private final ProfileReplacement replacement;
    private final MemberPreferenceRepository preferencesStore;
    private final ProfileAnswerReader reader;
    private final ProfileResponseMapper responses;
    private final MemberAccountAccess accounts;
    private final Clock clock;

    MemberProfileService(GuestDraftService drafts, ProfileCollectionPolicy privacy,
                         ProfileDraftImportRepository imports,
                         MemberPreferenceRepository preferencesStore, ProfileAnswerReader reader,
                         ProfileResponseMapper responses, MemberAccountAccess accounts, Clock clock,
                         ProfileDraftStorage profileStorage, ProfileReplacement replacement) {
        this.replacement = replacement;
        this.drafts = drafts;
        this.privacy = privacy;
        this.imports = imports;
        this.profileStorage = profileStorage;
        this.preferencesStore = preferencesStore;
        this.reader = reader;
        this.responses = responses;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public JsonNode profile(long memberId) {
        return reader.findVersionedAnswers(memberId)
                .map(saved -> responses.map(saved.revision(), saved.answers()))
                .orElseGet(JsonNodeFactory.instance::objectNode);
    }

    @Transactional
    JsonNode createProfile(long memberId, JsonNode answers) {
        profileStorage.insertMember(memberId, answers, OffsetDateTime.now(clock));
        return profile(memberId);
    }

    @Transactional
    JsonNode updateProfile(long memberId, JsonNode answers) {
        accounts.lock(memberId);
        var before = profile(memberId);
        replacement.replace(memberId, before, answers, OffsetDateTime.now(clock));
        return profile(memberId);
    }

    @Transactional
    public JsonNode replaceProfile(long memberId, ProfileUpdate input) {
        // 최초 저장과 교체 모두 회원 잠금 이후 DB의 revision을 확인합니다.
        return input.revision() == null ? createProfile(memberId, input.answers())
                : updateProfile(memberId, input.answers());
    }

    @Transactional
    public ImportResult importDraft(long memberId, UUID key, DraftImport input, String guestCookie) {
        accounts.lock(memberId);
        var completed = imports.findByMemberIdAndIdempotencyKey(memberId, key.toString());
        if (completed.isPresent()) {
            if (!completed.get().matchesRequestHash(input.requestHash())) {
                throw ApiException.stateConflict();
            }
            // 재시도 시 쿠키가 새 초안을 가리킬 수 있으므로 조회하거나 만료시키지 않습니다.
            return new ImportResult(profile(memberId), false);
        }

        var answers = withAccountOwnership(drafts.requireActiveAnswersForImport(guestCookie).json());
        privacy.requireAllowed(answers);
        var before = profile(memberId);
        if (!before.isEmpty() && !input.overwriteExisting()) {
            throw ApiException.profileExists();
        }
        Long revision = before.isEmpty() ? null : before.required("revision").longValue();
        ProfileWritePreflight.requireRevision(revision, input.revision());

        var now = OffsetDateTime.now(clock);
        if (revision == null) {
            profileStorage.insert(memberId, answers, now);
        } else {
            replacement.replaceFromDraft(memberId, before, answers, now);
        }
        importHousingTypes(memberId, answers);
        imports.save(new ProfileDraftImport(memberId, key.toString(), input.requestHash(), now));
        drafts.deleteImportedDraft(guestCookie);
        return new ImportResult(profile(memberId), true);
    }

    /**
     * 비회원 첫 통합 답변은 통장 종류만 받고 회원 분석은 보유 여부({@code hasAccount})가 true일 때만 통장을 읽습니다.
     * 그래서 새 프로필과 교체로 나뉘기 전에 종류로 보유 여부를 정합니다. 예: NONE → false, 그 밖의 종류 → true.
     * 종류에 답하지 않았으면 비워 두고, 답변에 이미 있는 보유 여부는 바꾸지 않습니다.
     */
    private static JsonNode withAccountOwnership(JsonNode answers) {
        if (answers.path("subscriptionAccount") instanceof ObjectNode account
                && account.path("type").isString() && !account.has("hasAccount")) {
            account.put("hasAccount", !"NONE".equals(account.path("type").asString()));
        }
        return answers;
    }

    private void importHousingTypes(long memberId, JsonNode answers) {
        var types = answers.path("preferences").path("preferredHousingTypes");
        if (!types.isArray() || types.isEmpty()) {
            return;
        }
        // 선호 저장은 전체 교체이므로 회원이 저장해 둔 지역과 시설을 유지합니다.
        var current = readPreferences(memberId);
        savePreferences(memberId, new Preferences(current.preferredRegions(), current.facilityCategories(),
                types.valueStream().map(JsonNode::asString).toList()));
    }

    @Transactional(readOnly = true)
    public Preferences readPreferences(long memberId) {
        return preferencesStore.findById(memberId).map(row -> new Preferences(
                row.regions().stream().map(Enum::name).sorted().toList(),
                row.facilities().stream().map(Enum::name).sorted().toList(),
                row.housingTypes().stream().map(Enum::name).sorted().toList()))
                .orElseGet(() -> new Preferences(List.of(), List.of(), List.of()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preferences preferences(long memberId) {
        return readPreferences(memberId);
    }

    @Transactional
    public Preferences replacePreferences(long memberId, Preferences input) {
        // 최초 저장에는 잠글 선호 행이 없으므로 회원 행을 먼저 잠급니다.
        accounts.lock(memberId);
        savePreferences(memberId, input);
        return readPreferences(memberId);
    }

    private void savePreferences(long memberId, Preferences input) {
        var now = OffsetDateTime.now(clock);
        var preferences = preferencesStore.findById(memberId).orElseGet(() -> new MemberPreference(memberId, now));
        preferences.replace(
                input.preferredRegions().stream().map(MemberPreference.Region::valueOf).collect(Collectors.toSet()),
                input.facilityCategories().stream().map(MemberPreference.Facility::valueOf).collect(Collectors.toSet()),
                input.preferredHousingTypes().stream().map(MemberPreference.HousingType::valueOf).collect(Collectors.toSet()),
                now);
        preferencesStore.save(preferences);
    }

    /** v1과 v2의 필드 생략 여부를 유지한 검증 입력입니다. */
    public record ProfileUpdate(Long revision, int clientSchemaVersion, boolean spouseResetConfirmed, JsonNode answers) {
        public ProfileUpdate {
            answers = answers.deepCopy();
        }

        @Override
        public JsonNode answers() {
            return answers.deepCopy();
        }
    }

    /** consent는 컨트롤러에서 true를 확인합니다. */
    public record DraftImport(boolean overwriteExisting, Long revision) {
        /** 초안 이관 재시도는 필드 순서를 고정하고 revision이 null인 경우와 0인 경우를 구분합니다. */
        public byte[] requestHash() {
            String normalized = "consent=true&overwriteExisting=" + overwriteExisting + "&revision=" + revision;
            try {
                return MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", ex);
            }
        }
    }

    /** 이미 완료된 이관의 재응답에서는 초안 쿠키를 유지합니다. */
    public record ImportResult(JsonNode profile, boolean expireGuestCookie) {
    }

    public record Preferences(List<String> preferredRegions, List<String> facilityCategories,
                              List<String> preferredHousingTypes) {
    }
}
