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

@RestController
@Profile(ScaffoldingProfiles.DEVELOPMENT)
public class AnnouncementListController {
    private static final Set<String> REGIONS = Set.of("SEOUL", "GYEONGGI");

    /** TODO [공고 1] 조건을 서비스에 넘겨 지역·취소 필터, 날짜/ID 정렬, 페이징과 총건수를 구현한다. */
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

    private Page list(ListQuery input) {
        // TODO [공고 1] 구현 시 신규 작성할 AnnouncementListTest의 데이터·정렬·빈 페이지 인수 기준을 서비스에 연결.
        throw ApiException.notImplemented();
    }

    public record ListQuery(String region, int page, int size) { }

    public record Page(List<Summary> items, int page, int size, long totalElements) { }

    public record Summary(String id, String title, String region, LocalDate noticeDate, String officialUrl,
                          String sourceStatus, List<String> supplyTypes) { }
}
