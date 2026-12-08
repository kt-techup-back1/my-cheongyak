package kr.co.mycheongyak.housing.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record EligibilitySource(long announcementId, long revision, String noticeFingerprint,
                                LocalDate noticeDate, String officialUrl, String region, String sourceStatus,
                                String housingClassification, List<String> housingAreaCodes, long supplyId,
                                String supplyType, Model model, List<Schedule> schedules) {
    public EligibilitySource {
        housingAreaCodes = housingAreaCodes == null ? null : List.copyOf(housingAreaCodes);
        schedules = List.copyOf(schedules);
    }

    public record Model(long id, BigDecimal exclusiveAreaM2, Integer householdCount, String quantityStatus) { }

    public record Schedule(long id, String type, LocalDate startsOn, LocalDate endsOn, String area) { }
}
