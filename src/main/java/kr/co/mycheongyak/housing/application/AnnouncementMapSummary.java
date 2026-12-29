package kr.co.mycheongyak.housing.application;

import java.time.LocalDate;
import java.util.List;

/** 지도를 멀리서 볼 때 보여 주는 지역별 접수 상태 건수입니다. */
public record AnnouncementMapSummary(LocalDate asOf, int closingWithinDays, List<Region> regions) {
    /** @param closingSoonCount 접수 중인 공고 가운데 마감이 가까운 수. {@code openCount}에 포함됩니다. */
    public record Region(String region, int openCount, int upcomingCount, int closingSoonCount, int unknownCount) { }
}
