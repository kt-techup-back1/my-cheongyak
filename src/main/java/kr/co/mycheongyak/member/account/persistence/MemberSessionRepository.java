package kr.co.mycheongyak.member.account.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 회원 세션의 조회·잠금과 조건부 저장을 제공합니다. 여러 쓰기는 호출자 트랜잭션에서 묶습니다. */
public interface MemberSessionRepository extends Repository<MemberSession, UUID> {
    MemberSession save(MemberSession session);

    /** 유효한 세션의 회원 역할을 반환합니다. 회원·세션 불일치, 만료·폐기는 빈 결과입니다. */
    @Query("""
            select m.role from MemberSession s, MemberAccount m
            where s.id = :id and s.memberId = :memberId and m.id = s.memberId
              and s.revokedAt is null and s.expiresAt > :now
            """)
    Optional<MemberAccount.Role> findActiveMemberRole(@Param("id") UUID id, @Param("memberId") long memberId,
                                                       @Param("now") OffsetDateTime now);

    /** 회전 이전 요청 가드입니다. 잠금을 얻은 뒤 유효성과 해시 일치는 다시 검사해야 합니다. */
    @Query(value = """
            select exists (select 1 from member_session
            where (refresh_hash = :hash or previous_refresh_hash = :hash)
                and revoked_at is null and expires_at > clock_timestamp())
            """, nativeQuery = true)
    boolean hasActiveRefreshHash(@Param("hash") byte[] hash);

    /** 현재 또는 직전 해시가 일치하는 행을 잠급니다. 절대 만료·재사용 판정은 잠금 획득 후 수행합니다. */
    @Query(value = """
            select * from member_session where refresh_hash = :hash or previous_refresh_hash = :hash
            order by id for update
            """, nativeQuery = true)
    List<MemberSession> findByRefreshHashForUpdate(@Param("hash") byte[] hash);

    /** 잠금 대기가 끝난 뒤 실제 DB 시각을 읽습니다. */
    default OffsetDateTime databaseTime() {
        return clockTime().atOffset(ZoneOffset.UTC);
    }

    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant clockTime();

    /** 현재 해시가 일치하고 만료·폐기되지 않았을 때만 교체합니다. 0행이면 기존 상태와 충돌한 경우입니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update member_session
            set previous_refresh_hash = refresh_hash, refresh_hash = :next, rotated_at = :at
            where id = :id and refresh_hash = :expected and revoked_at is null and expires_at > :at
            """, nativeQuery = true)
    int rotate(@Param("id") UUID id, @Param("expected") byte[] expected, @Param("next") byte[] next,
               @Param("at") OffsetDateTime at);

    /** 만료 전후와 관계없이 현재 또는 직전 해시가 같은 세션을 폐기합니다. 이미 폐기됐으면 0행입니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update member_session set revoked_at = :at, revoke_reason = 'LOGOUT'
            where revoked_at is null and (refresh_hash = :hash or previous_refresh_hash = :hash)
            """, nativeQuery = true)
    int logout(@Param("hash") byte[] hash, @Param("at") OffsetDateTime at);
}
