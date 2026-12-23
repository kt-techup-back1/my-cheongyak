package kr.co.mycheongyak.member.guest.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.Repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;

// TODO(김한욱, #226): 만료된 비회원 입력·일회성 토큰·카카오 거래를 하루 1회 파기합니다.
/**
 * 임시 답변 저장소입니다. {@code GuestDraftService}만 사용합니다.
 * 만료 행의 정기 정리는 주기가 정해지지 않아 메서드를 두지 않았습니다(03 보안 요구사항 2절).
 */
public interface GuestDraftRepository extends Repository<GuestDraft, Long> {
    GuestDraft save(GuestDraft draft);
    @Modifying
    @Query(value = """
            INSERT INTO guest_draft (token_hash, answers, created_at, expires_at)
            VALUES (:tokenHash, CAST(:answersJson AS jsonb), :createdAt, :expiresAt)
            ON CONFLICT (token_hash) DO NOTHING
            """, nativeQuery = true)
    int insertIfTokenHashAvailable(
            @Param("tokenHash") String tokenHash,
            @Param("answersJson") String answersJson,
            @Param("createdAt") OffsetDateTime createdAt,
            @Param("expiresAt") OffsetDateTime expiresAt
    );
    @Modifying
    @Query(value = """
        UPDATE guest_draft
        SET answers = CAST(:answersJson AS jsonb)
        WHERE token_hash = :tokenHash
          AND expires_at > :now
        """, nativeQuery = true)
    int replaceAnswersIfActive(
        @Param("tokenHash") String tokenHash,
        @Param("answersJson") String answersJson,
        @Param("now") OffsetDateTime now
    );
    Optional<GuestDraft> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select draft from GuestDraft draft where draft.tokenHash = :tokenHash")
    Optional<GuestDraft> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("delete from GuestDraft draft where draft.tokenHash = :tokenHash")
    int deleteImportedDraftByTokenHash(@Param("tokenHash") String tokenHash);

    /** 삭제한 행 수를 돌려줍니다. 호출하는 서비스 메서드에 트랜잭션이 필요합니다. */
    long deleteByTokenHash(String tokenHash);
}
