package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;

import java.math.BigDecimal;

/** 문래 4-5 민영 생애최초. 납세 신고와 단독세대 면적 제한을 별도로 평가한다. */
record FirstPurchasePolicy(ReferenceDatePolicy policy) {
    // OpenAPI paidIncomeTaxForFiveYears는 직업·최근 납세와 5개년 요건을 묶은 자기신고다.
    ConditionCheck tax(Boolean declared, String url) {
        var dates = policy.dates();
        boolean confirmed = policy.date().equals(dates.incomeAssetConfirmedOn())
                || policy.date().equals(policy.legacyConfirmationDate());
        String status;
        String message;
        if (declared == null) {
            status = "NOT_ANSWERED";
            message = "신청 명의자의 공고일 현재 근로·사업 또는 최근 1년 근로·사업소득세 납부 여부와 "
                    + "공제·감면으로 납부의무액이 없는 경우를 포함한 5개년 소득세 요건을 확인하세요.";
        } else if (!confirmed) {
            status = "NOT_ANSWERED";
            message = "신청 명의자의 소득세 답변이 모집공고일 기준인지 확인할 수 없습니다. 공고일 기준으로 다시 확인하세요.";
        } else {
            status = declared ? "MET" : "NOT_MET";
            message = declared ? "신청 명의자가 근로·사업 또는 최근 납세 요건과 5개년 소득세 요건을 모두 충족한다고 답했습니다."
                    : "신청 명의자가 근로·사업 또는 최근 납세 요건과 5개년 소득세 요건 중 하나 이상을 충족하지 않는다고 답했습니다.";
        }
        return new ConditionCheck("FIRST_INCOME_TAX", "근로·사업 또는 최근 납세 및 5개년 소득세",
                "APPLICATION", status, message, url, null);
    }

    Check singleHouseholdArea(ProfileAnswersSnapshot profile, ApplicantRole role, EligibilitySource.Model model) {
        var applicant = profile.applicant();
        var spouse = profile.spouse() == null ? null : profile.spouse().facts();
        if (applicant == null || !role.sharesHousehold(profile, policy.date()) || profile.maritalStatus() == null) {
            return policy.householdComplete(null);
        }
        if (profile.maritalStatus() == MaritalStatus.MARRIED) {
            return spouse != null && policy.spouseAtNotice(spouse).isPresent()
                    ? new Check(AssumedGroup.HOUSEHOLD, "MET", false, null) : policy.householdComplete(null);
        }
        var complete = policy.householdComplete(applicant.householdMembersComplete());
        if (!"MET".equals(complete.status()) || applicant.householdSize() == null || applicant.householdSize() < 1
                || applicant.childCount() == null || profile.household().stream().anyMatch(m -> m.facts() == null)) {
            return policy.householdComplete(null);
        }
        var members = policy.registeredMembers(profile.household());
        if (members.stream().anyMatch(m -> Boolean.TRUE.equals(m.facts().sameResidentRegister())
                && (m.facts().relationship() == ProfileAnswersSnapshot.Relationship.LINEAL_ASCENDANT
                || m.facts().relationship() == ProfileAnswersSnapshot.Relationship.LINEAL_DESCENDANT))) {
            return complete;
        }
        if (applicant.householdSize() != 1 || !members.isEmpty() || applicant.childCount() != 0) {
            return policy.householdComplete(null);
        }
        if (model == null) {
            return new Check(AssumedGroup.HOUSEHOLD, "UNKNOWN", false, "NOT_ANSWERED",
                    "단독세대 전용면적 60㎡ 이하 여부를 확인하려면 주택형을 선택하세요.");
        }
        if (model.exclusiveAreaM2() == null || model.exclusiveAreaM2().signum() <= 0) {
            return new Check(AssumedGroup.HOUSEHOLD, "UNKNOWN", false, "SOURCE_MISSING",
                    "모집공고에서 선택한 주택형의 전용면적을 확인하세요.");
        }
        return model.exclusiveAreaM2().compareTo(BigDecimal.valueOf(60)) <= 0 ? complete
                : new Check(AssumedGroup.HOUSEHOLD, "NOT_MET", complete.assumedCurrentState(), null);
    }
}
