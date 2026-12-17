package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 회원 소유 범위에서 세대원 키를 해석합니다. 참조 행의 삭제·보존은 호출자 트랜잭션에서 처리합니다. */
public interface MemberHouseholdMemberRepository extends Repository<MemberHouseholdMember, Long> {
    Optional<MemberHouseholdMember> findByMemberIdAndMemberKey(long memberId, String memberKey);

    List<MemberHouseholdMember> findByMemberIdOrderBySortOrder(long memberId);

    MemberHouseholdMember save(MemberHouseholdMember member);

    void delete(MemberHouseholdMember member);

    long countByMemberId(long memberId);

    long countByMemberIdAndMemberKeyIn(long memberId, Collection<String> memberKeys);

    /**
     * 세대원의 순서를 {@code orderedMemberKeys} 순서(0부터)로 바꿉니다. PK·안정 키·주택 연결·사실 값은 그대로이고
     * revision도 건드리지 않습니다. 키 목록은 이 회원의 세대원 전체와 정확히 같아야 하며, 아니면 아무것도 바꾸지 않고
     * {@code InvalidDataAccessApiUsageException}(원인 {@link IllegalArgumentException})을 던집니다. 새 세대원을 함께 추가할 때는 끝 순서로 먼저 저장한 뒤 전체 키로 호출합니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    default void reorderHouseholdMembers(long memberId, List<String> orderedMemberKeys) {
        String[] keys = OrderedKeys.requireDistinct(orderedMemberKeys);
        if (countByMemberId(memberId) != keys.length || countByMemberIdAndMemberKeyIn(memberId, orderedMemberKeys) != keys.length
                || applySortOrder(memberId, keys) != keys.length) {
            throw new IllegalArgumentException("재정렬 키 목록이 회원의 세대원 전체와 일치하지 않습니다.");
        }
    }

    /** 순서 교환 중간 상태가 충돌하지 않도록 행을 id 순으로 잠근 뒤 한 문장으로 갱신합니다(동시 재정렬 교착 방지). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            with locked as (
                select id from member_household_member where member_id = :memberId order by id for update
            )
            update member_household_member t set sort_order = k.position - 1
            from locked, unnest(cast(:keys as text[])) with ordinality as k(member_key, position)
            where t.id = locked.id and t.member_id = :memberId and t.member_key = k.member_key
            """, nativeQuery = true)
    int applySortOrder(@Param("memberId") long memberId, @Param("keys") String[] keys);

    /**
     * 세대원을 삭제하되 그 세대원과 공동 소유한 주택({@code JOINT_WITH_HOUSEHOLD})은 지우지 않고
     * 소유 세대원 연결만 비운 채 재확인 대상으로 보존합니다. 한 문장이라 전부 반영되거나 전부 취소됩니다.
     * 이 세대원 단독 소유 주택이나 당첨 기록이 남아 있으면 자동으로 지우지 않고 FK 위반으로 실패하므로,
     * 호출자가 먼저 그 행을 명시적으로 정리해야 합니다. 삭제한 행 수(없는 키·다른 회원 키는 0)를 돌려줍니다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            with detached as (
                update member_owned_home set household_member_id = null, ownership_needs_reconfirmation = true
                where member_id = :memberId and owner_role = 'JOINT_WITH_HOUSEHOLD'
                  and household_member_id in (
                      select id from member_household_member where member_id = :memberId and member_key = :memberKey)
            )
            delete from member_household_member where member_id = :memberId and member_key = :memberKey
            """, nativeQuery = true)
    int deleteKeepingJointHomes(@Param("memberId") long memberId, @Param("memberKey") String memberKey);
}
