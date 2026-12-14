package kr.co.mycheongyak.member.guest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;

/**
 * 비회원 임시 답변(초안) API입니다. 담당: 심민승(임시 입력). 한 브라우저에 초안 하나를 둡니다.
 *
 * <pre>
 *   POST   /api/v1/guest/draft  최초 저장 → 201 + 쿠키 발급. 이미 유효한 초안이 있으면 409
 *   GET    /api/v1/guest/draft  현재 초안 조회 → 200, 없거나 만료면 404
 *   PUT    /api/v1/guest/draft  답변 전체 교체 → 200, 만료 시각은 그대로
 *   DELETE /api/v1/guest/draft  삭제 + 쿠키 만료 → 204 (이미 없어도 204, 여러 번 호출해도 같은 결과 = 멱등)
 * </pre>
 *
 * <h2>지금 상태와 보안</h2>
 * 개인정보를 다루는 경로는 {@code PersonalRequestFilter}가 Controller보다 먼저
 * no-store 헤더, Origin 확인(403), CSRF 처리를 맡습니다.
 * 개발 프로필에서만 켜지는 이유는 {@code AnnouncementListController} 설명과 같습니다.
 *
 * <h2>구현 안내</h2>
 * 근거: docs/TEAM_PREPARATION.md 작업 표 "임시 입력", 03 보안 요구사항(산출물/02_설계문서/03_보안요구사항.md) 2절, OpenAPI guest draft 경로.
 * 순서: {@code GuestDraftService}의 저장·조회·교체·삭제(쿠키 해시, Clock) → 이 Controller의 상태 코드·쿠키 헤더.
 * 테이블({@code guest_draft}, V1)과 Entity·Repository는 준비돼 있어 새 마이그레이션이 필요 없습니다.
 * 쿠키 이름은 OpenAPI, 속성(HttpOnly·SameSite 등)은 03 보안 요구사항을 따르며, 이 주석에서 새로 정하지 않습니다.
 */
@RestController
@RequestMapping("/api/v1/guest/draft")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
public class GuestDraftController {
    private final GuestAnswersRequest answersRequest;
    private final GuestDraftService drafts;

    /** 생성자 주입: Spring이 요청 해석기와 서비스 Bean을 넣어 줍니다. */
    public GuestDraftController(GuestAnswersRequest answersRequest, GuestDraftService drafts) {
        this.answersRequest = answersRequest;
        this.drafts = drafts;
    }

    /** 최초 저장. 성공하면 201과 접근 쿠키, 유효한 기존 초안이 있으면 409입니다. */
    @PostMapping
    public ResponseEntity<Draft> createGuestDraft(HttpServletRequest request,
            @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String token) {
        return created(drafts.create(answersRequest.read(request), token));
    }

    /** 현재 초안 조회. 없거나 만료면 404입니다. */
    @GetMapping
    public Draft getGuestDraft(@CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String token) {
        return body(drafts.get(token));
    }

    /** 답변 전체 교체. 만료 시각은 유지합니다. */
    @PutMapping
    public Draft replaceGuestDraft(HttpServletRequest request,
            @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String token) {
        return body(drafts.replace(token, answersRequest.read(request)));
    }

    /** 삭제와 쿠키 만료. 쿠키 누락·만료·반복 호출도 204입니다. */
    @DeleteMapping
    public ResponseEntity<Void> deleteGuestDraft(
            @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String token) {
        drafts.delete(token);
        return expired();
    }

    private ResponseEntity<Draft> created(GuestDraftService.CreatedDraft created) {
        ResponseCookie cookie = ResponseCookie
                .from(GuestDraftService.COOKIE_NAME, created.token())
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/api/v1")
                .maxAge(168 * 60 * 60)
                .build();

        return ResponseEntity.status(201)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(body(created.draft()));
    }

    private Draft body(GuestDraftService.Draft draft) {
        return new Draft(draft.answers().json(), draft.expiresAt());
    }

    private ResponseEntity<Void> expired() {
        ResponseCookie cookie = ResponseCookie
            .from(GuestDraftService.COOKIE_NAME, "")
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/v1")
            .maxAge(0)
            .build();

        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, cookie.toString())
            .build();
    }


    // TODO(심민승, #68): [임시 5] 요청 제한(429 RATE_LIMITED와 Retry-After)을 적용한다.
    //   제한값과 적용 위치(필터 또는 서비스)가 미정이므로 공통 담당과 정한 뒤 시작한다(03 보안 요구사항 2절).

    /** 초안 응답. answers는 생략/null을 보존한 JSON, expiresAt은 최초 저장 시각 + 168시간입니다. */
    public record Draft(JsonNode answers, OffsetDateTime expiresAt) { }
}
