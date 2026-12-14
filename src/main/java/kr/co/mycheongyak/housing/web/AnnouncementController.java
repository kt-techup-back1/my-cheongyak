package kr.co.mycheongyak.housing.web;

import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.housing.application.AnnouncementDetail;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공고 상세 조회 API의 입구(Controller)입니다. <b>스켈레톤의 대표 구현 예제</b>이므로 새 API를 만들 때 이 흐름을 따라 하세요.
 *
 * <h2>전체 요청 흐름</h2>
 * <pre>
 *   브라우저: GET /api/v1/announcements/1024
 *     → Spring Security 필터 체인(ApiSecurity: 이 경로는 모든 환경에서 허용)
 *     → AnnouncementController.getAnnouncement   ← 지금 이 클래스: 입력 검증만
 *     → AnnouncementQueryService.getAnnouncement  : 트랜잭션 안에서 조회·조립
 *     → AnnouncementRepository.findById            : JPA가 SQL 생성
 *     → PostgreSQL                                  : announcement 등 테이블
 *     → AnnouncementDetail(record) → Jackson이 JSON으로 변환 → 200 응답
 * </pre>
 *
 * <h2>Controller의 책임과 하지 말아야 할 일</h2>
 * <ul>
 *   <li>할 일: HTTP 입력(경로 변수·쿼리·본문)을 읽고 계약대로 검증한 뒤 서비스에 넘기기, 결과 반환.</li>
 *   <li>하지 말 일: DB 조회, 비즈니스 규칙 판단, 트랜잭션 처리. 이런 일은 Service가 맡습니다.
 *       Controller가 Repository를 직접 쓰면 {@code ArchitectureTest}가 실패합니다(web → persistence 금지).</li>
 * </ul>
 *
 * <h2>어노테이션 설명</h2>
 * <ul>
 *   <li>{@code @RestController}: 이 클래스가 HTTP 요청을 받고, 반환값을 JSON 본문으로 바꿔 응답한다는 표시입니다.</li>
 *   <li>{@code @GetMapping}: GET 요청과 주소를 메서드에 연결합니다. {@code {announcementId}}는 주소의 일부를 변수로 받는 자리입니다.</li>
 *   <li>{@code produces = "application/json"}: JSON만 응답합니다. {@code Accept: application/xml}로 요청하면 406이 됩니다.</li>
 * </ul>
 *
 * <p>ID를 {@code long}이 아니라 {@code String}으로 받는 이유는 {@code ApiInput} 설명을 참고하세요(계약 위반 표기를 400으로 처리).
 */
@RestController
public class AnnouncementController {
    private final AnnouncementQueryService service;

    /**
     * 생성자 주입. Controller가 Service 객체를 직접 {@code new}로 만들지 않고 Spring에게서 전달받습니다.
     * 이렇게 의존하는 객체를 외부에서 넣어 주는 방식을 의존성 주입(DI)이라고 합니다. 필드를 {@code final}로 두면
     * 한 번 받은 Service가 바뀌지 않음을 보장하고, 테스트에서는 가짜(Mock) Service를 넣어 Controller만 검증할 수 있습니다.
     */
    public AnnouncementController(AnnouncementQueryService service) {
        this.service = service;
    }

    /**
     * 공고 상세를 조회합니다(OpenAPI operationId: getAnnouncement).
     *
     * @param announcementId 경로의 공고 ID 문자열(예: {@code "1024"})
     * @return 공고·단지·주택형·공급·일정·누락 필드를 담은 상세 응답
     * @throws kr.co.mycheongyak.common.ApiException 형식 오류 400, 공고 없음 404
     */
    @GetMapping(value = "/api/v1/announcements/{announcementId}", produces = "application/json")
    public AnnouncementDetail getAnnouncement(@PathVariable String announcementId) {
        return service.getAnnouncement(ApiInput.id(announcementId));
    }
}
