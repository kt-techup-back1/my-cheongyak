package kr.co.mycheongyak.housing.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.web.ContractJsonRequest;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.CancellationConfirmation;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN이 확인한 공고 전체 취소 요청을 검증합니다. 자동 감지는 하지 않습니다. */
@RestController
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class AnnouncementCancellationController {
    private final AnnouncementImportService announcements;
    private final ContractJsonRequest input;

    AnnouncementCancellationController(AnnouncementImportService announcements, ContractJsonRequest input) {
        this.announcements = announcements;
        this.input = input;
    }

    @PostMapping("/api/v1/admin/announcements/{announcementId}/cancellation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmAnnouncementCancellation(@AuthenticationPrincipal AuthenticatedMember member,
                                         @PathVariable String announcementId, HttpServletRequest request) {
        announcements.confirmCancellation(member.memberId(), ApiInput.id(announcementId),
                input.read(request, CancellationConfirmation.class));
    }
}
