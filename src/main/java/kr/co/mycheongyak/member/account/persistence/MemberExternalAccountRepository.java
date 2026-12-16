package kr.co.mycheongyak.member.account.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;

/** 외부 계정의 조회와 연결을 제공합니다. 이메일이나 토큰으로 연결하지 않습니다. */
public interface MemberExternalAccountRepository extends Repository<MemberExternalAccount, Long> {
    Optional<MemberExternalAccount> findByProviderAndSubject(MemberExternalAccount.Provider provider, String subject);

    Optional<MemberExternalAccount> findByMemberIdAndProvider(long memberId, MemberExternalAccount.Provider provider);

    /** 외부 번호나 회원의 기존 연결과 충돌하면 트랜잭션을 깨지 않고 0행을 반환합니다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into member_external_account (member_id, provider, subject, linked_at)
            values (:memberId, 'KAKAO', :subject, :linkedAt)
            on conflict do nothing
            """, nativeQuery = true)
    int linkKakao(@Param("memberId") long memberId, @Param("subject") String subject,
                  @Param("linkedAt") OffsetDateTime linkedAt);
}
