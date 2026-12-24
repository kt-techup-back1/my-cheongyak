package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 회원 ID 범위에서만 보유 주택을 읽고 씁니다. */
public interface MemberOwnedHomeRepository extends Repository<MemberOwnedHome, Long> {
    Optional<MemberOwnedHome> findByMemberIdAndHomeKey(long memberId, String homeKey);

    List<MemberOwnedHome> findByMemberIdOrderBySortOrder(long memberId);

    MemberOwnedHome save(MemberOwnedHome home);

    long countByMemberId(long memberId);

    long countByMemberIdAndHomeKeyIn(long memberId, Collection<String> homeKeys);

    /**
     * 보유 주택의 순서를 {@code orderedHomeKeys} 순서(0부터)로 바꿉니다. PK·안정 키·소유 세대원 연결·재확인 상태는 그대로이고
     * revision도 건드리지 않습니다. 키 목록은 이 회원의 주택 전체와 정확히 같아야 하며, 아니면 아무것도 바꾸지 않고
     * {@code InvalidDataAccessApiUsageException}(원인 {@link IllegalArgumentException})을 던집니다. 새 주택을 함께 추가할 때는 끝 순서로 먼저 저장한 뒤 전체 키로 호출합니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    default void reorderOwnedHomes(long memberId, List<String> orderedHomeKeys) {
        String[] keys = OrderedKeys.requireDistinct(orderedHomeKeys);
        if (countByMemberId(memberId) != keys.length || countByMemberIdAndHomeKeyIn(memberId, orderedHomeKeys) != keys.length
                || applySortOrder(memberId, keys) != keys.length) {
            throw new IllegalArgumentException("재정렬 키 목록이 회원의 보유 주택 전체와 일치하지 않습니다.");
        }
    }

    /** 행을 id 순으로 잠근 뒤 한 문장으로 갱신해 순서 교환 충돌과 동시 재정렬 교착을 막습니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            with locked as (
                select id from member_owned_home where member_id = :memberId order by id for update
            )
            update member_owned_home t set sort_order = k.position - 1
            from locked, unnest(cast(:keys as text[])) with ordinality as k(home_key, position)
            where t.id = locked.id and t.member_id = :memberId and t.home_key = k.home_key
            """, nativeQuery = true)
    int applySortOrder(@Param("memberId") long memberId, @Param("keys") String[] keys);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from member_owned_home where member_id = :memberId and owner_role = 'SPOUSE'
            """, nativeQuery = true)
    int deleteSpouseOnlyHomes(@Param("memberId") long memberId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update member_owned_home
            set owner_role = :#{#role.name()}, household_member_id = :household,
                ownership_share_percent = :ownershipSharePercent, has_differing_co_owner_terms = :hasDifferingCoOwnerTerms,
                ownership_needs_reconfirmation = false
            where member_id = :memberId and id = :homeId and ownership_needs_reconfirmation
            """, nativeQuery = true)
    int resolveReconfirmationKeep(@Param("memberId") long memberId, @Param("homeId") long homeId,
                                  @Param("role") MemberOwnedHome.OwnerRole role, @Param("household") Long household,
                                  @Param("ownershipSharePercent") BigDecimal ownershipSharePercent,
                                  @Param("hasDifferingCoOwnerTerms") boolean hasDifferingCoOwnerTerms);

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
