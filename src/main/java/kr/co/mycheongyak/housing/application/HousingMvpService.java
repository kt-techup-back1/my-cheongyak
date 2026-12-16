package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceAssumptions;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceResult;
import kr.co.mycheongyak.housing.application.HousingMvpContract.MapPins;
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
        // TODO(김동윤, #193): 공개 목록 필터에 경계 범위를 적용하고 검증된 단지 좌표만 정렬·상한 적용합니다.
        throw ApiException.notImplemented();
    }

    public FinanceResult estimateFinances(long announcementId, long modelId, FinanceAssumptions assumptions) {
        announcements.requireModelPrice(announcementId, modelId);
        // TODO(김동윤, #188): 주택형 소속과 현재 공고 리비전을 확인해 공식 납부 조건과 사용자 가정을 구분합니다.
        // TODO(김동윤, #188): 금액·날짜·리비전 중 미확인 정보를 보류하고 완전한 납부 일정에서만 합계를 검산합니다.
        throw ApiException.notImplemented();
    }

    public record MapQuery(String keyword, String region, String districtCode, String housingType, String recruitmentType,
                           String supplyType, BigDecimal minExclusiveAreaM2, BigDecimal maxExclusiveAreaM2,
                           String receiptStatus, BigDecimal west, BigDecimal south, BigDecimal east, BigDecimal north) {
    }
}
