package kr.co.mycheongyak.housing.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record AnnouncementDetail(String id, String title, String region, LocalDate noticeDate, String officialUrl,
        String sourceStatus, List<String> supplyTypes, OffsetDateTime updatedAt, long announcementRevision,
        OffsetDateTime lastSeenAt, String noticeAddress, String cancellationNoticeUrl, List<Complex> complexes,
        List<HousingModel> unassignedHousingModels, List<Supply> supplies, List<Schedule> schedules,
        List<MissingField> missingFields) {
    public record Complex(String id, String name, String address, String associationStatus,
                          List<HousingModel> housingModels) { }

    public record HousingModel(String id, String name, BigDecimal exclusiveAreaM2, Long topPriceWon,
                               Integer specialHouseholdTotal, List<Quantity> supplyQuantities) { }

    public record Quantity(String supplyId, Integer householdCount, String status) { }

    public record Supply(String id, String type) { }

    public record Schedule(String id, String supplyId, String type, LocalDate startsOn, LocalDate endsOn, String area) { }

    public record MissingField(String field, String cause) { }
}
