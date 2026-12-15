package kr.co.mycheongyak.member.account.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

/** 회원 계정 조회 및 저장. 이관·탈퇴 같은 복합 쓰기는 호출자의 트랜잭션에서 실행합니다. */
public interface MemberAccountRepository extends Repository<MemberAccount, Long> {
    /** 정규화된 이메일을 조회합니다. 이메일 없는 계정의 조회에는 회원 ID를 사용합니다. */
    Optional<MemberAccount> findByEmail(String email);

    Optional<MemberAccount> findById(long id);

    MemberAccount save(MemberAccount account);

    /** 호출자의 트랜잭션 동안 회원 행을 잠급니다. 회원이 삭제됐으면 빈 결과를 반환합니다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from MemberAccount m where m.id = :id")
    Optional<MemberAccount> findForUpdate(@Param("id") long id);

    /** 회원 행을 삭제합니다. 소유 데이터의 삭제는 DB의 FK CASCADE로 처리됩니다. */
    void delete(MemberAccount account);
}
