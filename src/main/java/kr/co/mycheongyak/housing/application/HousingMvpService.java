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
    private final FinanceEvidenceReader finance;

    public HousingMvpService(AnnouncementQueryService announcements, FinanceEvidenceReader finance) {
        this.announcements = announcements;
        this.finance = finance;
    }

    public MapPins listMapPins(MapQuery query) {
        // TODO(김동윤, #193): 지도에 표시할 공고 단지 핀을 돌려줍니다.
        //   - 공고 목록과 같은 공개 조건에 지도 범위(서·남·동·북) 조건을 더합니다. 경계 위 좌표는 포함합니다.
        //   - 검증된 좌표만 씁니다. 좌표가 없거나 미검증인 단지, 정정으로 대체된 공고는 뺍니다.
        //   - 단지마다 핀 하나이며, 정렬 후 최대 개수를 넘으면 truncated=true입니다.
        //   - 뒤집힌 범위나 좌표 범위를 벗어난 값은 400입니다.
        throw ApiException.notImplemented();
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
