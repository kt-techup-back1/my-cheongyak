package kr.co.mycheongyak.member.interest.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.interest.persistence.MemberInterest;
import kr.co.mycheongyak.member.interest.persistence.MemberInterestRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/** 회원별 즐겨찾기와 신청 상태를 독립적으로 관리합니다. */
@Service
public class MemberInterestService {
    private static final List<MemberInterest.Status> APPLICATION_STATUSES = List.of(
            MemberInterest.Status.PLANNED, MemberInterest.Status.APPLIED,
            MemberInterest.Status.WON, MemberInterest.Status.NOT_WON);

    private final MemberInterestRepository interests;
    private final Clock clock;

    MemberInterestService(MemberInterestRepository interests, Clock clock) {
        this.clock = clock;
        this.interests = interests;
    }

    public List<Long> findBookmarkedAnnouncementIds(long memberId) {
        return List.copyOf(interests.findBookmarkedAnnouncementIds(memberId));
    }

    public List<Long> findBookmarkedMemberIds(Collection<Long> announcementIds) {
        return announcementIds.isEmpty() ? List.of() : List.copyOf(interests.findBookmarkedMemberIds(announcementIds));
    }

    @Transactional(readOnly = true)
    public InterestPage list(long memberId, View view, int page, int size) {
        // JPA의 조회 시작 위치는 int 범위까지만 지원합니다.
        if ((long) page * size > Integer.MAX_VALUE) {
            throw ApiException.invalidRequest();
        }
        var request = PageRequest.of(page, size);
        var result = switch (view) {
            case BOOKMARKED -> interests.findByMemberIdAndBookmarkedTrueOrderByUpdatedAtDescIdDesc(memberId, request);
            case APPLICATIONS -> interests.findByMemberIdAndStatusInOrderByUpdatedAtDescIdDesc(
                    memberId, APPLICATION_STATUSES, request);
        };
        return new InterestPage(result.map(MemberInterestService::toInterest).getContent(),
                page, size, result.getTotalElements());
    }

    @Transactional
    public Interest save(long memberId, long announcementId, InterestUpdate update) {
        var status = MemberInterest.Status.valueOf(update.status().name());
        int affected;
        try {
            affected = interests.upsert(memberId, announcementId, status, update.bookmarked(), OffsetDateTime.now(clock));
        } catch (DataIntegrityViolationException ex) {
            // 인증과 저장 사이에 탈퇴가 커밋되면 신규 행의 회원 외래 키가 유효하지 않습니다.
            if (ex.getCause() instanceof ConstraintViolationException violation
                    && "member_interest_member_id_fkey".equals(violation.getConstraintName())) {
                throw ApiException.authenticationRequired();
            }
            throw ex;
        }
        if (affected == 0) {
            throw ApiException.resourceNotFound();
        }
        return toInterest(interests.findByMemberIdAndAnnouncementId(memberId, announcementId).orElseThrow());
    }

    @Transactional
    public void removeBookmark(long memberId, long announcementId) {
        interests.clearBookmark(memberId, announcementId, OffsetDateTime.now(clock));
    }

    private static Interest toInterest(MemberInterest row) {
        return new Interest(Long.toString(row.announcementId()), Status.valueOf(row.status().name()),
                row.bookmarked(), row.updatedAt());
    }

    public enum Status {
        INTERESTED, PLANNED, APPLIED, WON, NOT_WON
    }

    public enum View {
        BOOKMARKED, APPLICATIONS
    }

    public record InterestUpdate(Status status, Boolean bookmarked) {
    }

    public record Interest(String announcementId, Status status, boolean bookmarked, OffsetDateTime updatedAt) {
    }

    public record InterestPage(List<Interest> items, int page, int size, long totalElements) {
    }
}
