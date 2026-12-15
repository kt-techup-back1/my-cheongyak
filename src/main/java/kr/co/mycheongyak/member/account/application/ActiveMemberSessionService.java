package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.security.ActiveMemberSession;
import kr.co.mycheongyak.common.security.AuthenticatedMember.MemberRole;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** JWT의 세션과 회원이 지금도 접근 가능한 상태인지 확인합니다. */
@Service
class ActiveMemberSessionService implements ActiveMemberSession {
    private final MemberSessionRepository sessions;

    ActiveMemberSessionService(MemberSessionRepository sessions) {
        this.sessions = sessions;
    }

    @Override
    public Optional<MemberRole> findRole(UUID sessionId, long memberId, OffsetDateTime now) {
        return sessions.findActiveMemberRole(sessionId, memberId, now)
                .map(role -> MemberRole.valueOf(role.name()));
    }
}
