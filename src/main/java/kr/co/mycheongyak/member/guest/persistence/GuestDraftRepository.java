package kr.co.mycheongyak.member.guest.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.Repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;

/** 임시 답변 저장소입니다. {@code GuestDraftService}만 사용합니다. */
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

    /** DB 시각으로 만료된 행을 지웁니다. 이관 등이 잠근 행은 기다리지 않고 건너뜁니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from guest_draft where id in (
                select id from guest_draft where expires_at <= now() for update skip locked)
            """, nativeQuery = true)
    int deleteExpired();
}
