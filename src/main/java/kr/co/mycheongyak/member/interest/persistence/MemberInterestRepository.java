package kr.co.mycheongyak.member.interest.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/** 회원의 관심 공고에만 접근하며 정정 대상 회원은 여러 이전 공고에서 한 번씩만 조회합니다. */
public interface MemberInterestRepository extends Repository<MemberInterest, Long> {
    java.util.Optional<MemberInterest> findByMemberIdAndAnnouncementId(long memberId, long announcementId);

    Page<MemberInterest> findByMemberIdAndBookmarkedTrueOrderByUpdatedAtDescIdDesc(long memberId, Pageable page);

    Page<MemberInterest> findByMemberIdAndStatusInOrderByUpdatedAtDescIdDesc(
            long memberId, Collection<MemberInterest.Status> statuses, Pageable page);

    @Query("select i.announcementId from MemberInterest i where i.memberId = :memberId and i.bookmarked = true")
    List<Long> findBookmarkedAnnouncementIds(@Param("memberId") long memberId);

    List<MemberInterest> findByMemberIdOrderByUpdatedAtDescIdDesc(long memberId, Pageable page);

    @Query("""
            select distinct i.memberId from MemberInterest i
            where i.announcementId in :announcementIds and i.bookmarked = true
            """)
    List<Long> findBookmarkedMemberIds(@Param("announcementIds") Collection<Long> announcementIds);

    /** 회원·공고 조합을 기준으로 같은 행을 원자적으로 교체합니다. 공고가 없으면 0행입니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
            select :memberId, a.id, :#{#status.name()}, coalesce(:bookmarked, false), :at
            from announcement a where a.id = :announcementId for key share of a
            on conflict (member_id, announcement_id) do update
            set status = excluded.status, bookmarked = coalesce(:bookmarked, member_interest.bookmarked),
                updated_at = excluded.updated_at
            """, nativeQuery = true)
    int upsert(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
               @Param("status") MemberInterest.Status status, @Param("bookmarked") Boolean bookmarked,
               @Param("at") OffsetDateTime at);

    /** 즐겨찾기만 해제합니다. 다른 신청 상태를 보존하고 반복 요청에서 수정 시각을 유지합니다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update MemberInterest i set i.bookmarked = false, i.updatedAt = :at
            where i.memberId = :memberId and i.announcementId = :announcementId and i.bookmarked = true
            """)
    int clearBookmark(@Param("memberId") long memberId, @Param("announcementId") long announcementId,
                      @Param("at") OffsetDateTime at);
}
