package kr.co.mycheongyak.member.guest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;

@RestController
@RequestMapping("/api/v1/guest/draft")
@Profile("(local | shared-dev | development | test) & !demo")
public class GuestDraftController {
    private final GuestAnswersValidator validator;

    public GuestDraftController(GuestAnswersValidator validator) {
        this.validator = validator;
    }

    /** TODO [임시 1] 검증 답변을 최초 7일 저장하고 201·쿠키를 반환한다. 유효한 기존 초안은 409. */
    @PostMapping
    public Draft createGuestDraft(HttpServletRequest request) {
        validator.read(request);
        throw ApiException.notImplemented();
    }

    /** TODO [임시 2] 쿠키 소유·만료 확인 뒤 최신 Draft(200)를 반환한다. 없으면 404. */
    @GetMapping
    public Draft getGuestDraft() {
        throw ApiException.notImplemented();
    }

    /** TODO [임시 3] 유효한 쿠키의 답변 전체를 교체하고 Draft를 반환한다. 만료는 유지한다. */
    @PutMapping
    public Draft replaceGuestDraft(HttpServletRequest request) {
        validator.read(request);
        throw ApiException.notImplemented();
    }

    /** TODO [임시 4] 소유 행을 삭제하고 쿠키를 만료한다. 누락·만료·반복도 204. */
    @DeleteMapping
    public void deleteGuestDraft() {
        throw ApiException.notImplemented();
    }

    public record Draft(JsonNode answers, OffsetDateTime expiresAt) { }
}
