package kr.co.mycheongyak.housing.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.housing.application.AnnouncementPage;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/**
 * 공고 목록 API({@code GET /api/v1/announcements})입니다. 담당: 김동윤(공고 목록).
 *
 * <h2>지금 상태: 입력 검증과 서비스 연결까지 완성, 조회는 501</h2>
 * 입력 검증(허용 쿼리 키·지역·page·size)은 이미 동작하고, 조회 로직({@code AnnouncementQueryService.listAnnouncements})이
 * 아직 없어 {@code 501 NOT_IMPLEMENTED}를 돌려줍니다. 200 빈 목록 같은 가짜 응답 대신 501을 쓰는 이유는,
 * 프론트엔드나 테스트가 "공고가 0건"으로 오해하지 않고 "아직 구현되지 않음"을 분명히 알게 하기 위해서입니다.
 * 잘못된 입력은 구현 여부와 상관없이 먼저 400으로 거절되므로, 입력 계약은 지금도 테스트할 수 있습니다.
 *
 * <h2>왜 개발 프로필에서만 켜지나요?</h2>
 * {@code @Profile(ScaffoldingProfiles.DEVELOPMENT)} 때문에 local·shared-dev·development·test 프로필에서만 Bean이 만들어집니다.
 * 미완성 API가 데모·운영 형태 실행에 노출되지 않게 하려는 것이며, 그 밖의 프로필에서 이 URL은 404입니다.
 * 보안 등록은 {@code ApiSecurity}에 이미 되어 있습니다(새 API를 만들 때 등록 절차는 docs/LEARNING_GUIDE.md "새 API 체크리스트").
 *
 * <h2>요청 예시</h2>
 * <pre>
 * GET /api/v1/announcements?region=SEOUL&amp;page=0&amp;size=20
 *   region: SEOUL 또는 GYEONGGI, 생략하면 전체 지역      (그 밖의 값 → 400)
 *   page  : 0부터 시작, 생략하면 0                       (음수·숫자 아님 → 400)
 *   size  : 1~50, 생략하면 20                            (0·51 → 400)
 *   그 밖의 쿼리 키(예: sort=title)                       → 400
 * </pre>
 */
@RestController
@Profile(ScaffoldingProfiles.DEVELOPMENT)
public class AnnouncementListController {
    /** 계약(OpenAPI)이 허용하는 지역 값. 1차 통합 범위가 서울·경기라서 두 값만 둡니다. */
    private static final Set<String> REGIONS = Set.of("SEOUL", "GYEONGGI");
    private final AnnouncementQueryService service;

    public AnnouncementListController(AnnouncementQueryService service) {
        this.service = service;
    }

    /**
     * 목록 요청의 입력을 검증한 뒤 조회 서비스에 넘깁니다.
     *
     * @param request 쿼리 문자열을 읽기 위한 원본 요청. 자동 변환 대신 직접 읽는 이유는 {@code ApiInput} 설명 참고
     * @return 페이지 응답. 현재는 구현 전이라 항상 예외가 납니다
     * @throws ApiException 잘못된 입력은 400, 입력이 올바르면 현재 501
     */
    @GetMapping("/api/v1/announcements")
    public AnnouncementPage listAnnouncements(HttpServletRequest request) {
        ApiInput.queryKeys(request, Set.of("region", "page", "size"));
        String region = request.getParameter("region");
        if (region != null && !REGIONS.contains(region)) {
            throw ApiException.invalidRequest();
        }
        int page = ApiInput.intParameter(request.getParameter("page"), 0, 0, Integer.MAX_VALUE);
        int size = ApiInput.intParameter(request.getParameter("size"), 20, 1, 50);
        return service.listAnnouncements(region, page, size);
    }
}
