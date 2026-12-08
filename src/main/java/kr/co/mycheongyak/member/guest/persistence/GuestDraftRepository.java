package kr.co.mycheongyak.member.guest.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

/**
 * 임시 답변 저장소입니다. {@code GuestDraftService}만 사용합니다.
 * 만료 행의 정기 정리는 주기가 정해지지 않아 메서드를 두지 않았습니다(03 보안 요구사항 2절).
 */
public interface GuestDraftRepository extends Repository<GuestDraft, Long> {
    GuestDraft save(GuestDraft draft);

    Optional<GuestDraft> findByTokenHash(String tokenHash);

    /** 삭제한 행 수를 돌려줍니다. 호출하는 서비스 메서드에 트랜잭션이 필요합니다. */
    long deleteByTokenHash(String tokenHash);
}
