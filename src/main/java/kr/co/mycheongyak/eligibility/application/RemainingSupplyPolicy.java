package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulatedArea;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;

import static kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup.SUBSCRIPTION;

/** 06-1 §5 잔여세대 유형별로 필요한 요건만 선택해 검사한다. */
record RemainingSupplyPolicy(ReferenceDatePolicy dates) {
    static boolean supportsOptionalNotice(String noticeKey, RegulatedArea area) {
        return switch (noticeKey) {
            case "NOTICE:2026940007:REMAIN-OPTIONAL@v1" -> true;
            // 고촌센트럴자이 15차는 비규제지역이 확인된 경우에만 제54조 검사를 제외한다.
            case "NOTICE:2026940275:REMAIN-OPTIONAL@v1" ->
                    area.speculativeOverheated() == RegulationStatus.NOT_REGULATED
                            && area.adjustmentArea() == RegulationStatus.NOT_REGULATED;
            // 서울대벤처타운역 푸르지오 공고 1쪽은 지구 지정 전 승인 신청에 따라 비규제지역 기준으로 공급한다.
            // 이 공고의 기본 자격에만 특례를 적용하고 실제 지역 지정 상태는 유지한다.
            case "NOTICE:2026940273:REMAIN-OPTIONAL@v1" -> true;
            case null, default -> false;
        };
    }

    ConditionCheck supplyOrderRestriction(String url) {
        // 제54조 당첨 이력과 제58조 부적격 취소 답변으로 제56조 제한 여부를 추론할 수 없다.
        return new ConditionCheck("SUPPLY_ORDER_RESTRICTION", "입주자 자격 제한", "APPLICATION", "UNKNOWN",
                "신청 명의자의 전매제한 위반·공급질서 교란에 따른 입주자 자격 제한 여부를 확인하세요.",
                url, "OUT_OF_INPUT_SCOPE", false);
    }

    Check domesticResidence(Residence residence) {
        if (residence == null || residence.currentlyInKorea() == null) {
            return dates.residence(null);
        }
        // 단기 출국·생업 예외 등은 체류 여부 한 항목으로 확정할 수 없다.
        if (!residence.currentlyInKorea() || residence.overseasStayExceeded() == OverseasStay.YES) {
            return new Check(SUBSCRIPTION, "UNKNOWN", false, "RULE_NOT_VERIFIED");
        }
        return dates.residence(true);
    }

    Check postApplicationResidence(String region, Residence residence) {
        if (residence == null || residence.currentSidoCode() == null) {
            return dates.residence(null);
        }
        String sido = residence.currentSidoCode();
        if ("SEOUL".equals(region) && "11".equals(sido) || "GYEONGGI".equals(region) && "41".equals(sido)) {
            return dates.residence(true);
        }
        // 다른 시·도는 공고별 추가 요건의 유무와 범위가 확인될 때까지 보류한다.
        return new Check(SUBSCRIPTION, "UNKNOWN", false, "SOURCE_MISSING");
    }
}
