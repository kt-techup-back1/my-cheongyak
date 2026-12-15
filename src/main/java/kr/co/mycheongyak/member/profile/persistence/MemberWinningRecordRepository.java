package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

/** 회원 소유 범위의 당첨 사실을 저장하고 배우자·세대원 단위로 정리할 수 있게 합니다. */
public interface MemberWinningRecordRepository extends Repository<MemberWinningRecord, Long> {
    List<MemberWinningRecord> findByMemberIdOrderById(long memberId);

    MemberWinningRecord save(MemberWinningRecord record);

    void deleteByMemberIdAndOwnerRole(long memberId, MemberWinningRecord.OwnerRole ownerRole);

    void deleteByMemberIdAndHouseholdMemberId(long memberId, long householdMemberId);
}
