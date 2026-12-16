package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

/** 회원마다 하나의 선호 행을 관리하며 호출자 트랜잭션에서 선택 집합을 읽습니다. */
public interface MemberPreferenceRepository extends Repository<MemberPreference, Long> {
    Optional<MemberPreference> findById(long memberId);

    MemberPreference save(MemberPreference preferences);
}
