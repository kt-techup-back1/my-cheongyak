package kr.co.mycheongyak.integration.sync.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.web.ContractJsonRequest;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.SyncRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN만 사용할 수 있는 수집 요청을 검증합니다. */
@RestController
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class ManualAnnouncementSyncController {
    private final ManualAnnouncementSyncService sync;
    private final ContractJsonRequest input;

    ManualAnnouncementSyncController(ManualAnnouncementSyncService sync, ContractJsonRequest input) {
        this.sync = sync;
        this.input = input;
    }

    @PostMapping("/api/v1/admin/announcements/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestAnnouncementSync(@AuthenticationPrincipal AuthenticatedMember member, HttpServletRequest request) {
        sync.request(member.memberId(), input.read(request, SyncRequest.class));
    }
}
