package kr.co.mycheongyak.housing.application;

import java.time.LocalDate;
import java.util.List;

/**
 * 공고 목록 응답(DTO)입니다. OpenAPI의 {@code AnnouncementPage}·{@code AnnouncementSummary}와 필드가 같습니다.
 * totalElements는 현재 페이지 건수가 아니라 필터 조건에 맞는 전체 공고 수입니다.
 * 서비스가 만들고 Controller가 반환하므로 {@code AnnouncementDetail}처럼 application 패키지에 둡니다.
 */
public record AnnouncementPage(List<Summary> items, int page, int size, long totalElements) {
    /** 상세에 들어가기 전에 보여 줄 최소 정보. id는 문자열이며 officialUrl은 공개 가능한 링크만 담습니다. */
    public record Summary(String id, String title, String region, LocalDate noticeDate, String officialUrl,
                          String sourceStatus, List<String> supplyTypes) { }
}
