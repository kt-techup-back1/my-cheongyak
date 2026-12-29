package kr.co.mycheongyak.member.account.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** 카카오 콜백과 계정 연결을 위한 조건부 쓰기입니다. 네트워크 호출과 결과 전이는 호출자가 관리합니다. */
public interface KakaoLoginTransactionRepository extends Repository<KakaoLoginTransaction, Long> {
    KakaoLoginTransaction save(KakaoLoginTransaction transaction);

    /** 거래와 결속 쿠키가 일치하고 만료되지 않은 PENDING 거래를 한 번 소비합니다. */
    @Query(value = """
            update kakao_login_transaction set consumed_at = clock_timestamp()
            where state_hash = :stateHash and browser_binding_hash = :bindingHash
              and status = 'PENDING' and consumed_at is null and expires_at > clock_timestamp()
            returning *
            """, nativeQuery = true)
    Optional<KakaoLoginTransaction> consumeCallback(@Param("stateHash") byte[] stateHash,
                                                    @Param("bindingHash") byte[] bindingHash);

    /** 소비하지 못한 콜백이 이 브라우저의 만료·소비된 거래인지 구분합니다. */
    boolean existsByStateHashAndBrowserBindingHash(byte[] stateHash, byte[] bindingHash);

    /** 연결하지 못한 요청이 이 회원과 브라우저의 만료·소비된 거래인지 구분합니다. */
    boolean existsByBrowserBindingHashAndLinkMemberId(byte[] bindingHash, long memberId);

    /** 소비한 콜백의 결과를 확정합니다. 연결 대기로 바뀐 거래는 {@link #finishLink}가 끝냅니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update kakao_login_transaction set status = case when :signedIn then 'COMPLETED' else 'FAILED' end
            where id = :id and status = 'PENDING' and consumed_at is not null
            """, nativeQuery = true)
    int finishCallback(@Param("id") long id, @Param("signedIn") boolean signedIn);

    /** 콜백을 소비한 거래에만 계정 연결 대기 상태를 기록합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update kakao_login_transaction
            set status = 'LINK_PENDING', kakao_subject = :subject, link_member_id = :memberId, expires_at = :expiresAt
            where id = :id and status = 'PENDING' and consumed_at is not null
            """, nativeQuery = true)
    int markLinkPending(@Param("id") long id, @Param("subject") String subject, @Param("memberId") long memberId,
                        @Param("expiresAt") OffsetDateTime expiresAt);

    /** 대상 회원과 브라우저가 일치한 연결 대기 행을 잠급니다. 잠금을 얻은 뒤 만료 여부를 다시 봅니다. */
    @Query(value = """
            select * from kakao_login_transaction
            where id = :id and link_member_id = :memberId and browser_binding_hash = :bindingHash
              and status = 'LINK_PENDING'
            for update
            """, nativeQuery = true)
    Optional<KakaoLoginTransaction> lockBoundLink(@Param("id") long id, @Param("memberId") long memberId,
                                                 @Param("bindingHash") byte[] bindingHash);

    /** 브라우저와 회원으로 식별되는 모든 대기 거래를 같은 순서로 잠급니다. */
    @Query(value = """
            select * from kakao_login_transaction
            where link_member_id = :memberId and browser_binding_hash = :bindingHash and status = 'LINK_PENDING'
            order by id for update
            """, nativeQuery = true)
    List<KakaoLoginTransaction> lockBoundLinks(@Param("memberId") long memberId, @Param("bindingHash") byte[] bindingHash);

    /** 연결 성공·충돌 기록에 사용합니다. 연결 삽입과 같은 트랜잭션에서 실행합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update kakao_login_transaction set status = case when :linked then 'COMPLETED' else 'FAILED' end
            where id = :id and status = 'LINK_PENDING'
            """, nativeQuery = true)
    int finishLink(@Param("id") long id, @Param("linked") boolean linked);

    /**
     * DB 시각으로 만료됐거나 결과가 확정된 거래를 지웁니다. 잠긴 행은 기다리지 않고 건너뜁니다.
     * {@code consumed_at}은 콜백을 받은 시점에 찍혀 토큰 교환·계정 연결이 남아 있을 수 있으므로 삭제 조건으로 쓰지 않습니다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from kakao_login_transaction where id in (
                select id from kakao_login_transaction
                where expires_at <= now() or status in ('COMPLETED', 'FAILED') for update skip locked)
            """, nativeQuery = true)
    int deleteExpiredOrFinished();
}
