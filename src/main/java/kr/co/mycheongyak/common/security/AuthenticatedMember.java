package kr.co.mycheongyak.common.security;

import kr.co.mycheongyak.common.ApiException;

import java.util.Objects;
import java.util.UUID;

/**
 * 인증을 통과한 회원입니다. Access JWT의 {@code sub}(회원 ID)와 역할, 검증된 세션 ID를 담습니다.
 *
 * Controller는 Spring Security의 {@code @AuthenticationPrincipal}로 이 값을 받습니다.
 * 인증 필터는 JWT와 회원 세션을 확인한 뒤 보안 컨텍스트에 principal을 등록합니다.
 *
 * @param memberId 회원 ID(양수)
 * @param role 역할
 * @param sessionId 검증된 세션 ID
 */
public record AuthenticatedMember(long memberId, MemberRole role, UUID sessionId) {
    public AuthenticatedMember {
        Objects.requireNonNull(sessionId);
        if (memberId <= 0 || role == null) {
            throw new IllegalArgumentException("인증된 회원 정보가 올바르지 않습니다.");
        }
    }

    /** 관리자 전용 기능에서 부릅니다. 역할이 다르면 403 ACCESS_DENIED입니다. 경로 수준 검사(ApiSecurity)와 함께 쓰는 이중 확인입니다. */
    public void requireAdmin() {
        if (role != MemberRole.ADMIN) {
            throw ApiException.accessDenied();
        }
    }

    /** 회원 역할입니다. 비회원(GUEST)은 역할이 아니라 "토큰이 없는 상태"입니다(03 보안 요구사항). */
    public enum MemberRole { USER, ADMIN }
}
