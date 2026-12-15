package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import org.springframework.stereotype.Service;

/** 두 인증 수단이 있으면 유효한 회원 principal이 임시 쿠키보다 먼저 사용됩니다. */
@Service
public class AnalysisIdentityResolver {
    private final GuestDraftService drafts;

    public AnalysisIdentityResolver(GuestDraftService drafts) {
        this.drafts = drafts;
    }

    public AnalysisIdentity optional(AuthenticatedMember member, String guestCookie) {
        if (member != null) {
            return new AnalysisIdentity.Member(member.memberId());
        }
        if (guestCookie != null) {
            return new AnalysisIdentity.Guest(drafts.requireActiveAnswers(guestCookie));
        }
        return new AnalysisIdentity.Anonymous();
    }

    public AnalysisIdentity required(AuthenticatedMember member, String guestCookie) {
        var caller = optional(member, guestCookie);
        if (caller instanceof AnalysisIdentity.Anonymous) {
            throw ApiException.authenticationRequired();
        }
        return caller;
    }
}
