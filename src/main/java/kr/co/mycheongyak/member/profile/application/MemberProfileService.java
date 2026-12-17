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
        // TODO(심민승, #183): 로그인한 회원의 프로필을 OpenAPI 응답 형태로 돌려줍니다.
        //   - 아직 작성하지 않은 회원은 빈 객체입니다.
        //   - 배우자·세대원·보유 주택의 소유 관계는 memberKey·homeKey(저장 후에도 바뀌지 않는 식별값)와 함께 돌려줍니다.
        throw ApiException.notImplemented();
    }

    public JsonNode replaceProfile(long memberId, ProfileUpdate input) {
        preflight.check(memberId, input);
        // TODO(심민승, #183): 프로필 전체를 교체합니다. 저장 규칙은 #184도 다시 쓰므로 한 곳에 모읍니다.
        //   - 동시 수정: 회원 행을 잠근 뒤 revision(수정 번호)을 다시 읽습니다. 요청 값과 다르면 409이고, 같으면 저장 후 1 올립니다.
        //   - 구버전(clientSchemaVersion=1)이 생략한 항목과 v2가 명시적으로 null을 보낸 항목을 구분합니다. 구버전 요청이 v2 데이터를 지우면 안 됩니다(409).
        //   - 다른 회원·삭제된 memberKey를 참조하면 400입니다.
        //   - 혼인 종료와 공동 소유 주택 재확인(reconfirmationResolution)까지 한 트랜잭션에 저장합니다. 하나라도 실패하면 전부 되돌립니다.
        //   - 확인: #183 '상세 구현 기준'의 혼인·명의 조합과 06-1 '공동 소유 주택 재확인 해제 절차'.
        throw ApiException.notImplemented();
    }

    public ImportResult importDraft(long memberId, UUID key, DraftImport input, String guestCookie) {
        var completed = imports.findByMemberIdAndIdempotencyKey(memberId, key.toString());
        if (completed.isPresent()) {
            if (!completed.get().matchesRequestHash(input.requestHash())) {
                throw ApiException.stateConflict();
            }
            // TODO(심민승, #184): 같은 Idempotency-Key로 이미 끝난 이관을 다시 요청한 경우입니다.
            //   - 아무것도 저장하지 않고 현재 프로필을 돌려줍니다. 임시 입력 쿠키도 만료시키지 않습니다(expireGuestCookie=false).
            throw ApiException.notImplemented();
        }
        privacy.requireAllowed(drafts.requireActiveAnswers(guestCookie).json());
        // TODO(심민승, #184): 비회원 때 입력한 임시 답변을 회원 프로필로 처음 옮깁니다.
        //   - 회원 행을 잠근 뒤 완료 기록·임시 답변·revision을 다시 확인합니다.
        //   - 프로필 저장, 완료 기록, 임시 답변 삭제를 한 트랜잭션에 묶습니다. 하나라도 실패하면 셋 다 되돌립니다.
        //   - 성공하면 임시 쿠키를 만료시킵니다. 거절하면 기존 프로필과 임시 답변을 그대로 둡니다.
        //   - 사례별 상태·오류 코드는 fixtures/s07-profile-import.json과 07 명세 3절 '이관 판단표'를 따릅니다.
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
        // TODO(심민승, #183): 로그인한 회원의 선호(지역·생활시설·주택 유형)를 돌려줍니다. 프로필과 따로 저장되며, 저장값 읽기는 위 readPreferences에 있습니다.
        throw ApiException.notImplemented();
    }

    public Preferences replacePreferences(long memberId, Preferences input) {
        // TODO(심민승, #183): 선호 목록 3개를 한 번에 교체합니다. 일부만 바뀐 상태가 남지 않아야 합니다.
        //   - 프로필 revision과 사실 확인일(factConfirmationDates)은 바꾸지 않습니다. 선호 변경은 자격 사실을 다시 확인한 것이 아닙니다.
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
