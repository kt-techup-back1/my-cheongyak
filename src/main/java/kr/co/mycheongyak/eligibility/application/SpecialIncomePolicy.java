package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.IncomeRules;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;

import java.time.LocalDate;

/** 문래 4-3·4-5·4-6. 소득 구간과 초과 시 부동산 보완 경로를 하나의 신청 조건으로 평가한다. */
record SpecialIncomePolicy(IncomeRules rules) {
    static final String CODE = "INCOME_OR_REAL_ESTATE";

    static boolean appliesTo(FamilySupply supply) {
        return supply == FamilySupply.NEWLYWED || supply == FamilySupply.FIRST_TIME_BUYER
                || supply == FamilySupply.NEWBORN;
    }

    ConditionCheck evaluate(FamilySupply supply, ProfileAnswersSnapshot profile, LocalDate date, String url) {
        if (rules == null || !appliesTo(supply)) {
            return check("UNKNOWN", "적용할 소득표를 확인하세요.", "RULE_NOT_VERIFIED", url);
        }
        var applicant = profile.applicant();
        var dates = profile.confirmationDates();
        if (applicant == null || applicant.householdSize() == null || applicant.householdSize() < 1) {
            return missing("공고 기준 소득 산정 가구원 수를 확인하세요.", url);
        }
        var income = applicant.monthlyHouseholdIncomeWon();
        if (income == null || income < 0 || dates == null || dates.incomeReferenceYear() == null
                || dates.incomeReferenceYear() != rules.incomeYear()) {
            return missing(rules.incomeYear() + "년 기준 가구 월평균 소득을 확인하세요.", url);
        }
        int persons = applicant.householdSize();
        if (supply == FamilySupply.NEWLYWED) {
            return newlywed(profile, persons, income, url);
        }
        if (income > rules.limit(persons, 160)) {
            return lottery(profile, url);
        }
        if (supply == FamilySupply.FIRST_TIME_BUYER) {
            var family = marriedOrHasUnmarriedChild(profile, date);
            if (family == null) {
                return met("소득 160% 이하입니다. 공급 단계는 혼인·미혼 자녀 확인이 필요합니다.", url);
            }
            if (!family) {
                return met("생애최초 1인 가구 추첨공급 소득 기준(160% 이하)을 충족합니다.", url);
            }
        }
        return income <= rules.limit(persons, 130) ? met("우선공급 소득 기준(130% 이하)을 충족합니다.", url)
                : met("일반공급 소득 기준(160% 이하)을 충족합니다.", url);
    }

    private static Boolean marriedOrHasUnmarriedChild(ProfileAnswersSnapshot profile, LocalDate date) {
        var facts = profile.spouse() == null ? null : profile.spouse().facts();
        if (profile.maritalStatus() == MaritalStatus.MARRIED && facts != null && facts.marriedOn() != null
                && !facts.marriedOn().isAfter(date)) {
            return true;
        }
        for (var member : profile.household()) {
            var child = member.facts();
            if (child != null && child.relationship() == Relationship.LINEAL_DESCENDANT
                    && Boolean.TRUE.equals(child.isUnmarried()) && Boolean.TRUE.equals(child.sameResidentRegister())
                    && child.birthDate() != null && !child.birthDate().isAfter(date)
                    && child.joinedHouseholdOn() != null && !child.joinedHouseholdOn().isAfter(date)) {
                return true;
            }
        }
        var applicant = profile.applicant();
        if (profile.maritalStatus() == null || profile.maritalStatus() == MaritalStatus.MARRIED
                || !Integer.valueOf(0).equals(applicant.childCount())
                || !Boolean.TRUE.equals(applicant.householdMembersComplete())) {
            return null;
        }
        return false;
    }

    private ConditionCheck newlywed(ProfileAnswersSnapshot profile, int persons, long income, String url) {
        var applicant = profile.applicant();
        if (applicant.dualIncome() == null) {
            return missing("신혼부부 맞벌이 여부를 확인하세요.", url);
        }
        boolean dual = applicant.dualIncome();
        int general = dual ? 160 : 140;
        int priority = dual ? 120 : 100;
        if (income > rules.limit(persons, general)) {
            return lottery(profile, url);
        }
        boolean priorityEligible = income <= rules.limit(persons, priority);
        if (dual) {
            var self = applicant.monthlyApplicantIncomeWon();
            var spouse = profile.spouse() == null ? null : profile.spouse().facts();
            var partner = spouse == null ? null : spouse.monthlyIncomeWon();
            if (self == null || partner == null || self < 0 || partner < 0) {
                return missing("맞벌이 부부 각자의 월평균 소득을 확인하세요.", url);
            }
            if (self > income || partner > income - self) {
                return missing("부부 소득 합계와 가구 월평균 소득을 다시 확인하세요.", url);
            }
            long higherIncome = Math.max(self, partner);
            if (higherIncome > rules.limit(persons, 140)) {
                return lottery(profile, url);
            }
            priorityEligible = priorityEligible && higherIncome <= rules.limit(persons, 100);
        }
        return priorityEligible
                ? met("우선공급 소득 기준(" + priority + "% 이하)을 충족합니다.", url)
                : met("일반공급 소득 기준(" + general + "% 이하)을 충족합니다.", url);
    }

    private ConditionCheck lottery(ProfileAnswersSnapshot profile, String url) {
        var year = profile.confirmationDates().assetReferenceYear();
        var assets = profile.applicant().realEstateAssetsWon();
        if (year == null || year != rules.assetYear() || assets == null || assets < 0) {
            return missing("소득 상한을 초과했습니다. " + rules.assetYear() + "년 기준 세대 부동산 가액을 확인하세요.", url);
        }
        return assets <= rules.realEstateLimitWon() ? met("소득 초과 시 추첨공급 부동산 기준을 충족합니다.", url)
                : check("NOT_MET", "소득 기준과 추첨공급 부동산 상한을 모두 초과했습니다.", null, url);
    }

    private static ConditionCheck met(String message, String url) {
        return check("MET", message, null, url);
    }

    private static ConditionCheck missing(String message, String url) {
        return check("NOT_ANSWERED", message, null, url);
    }

    private static ConditionCheck check(String status, String message, String cause, String url) {
        return new ConditionCheck(CODE, "가구 월평균 소득 또는 부동산 가액", "APPLICATION", status, message, url, cause);
    }
}
