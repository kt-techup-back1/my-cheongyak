package kr.co.mycheongyak.personalization.application;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/** MVP OpenAPI에 정의된 요청·응답 계약입니다. */
public final class PersonalizationMvpContract {
    private PersonalizationMvpContract() {
    }

    public record CalendarDays(
            List<DayCount> days) {
    }

    public record DayCount(
            LocalDate date,
            Integer count) {
    }

    public record CalendarEvents(
            List<CalendarEvent> items) {
    }

    public record CalendarEvent(
            String announcementId,
            String title,
            Schedule schedule) {
    }

    public record Schedule(
            String id,
            String supplyId,
            ScheduleType type,
            LocalDate startsOn,
            LocalDate endsOn,
            ScheduleArea area) {
    }

    public enum ScheduleType {
        RECEIPT,
        PRIORITY_1_RECEIPT,
        PRIORITY_2_RECEIPT,
        WINNER,
        CONTRACT,
        SPECIAL_RECEIPT
    }

    public enum ScheduleArea {
        LOCAL,
        PROVINCE,
        OTHER_AREA
    }

    public record DiscoveryQuery(
            DiscoveryScope scope,
            String keyword,
            Region region,
            String districtCode,
            HousingType housingType,
            RecruitmentType recruitmentType,
            SupplyType supplyType,
            BigDecimal minExclusiveAreaM2,
            BigDecimal maxExclusiveAreaM2,
            ReceiptStatus receiptStatus,
            List<DiscoveryQueryAnalysisStateItem> analysisStates,
            Bounds bounds,
            Integer page,
            Integer size) {
    }

    public enum DiscoveryScope {
        ALL,
        CANDIDATE,
        EXCLUDED,
        CLOSED
    }

    public enum Region {
        SEOUL,
        GYEONGGI
    }

    public enum HousingType {
        PRIVATE_APT,
        PUBLIC_SALE,
        HAPPY_RENTAL,
        NATIONAL_RENTAL,
        PURCHASE_RENTAL,
        OFFICETEL_URBAN,
        JEONSE_RENTAL,
        UNKNOWN
    }

    public enum RecruitmentType {
        MAIN,
        REMAINING,
        UNKNOWN
    }

    public enum SupplyType {
        GENERAL,
        FIRST_TIME_BUYER,
        NEWLYWED,
        NEWBORN,
        YOUTH,
        MULTI_CHILD,
        ELDERLY_PARENT_SUPPORT,
        INSTITUTION_RECOMMENDATION,
        RELOCATED_INSTITUTION,
        SPECIAL_OTHER,
        RENTAL
    }

    public enum ReceiptStatus {
        UPCOMING,
        OPEN,
        CLOSED,
        UNKNOWN,
        CANCELED
    }

    public enum DiscoveryQueryAnalysisStateItem {
        ELIGIBLE,
        INELIGIBLE,
        USER_INPUT_NEEDED,
        NOTICE_RULE_CHECK_NEEDED,
        UNSUPPORTED
    }

    public record Bounds(
            BigDecimal west,
            BigDecimal south,
            BigDecimal east,
            BigDecimal north) {
    }

    public record DiscoveryPage(
            DiscoveryPageWalkingEvaluation walkingEvaluation,
            List<MatchItem> items,
            Integer page,
            Integer size,
            Integer totalElements,
            DiscoveryPageMap map) {
    }

    public record DiscoveryPageWalkingEvaluation(
            Integer evaluatedAnnouncementCount,
            Boolean truncated) {
    }

    public record MatchItem(
            String id,
            String title,
            Region region,
            LocalDate noticeDate,
            URI officialUrl,
            List<SupplyType> supplyTypes,
            SourceStatus sourceStatus,
            MatchItemEligibilityStatus eligibilityStatus,
            MatchItemAnalysisState analysisState,
            MatchItemEvaluationBasis evaluationBasis,
            List<MatchItemDeferralCauseItem> deferralCauses,
            MatchItemNoticeLifecycleStatus noticeLifecycleStatus,
            List<CandidateBasis> candidateBases,
            List<ConfirmationItem> confirmationItems,
            MatchItemLivingEnvironmentStatus livingEnvironmentStatus,
            Integer matchedFacilityCount,
            Integer averageWalkingSeconds) {
    }

    public enum SourceStatus {
        ACTIVE,
        MISSING_UNCONFIRMED,
        CANCELED_CONFIRMED
    }

    public enum MatchItemEligibilityStatus {
        MET,
        NEEDS_REVIEW,
        NOT_MET
    }

    public enum MatchItemAnalysisState {
        ELIGIBLE,
        INELIGIBLE,
        USER_INPUT_NEEDED,
        NOTICE_RULE_CHECK_NEEDED,
        UNSUPPORTED
    }

    public enum MatchItemEvaluationBasis {
        CONFIRMED,
        PROJECTED_FUTURE
    }

    public enum MatchItemDeferralCauseItem {
        USER_INPUT_MISSING,
        NOTICE_DATA_MISSING,
        RULE_UNVERIFIED,
        UNSUPPORTED_SUPPLY,
        FUTURE_REFERENCE_DATE
    }

    public enum MatchItemNoticeLifecycleStatus {
        ACTIVE,
        CLOSED,
        CANCELED,
        MISSING_UNCONFIRMED
    }

    public record CandidateBasis(
            CandidateBasisApplicantRole applicantRole,
            String supplyId,
            String housingModelId,
            CandidateBasisBasisStatus basisStatus,
            CandidateBasisRankGroup rankGroup,
            CandidateBasisPriorityGroup priorityGroup,
            List<CandidateBasisAssumedCurrentStateGroupItem> assumedCurrentStateGroups,
            List<String> receiptScheduleIds) {
    }

    public enum CandidateBasisApplicantRole {
        SELF,
        SPOUSE,
        FIANCE
    }

    public enum CandidateBasisBasisStatus {
        ELIGIBLE,
        NEEDS_REVIEW,
        PROJECTED_FUTURE
    }

    public enum CandidateBasisRankGroup {
        FIRST,
        SECOND,
        UNKNOWN
    }

    public enum CandidateBasisPriorityGroup {
        LOCAL,
        PROVINCE,
        METROPOLITAN_OTHER,
        UNKNOWN
    }

    public enum CandidateBasisAssumedCurrentStateGroupItem {
        HOUSEHOLD,
        HOUSING,
        SUBSCRIPTION
    }

    public record ConfirmationItem(
            String supplyId,
            String conditionCode,
            ConfirmationItemAction action,
            String message) {
    }

    public enum ConfirmationItemAction {
        USER_INPUT,
        OFFICIAL_NOTICE
    }

    public enum MatchItemLivingEnvironmentStatus {
        MET,
        NOT_MET,
        LOCATION_UNCONFIRMED,
        ROUTE_FAILED,
        QUOTA_PARTIAL,
        NOT_EVALUATED
    }

    public record DiscoveryPageMap(
            List<MapPin> items,
            Boolean truncated) {
    }

    public record MapPin(
            String announcementId,
            String complexId,
            Point point) {
    }

    public record Point(
            BigDecimal longitude,
            BigDecimal latitude) {
    }

    public record Dashboard(
            Integer candidateCount,
            Integer projectedCandidateCount,
            DashboardScore score,
            Integer newMatchCount,
            List<UpcomingEvent> upcomingEvents,
            List<AnnouncementSummary> closingSoon,
            Integer interestCount,
            Boolean profileComplete,
            List<DashboardUnavailableSection> unavailableSections) {
    }

    /** 조회에 실패해 null인 {@link Dashboard} 필드입니다. 입력이 없거나 비회원이라 비어 있는 값은 넣지 않습니다. */
    public enum DashboardUnavailableSection {
        @JsonProperty("candidateCount") CANDIDATE_COUNT,
        @JsonProperty("projectedCandidateCount") PROJECTED_CANDIDATE_COUNT,
        @JsonProperty("score") SCORE,
        @JsonProperty("newMatchCount") NEW_MATCH_COUNT,
        @JsonProperty("upcomingEvents") UPCOMING_EVENTS,
        @JsonProperty("closingSoon") CLOSING_SOON,
        @JsonProperty("interestCount") INTEREST_COUNT,
        @JsonProperty("profileComplete") PROFILE_COMPLETE
    }

    public record DashboardScore(
            DashboardScoreStatus status,
            Integer totalPoints,
            List<DashboardScoreAssumedCurrentStateGroupItem> assumedCurrentStateGroups,
            DashboardScoreScoreCompleteness scoreCompleteness,
            Integer partialConfirmedPoints,
            List<String> missingItemCodes,
            List<DashboardScoreItem> items,
            String ruleVersion,
            LocalDate referenceDate) {
    }

    public enum DashboardScoreStatus {
        AVAILABLE,
        NEEDS_REVIEW
    }

    public enum DashboardScoreAssumedCurrentStateGroupItem {
        HOUSEHOLD,
        HOUSING,
        SUBSCRIPTION
    }

    public enum DashboardScoreScoreCompleteness {
        CONFIRMED,
        PARTIAL,
        UNKNOWN
    }

    public record DashboardScoreItem(
            String name,
            Integer points,
            String reason) {
    }

    public record UpcomingEvent(
            String announcementId,
            String title,
            Schedule schedule) {
    }

    public record AnnouncementSummary(
            String id,
            String title,
            Region region,
            LocalDate noticeDate,
            URI officialUrl,
            List<SupplyType> supplyTypes,
            SourceStatus sourceStatus) {
    }
}
