package kr.co.mycheongyak.member.interest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.interest.application.MemberInterestService.Interest;
import kr.co.mycheongyak.member.interest.application.MemberInterestService.InterestPage;
import kr.co.mycheongyak.member.interest.application.MemberInterestService.InterestUpdate;
import kr.co.mycheongyak.member.interest.application.MemberInterestService.Status;
import kr.co.mycheongyak.member.interest.application.MemberInterestService.View;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 인증된 회원의 즐겨찾기와 신청 기록을 검증해 관심 서비스로 전달합니다. */
@RestController
@RequestMapping("/api/v1/interests")
@ConditionalOnProperty(name = "my-cheongyak.alerts.api-enabled", havingValue = "true")
class MemberInterestController {
    private final MemberInterestService interests;
    private final StrictJsonRequest json;

    MemberInterestController(MemberInterestService interests, StrictJsonRequest json) {
        this.interests = interests;
        this.json = json;
    }

    @GetMapping
    InterestPage listMyInterests(@AuthenticationPrincipal AuthenticatedMember member,
                                 @RequestParam(defaultValue = "BOOKMARKED") View view,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        ApiInput.page(page, size);
        return interests.list(member.memberId(), view, page, size);
    }

    @PutMapping("/{announcementId}")
    Interest saveMyInterest(@AuthenticationPrincipal AuthenticatedMember member, @PathVariable String announcementId,
                            HttpServletRequest servletRequest) {
        long id = ApiInput.id(announcementId);
        var input = json.readObject(servletRequest);
        ApiInput.allowedKeys(input, "status", "bookmarked");
        var status = ApiInput.requiredEnum(input.path("status"), Status.class);
        var bookmarked = input.path("bookmarked");
        if (!bookmarked.isMissingNode() && !bookmarked.isBoolean()) {
            throw ApiException.invalidRequest();
        }
        Boolean bookmark = bookmarked.isMissingNode() ? null : bookmarked.asBoolean();
        return interests.save(member.memberId(), id, new InterestUpdate(status, bookmark));
    }

    @DeleteMapping("/{announcementId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeMyInterest(@AuthenticationPrincipal AuthenticatedMember member, @PathVariable String announcementId) {
        interests.removeBookmark(member.memberId(), ApiInput.id(announcementId));
    }

}
