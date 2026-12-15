package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

/** 인증된 회원의 프로필·선호·이관 계약입니다. 저장소의 회원 범위는 principal과 같아야 합니다. */
@Service
public class MemberProfileService {
    private final GuestDraftService drafts;
    private final ProfileCollectionPolicy privacy;

    public MemberProfileService(GuestDraftService drafts, ProfileCollectionPolicy privacy) {
        this.drafts = drafts;
        this.privacy = privacy;
    }

    public JsonNode profile(long memberId) {
        // TODO: 미작성은 빈 객체로 표현하고 배우자·세대원·주택 귀속을 안정 키와 함께 반환합니다.
        throw ApiException.notImplemented();
    }

    public JsonNode replaceProfile(long memberId, ProfileUpdate input) {
        // TODO: revision으로 동시 수정을 차단하고 v1 생략과 v2 명시적 null을 구분합니다.
        // TODO: 키 소속을 검사한 뒤 혼인 종료와 공동 소유 재확인 처분까지 한 트랜잭션에서 저장합니다.
        throw ApiException.notImplemented();
    }

    public JsonNode importDraft(long memberId, UUID key, DraftImport input, String guestCookie) {
        if (guestCookie != null) {
            privacy.requireAllowed(drafts.requireActiveAnswers(guestCookie).json());
        }
        // TODO: 같은 회원·키의 성공 기록을 먼저 검사합니다. 최초 요청만 초안과 revision을 확인해 원자 이관합니다.
        throw ApiException.notImplemented();
    }

    public Preferences preferences(long memberId) {
        // TODO: 회원의 독립 선호 집합을 반환합니다.
        throw ApiException.notImplemented();
    }

    public Preferences replacePreferences(long memberId, Preferences input) {
        // TODO: 세 선호 목록을 원자 교체하고 프로필 revision과 그룹별 사실 확인일을 변경하지 않습니다.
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
    }

    public record Preferences(List<String> preferredRegions, List<String> facilityCategories,
                              List<String> preferredHousingTypes) {
    }
}
