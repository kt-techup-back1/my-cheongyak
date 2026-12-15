package kr.co.mycheongyak.member.interest.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

/** 회원 소유 관심 공고의 구현 시작점입니다. 공고 존재 확인에는 housing의 공개 조회 계약을 사용합니다. */
@Service
public class MemberInterestService {
    public InterestPage list(long memberId, View view, int page, int size) {
        // TODO: 회원 범위에서 view 조건을 먼저 적용한 뒤 안정 정렬하고 전체 건수 및 페이지를 반환합니다.
        throw ApiException.notImplemented();
    }

    public Interest save(long memberId, long announcementId, InterestUpdate update) {
        // TODO: 공고가 없으면 404로 응답하고, 즐겨찾기와 신청 상태의 의미를 구분해 단일 회원·공고 행을 갱신합니다.
        throw ApiException.notImplemented();
    }

    public void removeBookmark(long memberId, long announcementId) {
        // TODO: 신청 기록을 유지하면서 해당 회원의 즐겨찾기만 멱등하게 해제합니다.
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
