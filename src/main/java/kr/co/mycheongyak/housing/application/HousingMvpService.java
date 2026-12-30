package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceAssumptions;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceResult;
import kr.co.mycheongyak.housing.application.HousingMvpContract.MapPins;
import kr.co.mycheongyak.housing.application.HousingMvpContract.MapPin;
import kr.co.mycheongyak.housing.application.HousingMvpContract.Point;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/** 지도와 자금 분석의 실행 시작점입니다. 기존 공고 조회 계약을 통해 동일한 공고·주택형 소속을 확인합니다. */
@Service
public class HousingMvpService {
    private final AnnouncementQueryService announcements;
    private final FinanceEvidenceReader finance;

    public HousingMvpService(AnnouncementQueryService announcements, FinanceEvidenceReader finance) {
        this.announcements = announcements;
        this.finance = finance;
    }

    public MapPins listMapPins(MapQuery query) {
        final int maxPins = 200;

        // TODO: 지역 외 지도 필터를 지원합니다. 공고 목록·지역별 공고 수에도 없는 조건이라 공개 규칙을 먼저 정해야 합니다.
        if (query.keyword() != null
            || query.districtCode() != null
            || query.housingType() != null
            || query.recruitmentType() != null
            || query.supplyType() != null
            || query.minExclusiveAreaM2() != null
            || query.maxExclusiveAreaM2() != null
            || query.receiptStatus() != null) {
            // 빈 결과로 오해하지 않게 501로 알려 줍니다.
            throw ApiException.notImplemented();
        }
        var locations = announcements.findVerifiedComplexLocations(
            query.west(),
            query.south(),
            query.east(),
            query.north(),
            query.region()
        );

        boolean truncated = locations.size() > maxPins;

        var items = locations.stream()
            .limit(maxPins)
            .map(location -> new MapPin(
                Long.toString(location.announcementId()),
                Long.toString(location.complexId()),
                new Point(
                    location.longitude(),
                    location.latitude()
                )
            ))
            .toList();

        return new MapPins(items, truncated);
    }

    /**
     * 선택한 주택형의 필요 자금과 납부 일정을 계산합니다. 사용자 가정은 응답 계산에만 쓰고 저장하지 않습니다.
     *
     * @throws ApiException 다른 공고의 주택형이면 404, 가정 금액이 분양가보다 크면 400
     */
    public FinanceResult estimateFinances(long announcementId, long modelId, FinanceAssumptions assumptions) {
        return FinanceCalculator.calculate(finance.read(announcementId, modelId), assumptions);
    }

    public record MapQuery(String keyword, String region, String districtCode, String housingType, String recruitmentType,
                           String supplyType, BigDecimal minExclusiveAreaM2, BigDecimal maxExclusiveAreaM2,
                           String receiptStatus, BigDecimal west, BigDecimal south, BigDecimal east, BigDecimal north) {
    }
}
