package kr.co.mycheongyak.member.profile.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.DraftImport;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.Preferences;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.ProfileUpdate;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;

/** 회원 프로필은 필드 유무를 보존해서 읽고 공유 수집 정책을 지킨 요청만 업무 서비스에 넘깁니다. */
@RestController
@RequestMapping("/api/v1/members/me")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class MemberProfileController {
    private final MemberProfileService profiles;
    private final StrictJsonRequest json;
    private final ProfileAnswerValidator answers;
    private final RequestSchemaValidator schemas;

    MemberProfileController(MemberProfileService profiles, StrictJsonRequest json,
                            ProfileAnswerValidator answers, RequestSchemaValidator schemas) {
        this.profiles = profiles;
        this.json = json;
        this.answers = answers;
        this.schemas = schemas;
    }

    @GetMapping("/profile")
    JsonNode getMyProfile(@AuthenticationPrincipal AuthenticatedMember member) {
        return profiles.profile(member.memberId());
    }

    @PutMapping("/profile")
    JsonNode replaceMyProfile(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request) {
        var input = json.readObject(request);
        answers.validateMember(input);
        var command = new ProfileUpdate(revision(input), input.path("clientSchemaVersion").asInt(1),
                input.path("spouseResetConfirmed").asBoolean(false), input);
        return profiles.replaceProfile(member.memberId(), command);
    }

    @PostMapping("/profile/import-draft")
    JsonNode importGuestDraft(@AuthenticationPrincipal AuthenticatedMember member,
                              @RequestHeader("Idempotency-Key") String key,
                              @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String cookie,
                              HttpServletRequest request) {
        UUID id;
        try {
            id = UUID.fromString(key);
        } catch (IllegalArgumentException ex) {
            throw ApiException.invalidRequest();
        }
        if (!id.toString().equalsIgnoreCase(key)) {
            throw ApiException.invalidRequest();
        }
        var input = json.readObject(request);
        schemas.validate("DraftImport", input);
        return profiles.importDraft(member.memberId(), id,
                new DraftImport(input.path("overwriteExisting").asBoolean(), revision(input)), cookie);
    }

    @GetMapping("/preferences")
    Preferences getMyPreferences(@AuthenticationPrincipal AuthenticatedMember member) {
        return profiles.preferences(member.memberId());
    }

    @PutMapping("/preferences")
    Preferences replaceMyPreferences(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request) {
        var input = json.readObject(request);
        schemas.validate("Preferences", input);
        return profiles.replacePreferences(member.memberId(), new Preferences(
                strings(input.path("preferredRegions")), strings(input.path("facilityCategories")),
                strings(input.path("preferredHousingTypes"))));
    }

    private static Long revision(JsonNode input) {
        return input.path("revision").isIntegralNumber() ? input.path("revision").longValue() : null;
    }

    private static List<String> strings(JsonNode list) {
        return StreamSupport.stream(list.spliterator(), false).map(JsonNode::asString).toList();
    }
}
