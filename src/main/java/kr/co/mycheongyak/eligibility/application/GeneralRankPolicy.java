package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** 민영 일반공급 제28조. 지역 우선과 가점용 무주택 여부는 순위에서 제외한다. */
record GeneralRankPolicy(LocalDate date) {
    private static final Set<String> ACCOUNT = Set.of("SUBSCRIPTION_ACCOUNT_AMOUNT", "SUBSCRIPTION_ACCOUNT_PERIOD");
    private static final Set<String> REGULATED_RANK = Set.of("HOUSEHOLDER", "HOUSEHOLD_UNDER_TWO_HOMES", "NO_RECENT_WIN");

    String rank(List<ConditionCheck> checks, RuleSetCatalog.Selection selection) {
        var regulation = selection.commonGeneralRegulation();
        // 문래는 기존처럼 순위와 신청 자격을 분리하고, 공통 규칙은 제58조 확인 후 순위를 낸다.
        if (selection.noticeRuleSetKey() == null && (regulation == null || regulation == RegulationStatus.UNKNOWN
                || !met(checks, "DISQUALIFIED_WIN"))) {
            return "UNKNOWN";
        }
        boolean regulated = regulation != RegulationStatus.NOT_REGULATED;
        if (!met(checks, "MINIMUM_ADULT_AGE") || !met(checks, "APPLICATION_RESIDENCE")
                || !met(checks, "SUBSCRIPTION_ACCOUNT_TYPE") || !met(checks, "SUBSCRIPTION_ACCOUNT_AVAILABLE")
                || !met(checks, "REWINNING_RESTRICTION")) {
            return "UNKNOWN";
        }
        boolean rankConditionsMet = regulated
                ? REGULATED_RANK.stream().allMatch(code -> met(checks, code))
                : met(checks, "HOUSEHOLD_UNDER_TWO_HOMES");
        if (rankConditionsMet && ACCOUNT.stream().allMatch(code -> met(checks, code))) {
            return "FIRST";
        }
        // 비규제 공고는 공공주택지구 제한 적용 여부가 불명확해 주택 수만으로 2순위를 확정하지 않는다.
        boolean failed = checks.stream().anyMatch(c -> (ACCOUNT.contains(c.conditionCode())
                || regulated && REGULATED_RANK.contains(c.conditionCode()))
                && "NOT_MET".equals(c.status()) && !Boolean.TRUE.equals(c.assumedCurrentState()));
        return failed ? "SECOND" : "UNKNOWN";
    }

    private static boolean met(List<ConditionCheck> checks, String code) {
        return checks.stream().anyMatch(c -> code.equals(c.conditionCode()) && "MET".equals(c.status())
                && !Boolean.TRUE.equals(c.assumedCurrentState()));
    }

    Check recentWins(ProfileAnswersSnapshot profile, ReferenceDatePolicy policy, Set<String> memberKeys) {
        var applicant = profile.applicant();
        var spouse = profile.spouse() == null ? null : profile.spouse().facts();
        boolean married = profile.maritalStatus() == ProfileAnswersSnapshot.MaritalStatus.MARRIED
                && policy.spouseAtNotice(spouse).isPresent();
        var complete = policy.householdComplete(applicant == null ? null : applicant.householdMembersComplete());
        if (!"MET".equals(complete.status()) || !known(profile, WinningOwner.APPLICANT, applicant.hasWinningHistory())
                || married && !known(profile, WinningOwner.SPOUSE, spouse.hasWinningHistory())) {
            return missing();
        }
        // 날짜 미상 이력이 먼저 나와도 다른 이력에서 최근 당첨이 확인될 수 있다.
        boolean incomplete = false;
        for (var win : profile.winnings()) {
            if (win.role() == WinningOwner.SPOUSE && !married && spouse != null) {
                continue;
            }
            if (win.role() == null
                    || win.role() == WinningOwner.SPOUSE && spouse == null
                    || win.role() == WinningOwner.HOUSEHOLD_MEMBER && profile.household().stream()
                    .noneMatch(m -> m.memberKey() != null && m.memberKey().equals(win.memberKey()))) {
                incomplete = true;
                continue;
            }
            if (win.role() == WinningOwner.HOUSEHOLD_MEMBER && !memberKeys.contains(win.memberKey())) {
                continue;
            }
            if (win.facts() == null || win.facts().wonOn() == null) {
                incomplete = true;
                continue;
            }
            var won = win.facts().wonOn();
            if (won.isAfter(date.minusYears(5)) && !won.isAfter(date)) {
                return new Check(AssumedGroup.HOUSEHOLD, "NOT_MET", complete.assumedCurrentState(), null);
            }
        }
        return incomplete ? missing() : complete;
    }

    private static boolean known(ProfileAnswersSnapshot profile, WinningOwner owner, Boolean history) {
        return history != null && history == profile.winnings().stream().anyMatch(w -> w.role() == owner);
    }

    private static Check missing() {
        return new Check(AssumedGroup.HOUSEHOLD, "UNKNOWN", false, "NOT_ANSWERED");
    }
}
