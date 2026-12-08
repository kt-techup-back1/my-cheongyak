package kr.co.mycheongyak.housing.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ApiInput;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 공고 목록 API({@code GET /api/v1/announcements}) 스캐폴딩입니다. 담당: 김동윤(공고 목록).
 *
 * <h2>지금 상태: 입력 검증만 완성, 결과는 501</h2>
 * 입력 검증(허용 쿼리 키·지역·page·size)은 이미 동작하고, 실제 목록 조회는 아직 없어
 * {@code 501 NOT_IMPLEMENTED}를 돌려줍니다. 200 빈 목록 같은 가짜 응답 대신 501을 쓰는 이유는,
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

    /**
     * 목록 요청의 입력을 검증한 뒤 조회 조건({@link ListQuery})을 만들어 넘깁니다.
     *
     * @param request 쿼리 문자열을 읽기 위한 원본 요청. 자동 변환 대신 직접 읽는 이유는 {@code ApiInput} 설명 참고
     * @return 페이지 응답. 현재는 구현 전이라 항상 예외가 납니다
     * @throws ApiException 잘못된 입력은 400, 입력이 올바르면 현재 501
     *
     * TODO [공고 1] 조건을 서비스에 넘겨 지역·취소 필터, 날짜/ID 정렬, 페이징과 총건수를 구현한다.
     */
    @GetMapping("/api/v1/announcements")
    public Page listAnnouncements(HttpServletRequest request) {
        ApiInput.queryKeys(request, Set.of("region", "page", "size"));
        String region = request.getParameter("region");
        if (region != null && !REGIONS.contains(region)) {
            throw ApiException.invalidRequest();
        }
        int page = ApiInput.intParameter(request.getParameter("page"), 0, 0, Integer.MAX_VALUE);
        int size = ApiInput.intParameter(request.getParameter("size"), 20, 1, 50);
        return list(new ListQuery(region, page, size));
    }

    // 구현 안내([공고 1], 근거: docs/TEAM_PREPARATION.md 작업 표 "공고 목록", OpenAPI listAnnouncements)
    //  목적: 사용자가 지역별 청약 공고를 최신순으로 훑어볼 수 있게 한다.
    //  관련 클래스: 이 Controller → AnnouncementQueryService(목록 메서드 추가) → AnnouncementRepository(목록 쿼리 추가)
    //  구현 순서
    //   1) Service에 목록 메서드를 만들고 Controller는 ListQuery만 넘긴다(Repository를 Controller에서 직접 쓰면 ArchitectureTest 실패).
    //   2) 조회 규칙: 공식 취소(CANCELED_CONFIRMED) 공고는 목록에서 제외 → region이 있으면 지역 조건
    //      → 공고일 내림차순(공고일 null은 맨 뒤, NULLS LAST) → 같은 날짜는 ID 내림차순 → page·size로 자르기.
    //   3) 총건수(totalElements)는 페이지와 같은 조건으로 센다. 범위를 넘은 page는 400이 아니라 빈 items + 실제 총건수.
    //   4) Summary의 id는 상세 API처럼 문자열 ID, supplyTypes는 공급 행에서 파생한다(공급 행이 없으면 빈 배열).
    //      공고마다 공급을 따로 조회하면 N+1 쿼리가 생기므로 쿼리 수를 확인한다.
    //  예시 입력·기대 결과: region=SEOUL → 서울 공고만, 날짜가 같으면 ID가 큰 공고가 먼저, 취소 공고는 없음.
    //  작성할 테스트: 신규 AnnouncementListTest(통합, Testcontainers)
    //   - 같은 날짜·null 날짜·취소·다른 지역 표본을 넣고 순서·총건수·빈 페이지를 확인
    //   - 잘못된 region·page·size와 미등록 쿼리 키는 400(FirstIntegrationTest에 이미 있는 가드 검사는 유지)
    //  완료 기준: 위 테스트와 ./gradlew check 통과, 501 대신 계약 예시 형태의 200 응답.
    private Page list(ListQuery input) {
        // TODO [공고 1] 구현 시 신규 작성할 AnnouncementListTest의 데이터·정렬·빈 페이지 인수 기준을 서비스에 연결.
        throw ApiException.notImplemented();
    }

    /** 검증을 통과한 목록 조회 조건. region이 null이면 전체 지역입니다. */
    public record ListQuery(String region, int page, int size) { }

    /** 목록 응답 한 페이지. totalElements는 필터 조건에 맞는 전체 공고 수(현재 페이지 건수가 아님)입니다. */
    public record Page(List<Summary> items, int page, int size, long totalElements) { }

    /** 목록의 공고 요약 한 줄. 상세 화면에 들어가기 전에 보여 줄 최소 정보만 담습니다. */
    public record Summary(String id, String title, String region, LocalDate noticeDate, String officialUrl,
                          String sourceStatus, List<String> supplyTypes) { }
}
