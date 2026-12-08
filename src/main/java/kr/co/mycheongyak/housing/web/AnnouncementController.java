package kr.co.mycheongyak.housing.web;

import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.housing.application.AnnouncementDetail;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AnnouncementController {
    private final AnnouncementQueryService service;

    public AnnouncementController(AnnouncementQueryService service) {
        this.service = service;
    }

    @GetMapping(value = "/api/v1/announcements/{announcementId}", produces = "application/json")
    public AnnouncementDetail getAnnouncement(@PathVariable String announcementId) {
        return service.getAnnouncement(ApiInput.id(announcementId));
    }
}
