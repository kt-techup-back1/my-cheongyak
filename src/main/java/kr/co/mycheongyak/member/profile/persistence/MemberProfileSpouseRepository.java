package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

/** 회원 프로필에 종속된 배우자 데이터만 조회하거나 초기화합니다. */
public interface MemberProfileSpouseRepository extends Repository<MemberProfileSpouse, Long> {
    Optional<MemberProfileSpouse> findById(long memberId);

    MemberProfileSpouse save(MemberProfileSpouse spouse);

    void deleteById(long memberId);
}
