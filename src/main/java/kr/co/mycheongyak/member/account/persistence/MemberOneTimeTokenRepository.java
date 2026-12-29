package kr.co.mycheongyak.member.account.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;

/** 일회성 토큰의 발급·소비를 원자 SQL로 처리합니다. 토큰의 후속 업무 쓰기는 호출자 트랜잭션에서 묶습니다. */
public interface MemberOneTimeTokenRepository extends Repository<MemberOneTimeToken, Long> {
    /** 같은 회원·용도의 토큰을 새 해시로 대체합니다. 반환값은 저장된 행 ID입니다. */
    @Query(value = """
            insert into member_one_time_token (member_id, purpose, token_hash, created_at, expires_at)
            values (:memberId, :#{#purpose.name()}, :hash, :createdAt, :expiresAt)
            on conflict (member_id, purpose) do update
            set token_hash = excluded.token_hash, created_at = excluded.created_at,
                expires_at = excluded.expires_at, used_at = null
            returning id
            """, nativeQuery = true)
    long replace(@Param("memberId") long memberId, @Param("purpose") MemberOneTimeToken.Purpose purpose,
                 @Param("hash") byte[] hash, @Param("createdAt") OffsetDateTime createdAt,
                 @Param("expiresAt") OffsetDateTime expiresAt);

    /** 소비하지 않고 토큰의 회원만 찾습니다. 회원 행을 먼저 잠그기 위한 조회이며 유효성은 {@link #consume}에서 판정합니다. */
    @Query(value = """
            select member_id from member_one_time_token
            where purpose = :#{#purpose.name()} and token_hash = :hash
            """, nativeQuery = true)
    Optional<Long> findMemberId(@Param("purpose") MemberOneTimeToken.Purpose purpose, @Param("hash") byte[] hash);

    /** 미사용·미만료인 해시만 소비해 회원 ID를 반환합니다. 값이 이미 소비됐으면 빈 결과입니다. */
    @Query(value = """
            update member_one_time_token set used_at = clock_timestamp()
            where purpose = :#{#purpose.name()} and token_hash = :hash
              and used_at is null and expires_at > clock_timestamp()
            returning member_id
            """, nativeQuery = true)
    Optional<Long> consume(@Param("purpose") MemberOneTimeToken.Purpose purpose, @Param("hash") byte[] hash);

    /** DB 시각으로 만료됐거나 이미 쓴 행을 지웁니다. 재발송·소비가 잠근 행은 기다리지 않고 건너뜁니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from member_one_time_token where id in (
                select id from member_one_time_token
                where expires_at <= now() or used_at is not null for update skip locked)
            """, nativeQuery = true)
    int deleteExpiredOrUsed();
}
