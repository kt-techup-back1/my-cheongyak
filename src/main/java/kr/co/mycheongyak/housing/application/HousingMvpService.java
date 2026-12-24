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

    public HousingMvpService(AnnouncementQueryService announcements) {
        this.announcements = announcements;
    }

    public MapPins listMapPins(MapQuery query) {
        final int maxPins = 200;

        // 확장 검색 필터 연동
        if (query.keyword() != null
            || query.districtCode() != null
            || query.housingType() != null
            || query.recruitmentType() != null
            || query.supplyType() != null
            || query.minExclusiveAreaM2() != null
            || query.maxExclusiveAreaM2() != null
            || query.receiptStatus() != null) {
        )
        //   - 공고 목록과 같은 공개 조건에 지도 범위(서·남·동·북) 조건을 더합니다. 경계 위 좌표는 포함합니다.
        //   - 검증된 좌표만 씁니다. 좌표가 없거나 미검증인 단지, 정정으로 대체된 공고는 뺍니다.
        //   - 단지마다 핀 하나이며, 정렬 후 최대 개수를 넘으면 truncated=true입니다.
        //   - 뒤집힌 범위나 좌표 범위를 벗어난 값은 400입니다.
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

    public FinanceResult estimateFinances(long announcementId, long modelId, FinanceAssumptions assumptions) {
        announcements.requireModelPrice(announcementId, modelId);
        // TODO(김동윤, #188): 선택한 주택형의 필요 자금과 납부 일정을 계산합니다(식은 04 기능 정의서 3-4).
        //   - 공식 값: 공고의 현재 revision(수정 번호)과 같은 납부 회차만 씁니다. 예전 revision 회차만 있으면 금액을 내지 않고 UNKNOWN입니다.
        //   - 가정 값: 대출·보유 자금은 요청 값으로만 계산하고 DB에 저장하지 않습니다. 응답에서 공식 값·가정·미확인을 나눕니다.
        //   - 일부 회차만 확인되면 paymentScheduleMatchesPrice=null(합계 대조 안 함), 정책값이 없으면 NEEDS_REVIEW입니다.
        throw ApiException.notImplemented();
    }

    public record MapQuery(String keyword, String region, String districtCode, String housingType, String recruitmentType,
                           String supplyType, BigDecimal minExclusiveAreaM2, BigDecimal maxExclusiveAreaM2,
                           String receiptStatus, BigDecimal west, BigDecimal south, BigDecimal east, BigDecimal north) {
    }
}
