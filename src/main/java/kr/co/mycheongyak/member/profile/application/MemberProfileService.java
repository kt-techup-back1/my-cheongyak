package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImportRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberPreferenceRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.UUID;

/** 인증된 회원의 프로필·선호·이관 계약입니다. 저장소의 회원 범위는 principal과 같아야 합니다. */
@Service
public class MemberProfileService {
    private final GuestDraftService drafts;
    private final ProfileCollectionPolicy privacy;
    private final ProfileDraftImportRepository imports;
    private final ProfileWritePreflight preflight;
    private final MemberPreferenceRepository preferencesStore;

    MemberProfileService(GuestDraftService drafts, ProfileCollectionPolicy privacy,
                         ProfileDraftImportRepository imports, ProfileWritePreflight preflight, MemberPreferenceRepository preferencesStore) {
        this.drafts = drafts;
        this.privacy = privacy;
        this.imports = imports;
        this.preflight = preflight;
        this.preferencesStore = preferencesStore;
    }

    public JsonNode profile(long memberId) {
        // TODO(심민승, #183): 미작성은 빈 객체로 표현하고 배우자·세대원·주택 귀속을 안정 키와 함께 반환합니다.
        throw ApiException.notImplemented();
    }

    public JsonNode replaceProfile(long memberId, ProfileUpdate input) {
        preflight.check(memberId, input);
        // TODO(심민승, #183): 최초 쓰기와 초안 이관은 회원 잠금 뒤 revision을 다시 읽어 경합을 409로 응답합니다.
        // TODO(심민승, #183): revision으로 동시 수정을 차단하고 v1 생략과 v2 명시적 null을 구분합니다.
        // TODO(심민승, #183): 키 소속을 검사한 뒤 혼인 종료와 공동 소유 재확인 처분까지 한 트랜잭션에서 저장합니다.
        throw ApiException.notImplemented();
    }

    public ImportResult importDraft(long memberId, UUID key, DraftImport input, String guestCookie) {
        var completed = imports.findByMemberIdAndIdempotencyKey(memberId, key.toString());
        if (completed.isPresent()) {
            if (!completed.get().matchesRequestHash(input.requestHash())) {
                throw ApiException.stateConflict();
            }
            // TODO(심민승, #184): 완료된 요청은 수정 없이 현재 프로필을 재응답합니다.
            throw ApiException.notImplemented();
        }
        privacy.requireAllowed(drafts.requireActiveAnswers(guestCookie).json());
        // TODO(심민승, #184): 최초 이관은 회원 잠금 뒤 완료 기록과 초안·revision을 다시 확인하고 한 트랜잭션에 저장합니다.
        throw ApiException.notImplemented();
    }

    @Transactional(readOnly = true)
    public Preferences readPreferences(long memberId) {
        return preferencesStore.findById(memberId).map(row -> new Preferences(
                row.regions().stream().map(Enum::name).sorted().toList(),
                row.facilities().stream().map(Enum::name).sorted().toList(),
                row.housingTypes().stream().map(Enum::name).sorted().toList()))
                .orElseGet(() -> new Preferences(List.of(), List.of(), List.of()));
    }

    public Preferences preferences(long memberId) {
        // TODO(심민승, #183): 회원의 독립 선호 집합을 반환합니다.
        throw ApiException.notImplemented();
    }

    public Preferences replacePreferences(long memberId, Preferences input) {
        // TODO(심민승, #183): 세 선호 목록을 원자 교체하고 프로필 revision과 그룹별 사실 확인일을 변경하지 않습니다.
        throw ApiException.notImplemented();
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
