package kr.co.mycheongyak.housing.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.housing.application.AnnouncementMapSummary;
import kr.co.mycheongyak.housing.application.AnnouncementMapSummaryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/** 지역별 공고 수 API입니다. 공고 목록처럼 모든 환경에서 열리므로 프로필을 두지 않습니다(#419). */
@RestController
class AnnouncementMapSummaryController {
    private final AnnouncementMapSummaryService service;

    AnnouncementMapSummaryController(AnnouncementMapSummaryService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/announcements/map/summary")
    AnnouncementMapSummary getSummary(HttpServletRequest request) {
        ApiInput.queryKeys(request, Set.of());
        return service.summarize();
    }
}
