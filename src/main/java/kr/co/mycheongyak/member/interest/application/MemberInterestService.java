package kr.co.mycheongyak.member.interest.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.interest.persistence.MemberInterestRepository;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/** 회원 소유 관심 공고의 구현 시작점입니다. 관심 저장소의 해당 회원과 공고 관계를 검증합니다. */
@Service
public class MemberInterestService {
    private final MemberInterestRepository interests;

    MemberInterestService(MemberInterestRepository interests) {
        this.interests = interests;
    }

    public List<Long> findBookmarkedAnnouncementIds(long memberId) {
        return List.copyOf(interests.findBookmarkedAnnouncementIds(memberId));
    }

    public List<Long> findBookmarkedMemberIds(Collection<Long> announcementIds) {
        return announcementIds.isEmpty() ? List.of() : List.copyOf(interests.findBookmarkedMemberIds(announcementIds));
    }

    public InterestPage list(long memberId, View view, int page, int size) {
        // TODO(심민승, #185): 로그인한 회원의 관심 공고 목록을 돌려줍니다.
        //   - view(즐겨찾기/신청 기록)로 먼저 거른 뒤 정렬하고 페이지를 자릅니다. 순서를 바꾸면 전체 건수가 틀립니다.
        //   - 새로고침해도 순서가 바뀌지 않게 같은 값끼리의 순서까지 정합니다. 다른 회원의 행은 보이지 않아야 합니다.
        throw ApiException.notImplemented();
    }

    public Interest save(long memberId, long announcementId, InterestUpdate update) {
        // TODO(심민승, #185): 관심 공고의 즐겨찾기 여부와 신청 상태를 저장합니다.
        //   - 없는 공고는 404이고 행을 만들지 않습니다.
        //   - 즐겨찾기(bookmarked)와 신청 상태(status)는 서로 다른 값입니다.
        //   - 같은 회원·공고는 반복하거나 동시에 저장해도 한 행입니다.
        throw ApiException.notImplemented();
    }

    public void removeBookmark(long memberId, long announcementId) {
        // TODO(심민승, #185): 즐겨찾기만 끕니다. 예: '신청함(APPLIED)' 기록이 있으면 해제 뒤에도 남습니다.
        //   - 여러 번 호출해도 결과가 같아야 하고, 다른 회원의 행은 바꾸지 않습니다.
        throw ApiException.notImplemented();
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
