package kr.co.mycheongyak.member.profile.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

/** 회원별 이관 완료 키를 관리합니다. 프로필 저장과 임시 입력 삭제가 커밋될 트랜잭션에서 사용합니다. */
public interface ProfileDraftImportRepository extends Repository<ProfileDraftImport, Long> {
    Optional<ProfileDraftImport> findByMemberIdAndIdempotencyKey(long memberId, String idempotencyKey);

    ProfileDraftImport save(ProfileDraftImport completed);
}
