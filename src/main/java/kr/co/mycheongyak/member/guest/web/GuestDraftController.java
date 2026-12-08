package kr.co.mycheongyak.member.guest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import org.springframework.context.annotation.Profile;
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
 * POST·PUT은 본문 검증(400)까지 동작한 뒤 501을 돌려줍니다. 개인정보를 다루는 경로라서 {@code PersonalRequestFilter}가
 * Controller보다 먼저 no-store 헤더, Origin 확인(403), CSRF 처리를 맡습니다. 그래서 이 클래스에서는 보안 검사를 다시 하지 않습니다.
 * 개발 프로필에서만 켜지는 이유는 {@code AnnouncementListController} 설명과 같습니다.
 *
 * <h2>구현 안내</h2>
 * 근거: docs/TEAM_PREPARATION.md 작업 표 "임시 입력", 03 보안 요구사항(산출물/02_설계문서/03_보안요구사항.md) 2절, OpenAPI guest draft 경로.
 * 순서: (1) 저장 테이블·Repository(Flyway 새 버전 번호는 스키마 담당과 합의, docs/LEARNING_GUIDE.md 참고)
 * → (2) GuestDraftService의 저장·조회·교체·삭제(쿠키 해시, Clock) → (3) 이 Controller에서 상태 코드·쿠키 헤더 연결.
 * 작성할 테스트: GuestDraftServiceTest(단위, 고정 Clock), GuestDraftApiTest·GuestDraftPersistenceTest(통합).
 * 확인할 경계: 201/409, 200/404, 만료 직전·정각, 다른 브라우저 쿠키, 삭제 204 반복, 403(Origin), no-store, 앱 재시작 뒤 유지.
 * 쿠키 이름·속성(HttpOnly·SameSite 등)은 03 보안 요구사항(산출물/02_설계문서/03_보안요구사항.md)를 따르며, 이 주석에서 새로 정하지 않습니다.
 */
@RestController
@RequestMapping("/api/v1/guest/draft")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
public class GuestDraftController {
    private final GuestAnswersRequest answersRequest;

    /** 생성자 주입: Spring이 GuestAnswersRequest Bean을 넣어 줍니다. 서비스 구현 시 GuestDraftService도 같은 방식으로 추가합니다. */
    public GuestDraftController(GuestAnswersRequest answersRequest) {
        this.answersRequest = answersRequest;
    }

    /** TODO [임시 1] 검증 답변을 최초 7일 저장하고 201·쿠키를 반환한다. 유효한 기존 초안은 409. */
    @PostMapping
    public Draft createGuestDraft(HttpServletRequest request) {
        answersRequest.read(request);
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
        answersRequest.read(request);
        throw ApiException.notImplemented();
    }

    /** TODO [임시 4] 소유 행을 삭제하고 쿠키를 만료한다. 누락·만료·반복도 204. */
    @DeleteMapping
    public void deleteGuestDraft() {
        throw ApiException.notImplemented();
    }

    /** 초안 응답. answers는 생략/null을 보존한 JSON, expiresAt은 최초 저장 시각 + 168시간입니다. */
    public record Draft(JsonNode answers, OffsetDateTime expiresAt) { }
}
