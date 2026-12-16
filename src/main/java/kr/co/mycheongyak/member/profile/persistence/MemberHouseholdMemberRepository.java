package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/** 회원 소유 범위에서 세대원 키를 해석합니다. 참조 행의 삭제·보존은 호출자 트랜잭션에서 처리합니다. */
public interface MemberHouseholdMemberRepository extends Repository<MemberHouseholdMember, Long> {
    Optional<MemberHouseholdMember> findByMemberIdAndMemberKey(long memberId, String memberKey);

    List<MemberHouseholdMember> findByMemberIdOrderBySortOrder(long memberId);

    MemberHouseholdMember save(MemberHouseholdMember member);

    void delete(MemberHouseholdMember member);
}
