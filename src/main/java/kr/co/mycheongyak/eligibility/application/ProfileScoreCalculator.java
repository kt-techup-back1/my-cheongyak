package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** 06-1 §4 민영주택 가점표. 확인할 수 없는 항목은 합계에서 제외한다. */
final class ProfileScoreCalculator {
    private ProfileScoreCalculator() {
    }

    static ProfileScore calculate(ProfileAnswersSnapshot profile, LocalDate date) {
        boolean usable = profile != null && profile.applicant() != null
                && (profile.maritalStatus() == MaritalStatus.SINGLE || profile.maritalStatus() == MaritalStatus.MARRIED);
        List<ScoreItem> items = List.of(
                item("POINT-HOME", usable ? home(profile, date) : null, "무주택 기간"),
                item("POINT-DEP", usable ? dependents(profile, date) : null, "부양가족 수"),
                item("POINT-ACCOUNT", usable ? account(profile, date) : null, "청약통장 가입기간"));
        var missing = items.stream().filter(item -> item.points() == null).map(ScoreItem::name).toList();
        int sum = items.stream().filter(item -> item.points() != null).mapToInt(ScoreItem::points).sum();
        boolean complete = missing.isEmpty();
        boolean partial = !complete && missing.size() < items.size();
        return new ProfileScore(complete ? ScoreResultStatus.AVAILABLE : ScoreResultStatus.NEEDS_REVIEW,
                complete ? sum : null, List.of(),
                complete ? ScoreResultScoreCompleteness.CONFIRMED
                        : partial ? ScoreResultScoreCompleteness.PARTIAL : ScoreResultScoreCompleteness.UNKNOWN,
                partial ? sum : null, missing, items, null, date);
    }

    private static ScoreItem item(String code, Integer points, String label) {
        return new ScoreItem(code, points, label + (points == null ? " 확인 필요" : " 기준 " + points + "점"));
    }

    private static Integer home(ProfileAnswersSnapshot profile, LocalDate date) {
        var applicant = profile.applicant();
        if (applicant.birthDate() == null || !Boolean.FALSE.equals(applicant.ownsHome())
                || !Boolean.TRUE.equals(applicant.ownedHomesComplete()) || !profile.homes().isEmpty()
                || !Boolean.TRUE.equals(applicant.householdMembersComplete())
                || applicant.householdOwnedHomeCount() == null || applicant.householdOwnedHomeCount() != 0
                || profile.household().stream().anyMatch(m -> m.facts() == null || !Boolean.FALSE.equals(m.facts().ownsHome()))) {
            return null;
        }
        LocalDate start = applicant.birthDate().plusYears(30);
        if (profile.maritalStatus() == MaritalStatus.MARRIED) {
            var spouse = profile.spouse() == null ? null : profile.spouse().facts();
            if (spouse == null || spouse.marriedOn() == null || spouse.marriedOn().isAfter(date)
                    || !Boolean.FALSE.equals(spouse.ownsHome()) || !Boolean.FALSE.equals(spouse.ownedHomePreviously())) {
                return null;
            }
            if (spouse.marriedOn().isBefore(start)) {
                start = spouse.marriedOn();
            }
        }
        if (applicant.ownedHomePreviously() == null) {
            return null;
        }
        if (applicant.ownedHomePreviously()) {
            LocalDate disposed = applicant.disposedHomeOn();
            if (disposed == null || disposed.isAfter(date)) {
                return null;
            }
            if (disposed.isAfter(start)) {
                start = disposed;
            }
        }
        return start.isAfter(date) ? 0 : Math.min(32, 2 + 2 * (int) ChronoUnit.YEARS.between(start, date));
    }

    private static Integer dependents(ProfileAnswersSnapshot profile, LocalDate date) {
        if (!Boolean.TRUE.equals(profile.applicant().householdMembersComplete())) {
            return null;
        }
        int count = 0;
        if (profile.maritalStatus() == MaritalStatus.MARRIED) {
            if (profile.spouse() == null || profile.spouse().facts() == null
                    || profile.spouse().facts().marriedOn() == null || profile.spouse().facts().marriedOn().isAfter(date)) {
                return null;
            }
            count++;
        }
        // TODO(박상민, #191): 직계존속과 30세 이상 직계비속 등 추가 인정 요건은 확인 전까지 보류한다.
        for (var member : profile.household()) {
            var child = member.facts();
            if (child == null || child.relationship() != Relationship.LINEAL_DESCENDANT
                    || child.birthDate() == null || child.birthDate().isAfter(date)
                    || !child.birthDate().plusYears(30).isAfter(date)
                    || child.joinedHouseholdOn() == null || child.joinedHouseholdOn().isAfter(date)
                    || !Boolean.TRUE.equals(child.sameResidentRegister())
                    || !Boolean.TRUE.equals(child.actuallyResidingTogether())
                    || !Boolean.TRUE.equals(child.isUnmarried()) || !Boolean.FALSE.equals(child.ownsHome())
                    || child.overseasStayExceeded() != OverseasStay.NO) {
                return null;
            }
            count++;
        }
        return Math.min(35, 5 + 5 * count);
    }

    private static Integer account(ProfileAnswersSnapshot profile, LocalDate date) {
        var own = profile.subscription();
        if (!validAccount(own, profile.applicant().birthDate(), date)) {
            return null;
        }
        LocalDate joined = own.accountQualifyingJoinedOn();
        int points = joined.plusMonths(6).isAfter(date) ? 1 : 2 + (int) ChronoUnit.YEARS.between(joined, date);
        if (profile.maritalStatus() == MaritalStatus.MARRIED) {
            Integer bonus = spouseBonus(profile, date);
            if (bonus == null) {
                return null;
            }
            points += bonus;
        }
        return Math.min(17, points);
    }

    private static Integer spouseBonus(ProfileAnswersSnapshot profile, LocalDate date) {
        var spouse = profile.spouse();
        if (spouse == null || spouse.facts() == null || spouse.subscription() == null) {
            return null;
        }
        var account = spouse.subscription();
        if (Boolean.FALSE.equals(account.accountHasAccount()) || Boolean.TRUE.equals(account.accountWasUsedForWinning())) {
            return 0;
        }
        if (!validAccount(account, spouse.facts().birthDate(), date)) {
            return null;
        }
        // ALONE도 배우자 가입기간의 절반을 인정한다. 환산 6개월과 1년은 원기간 1년과 2년이다.
        LocalDate joined = account.accountQualifyingJoinedOn();
        if (!joined.plusYears(2).isAfter(date)) {
            return 3;
        }
        return joined.plusYears(1).isAfter(date) ? 1 : 2;
    }

    private static boolean validAccount(Subscription account, LocalDate birth, LocalDate date) {
        // TODO(박상민, #191): 미성년 가입기간의 인정 상한과 반기간 윤일 경계를 검증한다.
        return account != null && Boolean.TRUE.equals(account.accountHasAccount())
                && account.accountType() == AccountType.HOUSING_SUBSCRIPTION_SAVINGS
                && Boolean.FALSE.equals(account.accountWasUsedForWinning())
                && account.accountQualifyingJoinedOn() != null && !account.accountQualifyingJoinedOn().isAfter(date)
                && birth != null && !account.accountQualifyingJoinedOn().isBefore(birth.plusYears(19));
    }
}
