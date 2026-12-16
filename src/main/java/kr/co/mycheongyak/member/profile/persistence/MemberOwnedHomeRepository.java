package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** 회원 ID 범위에서만 보유 주택을 읽고 씁니다. */
public interface MemberOwnedHomeRepository extends Repository<MemberOwnedHome, Long> {
    Optional<MemberOwnedHome> findByMemberIdAndHomeKey(long memberId, String homeKey);

    List<MemberOwnedHome> findByMemberIdOrderBySortOrder(long memberId);

    MemberOwnedHome save(MemberOwnedHome home);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from member_owned_home where member_id = :memberId and owner_role = 'SPOUSE'
            """, nativeQuery = true)
    int deleteSpouseOnlyHomes(@Param("memberId") long memberId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update member_owned_home
            set owner_role = :#{#role.name()}, household_member_id = :household,
                ownership_share_percent = :share, has_differing_co_owner_terms = :differing,
                ownership_needs_reconfirmation = false
            where member_id = :memberId and id = :homeId and ownership_needs_reconfirmation
            """, nativeQuery = true)
    int resolveReconfirmationKeep(@Param("memberId") long memberId, @Param("homeId") long homeId,
                                  @Param("role") MemberOwnedHome.OwnerRole role, @Param("household") Long household,
                                  @Param("share") BigDecimal share, @Param("differing") boolean differing);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from member_owned_home where member_id = :memberId and id = :homeId and ownership_needs_reconfirmation
            """, nativeQuery = true)
    int deleteReconfirmedDisposedHome(@Param("memberId") long memberId, @Param("homeId") long homeId);

    /** 일반 교체·삭제는 재확인 대기 중인 행을 제거할 수 없습니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from member_owned_home
            where member_id = :memberId and home_key = :homeKey and not ownership_needs_reconfirmation
            """, nativeQuery = true)
    int deleteOrdinaryHome(@Param("memberId") long memberId, @Param("homeKey") String homeKey);

    /** 배우자 초기화 시 공동 소유 주택은 보존합니다. 배우자 단독 삭제와 같은 트랜잭션에서 호출합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update member_owned_home set ownership_needs_reconfirmation = true
            where member_id = :memberId and owner_role = 'JOINT_APPLICANT_SPOUSE'
            """, nativeQuery = true)
    int preserveJointHomesForReconfirmation(@Param("memberId") long memberId);
}
