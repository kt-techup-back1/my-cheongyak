package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Residence;
import kr.co.mycheongyak.member.answer.application.ResidenceCodes;

import static kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup.SUBSCRIPTION;

/** 06-1 §5 제47조의3 일반공급의 주택건설지역 거주 요건을 확인한다. */
record IllegalResupplyPolicy(ReferenceDatePolicy dates, EligibilitySource source) {
    Check residence(Residence residence) {
        if (residence == null || residence.currentSidoCode() == null) {
            return dates.residence(null);
        }
        boolean matches;
        if ("SEOUL".equals(source.region())) {
            matches = "11".equals(residence.currentSidoCode());
        } else if ("GYEONGGI".equals(source.region())) {
            var areas = source.housingAreaCodes();
            if (areas == null || areas.isEmpty()) {
                return new Check(SUBSCRIPTION, "UNKNOWN", false, "SOURCE_MISSING");
            }
            if (residence.currentSigunguCode() == null) {
                return dates.residence(null);
            }
            var city = ResidenceCodes.housingArea(residence.currentSigunguCode());
            var constructionAreas = areas.stream().map(ResidenceCodes::housingArea).toList();
            matches = city != null && "41".equals(residence.currentSidoCode()) && constructionAreas.contains(city);
            if (!matches && (city == null || constructionAreas.contains(null))) {
                return new Check(SUBSCRIPTION, "UNKNOWN", false, "SOURCE_MISSING");
            }
        } else {
            return new Check(SUBSCRIPTION, "UNKNOWN", false, "SOURCE_MISSING");
        }
        if (matches && residence.overseasStayExceeded() == null) {
            return dates.residence(null);
        }
        if (matches && residence.overseasStayExceeded() == OverseasStay.YES) {
            return new Check(SUBSCRIPTION, "UNKNOWN", false, "RULE_NOT_VERIFIED");
        }
        return dates.residence(matches);
    }
}
