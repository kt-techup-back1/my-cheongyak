package kr.co.mycheongyak.housing.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.housing.application.AnnouncementPage;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/**
 * 공고 목록 API({@code GET /api/v1/announcements})입니다. 담당: 김동윤(공고 목록).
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
     * @return 페이지 응답
     * @throws ApiException 잘못된 입력은 400
     */
    @GetMapping("/api/v1/announcements")
    public AnnouncementPage listAnnouncements(HttpServletRequest request) {
        ApiInput.queryKeys(request, Set.of("region", "page", "size"));
        String region = ApiInput.queryValue(request, "region");
        if (region != null && !REGIONS.contains(region)) {
            throw ApiException.invalidRequest();
        }
        int page = ApiInput.intParameter(ApiInput.queryValue(request, "page"), 0, 0, Integer.MAX_VALUE);
        int size = ApiInput.intParameter(ApiInput.queryValue(request, "size"), 20, 1, 50);
        return service.listAnnouncements(region, page, size);
    }
}
