package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

/** 회원 프로필 저장소입니다. 데이터가 없으면 빈 Optional, 경합한 쓰기는 낙관적 잠금 예외입니다. */
public interface MemberProfileRepository extends Repository<MemberProfile, Long> {
    Optional<MemberProfile> findById(long memberId);

    MemberProfile save(MemberProfile profile);
}
