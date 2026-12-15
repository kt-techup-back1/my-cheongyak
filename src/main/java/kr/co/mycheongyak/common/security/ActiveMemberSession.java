package kr.co.mycheongyak.common.security;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** 인증 필터에 필요한 세션 조회만 노출합니다. 회원 모듈이 PostgreSQL에서 매 요청 조회합니다. */
public interface ActiveMemberSession {
    /** 해당 회원의 만료·폐기되지 않은 세션이면 현재 역할을 반환합니다. */
    Optional<AuthenticatedMember.MemberRole> findRole(UUID sessionId, long memberId, OffsetDateTime now);
}
