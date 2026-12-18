package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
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
        return calculate(profile, date, false);
    }

    static ProfileScore calculate(ProfileAnswersSnapshot profile, LocalDate date, boolean elderlyParentSupply) {
        boolean usable = profile != null && profile.applicant() != null
                && (profile.maritalStatus() == MaritalStatus.SINGLE || profile.maritalStatus() == MaritalStatus.MARRIED);
        boolean marriageKnown = usable && (profile.maritalStatus() == MaritalStatus.SINGLE
                || profile.spouse() != null && profile.spouse().facts() != null && profile.spouse().facts().marriedOn() != null);
        boolean canCheckAccount = marriageKnown || usable && elderlyParentSupply;
        List<ScoreItem> items = List.of(
                item("POINT-HOME", marriageKnown ? home(profile, date) : null, "무주택 기간"),
                item("POINT-DEP", marriageKnown ? dependents(profile, date) : null, "부양가족 수"),
                item("POINT-ACCOUNT", canCheckAccount ? account(profile, date, elderlyParentSupply) : null, "청약통장 가입기간"));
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

    private static boolean marriedAt(ProfileAnswersSnapshot profile, LocalDate date) {
        return ApplicantRole.SPOUSE.sharesHousehold(profile, date);
    }

    private static Integer home(ProfileAnswersSnapshot profile, LocalDate date) {
        var applicant = profile.applicant();
        if (applicant.birthDate() == null || !Boolean.FALSE.equals(applicant.ownsHome())
                || !Boolean.TRUE.equals(applicant.ownedHomesComplete()) || !profile.homes().isEmpty()
                || !Boolean.TRUE.equals(applicant.householdMembersComplete())
                || applicant.householdOwnedHomeCount() == null || applicant.householdOwnedHomeCount() != 0
                || profile.household().stream().anyMatch(m -> !confirmedWithoutHome(m.facts(), date))) {
            return null;
        }
        LocalDate start = applicant.birthDate().plusYears(30);
        if (marriedAt(profile, date)) {
            var spouse = profile.spouse().facts();
            if (!Boolean.FALSE.equals(spouse.ownsHome()) || spouse.ownedHomePreviously() == null) {
                return null;
            }
            if (spouse.marriedOn().isBefore(start)) {
                start = spouse.marriedOn();
            }
            if (spouse.ownedHomePreviously()) {
                var disposed = spouse.disposedHomeOn();
                if (disposed == null || !disposed.isBefore(date)) {
                    return null;
                }
                if (!disposed.isBefore(spouse.marriedOn()) && disposed.isAfter(start)) {
                    start = disposed;
                }
            }
        }
        if (applicant.ownedHomePreviously() == null) {
            return null;
        }
        if (applicant.ownedHomePreviously()) {
            LocalDate disposed = applicant.disposedHomeOn();
            if (disposed == null || !disposed.isBefore(date)) {
                return null;
            }
            if (disposed.isAfter(start)) {
                start = disposed;
            }
        }
        return start.isAfter(date) ? 0 : Math.min(32, 2 + 2 * (int) ChronoUnit.YEARS.between(start, date));
    }

    private static boolean confirmedWithoutHome(HouseholdFacts member, LocalDate date) {
        if (member == null) {
            return false;
        }
        if (member.joinedHouseholdOn() != null && member.joinedHouseholdOn().isAfter(date)) {
            return true;
        }
        return Boolean.FALSE.equals(member.ownsHome())
                && (member.disposedHomeOn() == null || member.disposedHomeOn().isBefore(date));
    }

    private static Integer dependents(ProfileAnswersSnapshot profile, LocalDate date) {
        if (!Boolean.TRUE.equals(profile.applicant().householdMembersComplete())) {
            return null;
        }
        int count = marriedAt(profile, date) ? 1 : 0;
        for (var member : profile.household()) {
            Boolean eligible = dependent(profile, member.facts(), date);
            if (eligible == null) {
                return null;
            }
            if (eligible) {
                count++;
            }
        }
        return Math.min(35, 5 + 5 * count);
    }

    // 제외가 확인된 세대원과 사실관계가 부족한 세대원을 구분한다.
    private static Boolean dependent(ProfileAnswersSnapshot profile, HouseholdFacts facts, LocalDate date) {
        if (facts == null || facts.relationship() == null) {
            return null;
        }
        if (facts.relationship() == Relationship.OTHER
                || facts.joinedHouseholdOn() != null && facts.joinedHouseholdOn().isAfter(date)
                || facts.birthDate() != null && facts.birthDate().isAfter(date)
                || facts.adoptedOn() != null && facts.adoptedOn().isAfter(date)) {
            return false;
        }
        if (facts.birthDate() == null || facts.joinedHouseholdOn() == null
                || !Boolean.TRUE.equals(facts.actuallyResidingTogether())
                || facts.overseasStayExceeded() != OverseasStay.NO
                || facts.disposedHomeOn() != null && !facts.disposedHomeOn().isBefore(date)) {
            return null;
        }
        if (facts.ownsHome() == null) {
            return null;
        }
        if (facts.ownsHome()) {
            return false;
        }
        if (facts.relationship() == Relationship.LINEAL_DESCENDANT) {
            if (!Boolean.TRUE.equals(facts.sameResidentRegister()) || facts.isUnmarried() == null) {
                return null;
            }
            // 06-1 §4: 30세 이상 미혼 직계비속의 계속 등재 기간은 공고일 기준으로 변경된다.
            int years = date.isBefore(LocalDate.of(2027, 11, 25)) ? 1 : 3;
            return facts.isUnmarried() && (facts.birthDate().plusYears(30).isAfter(date)
                    || !facts.joinedHouseholdOn().plusYears(years).isAfter(date));
        }
        if ((facts.relationship() == Relationship.SPOUSE_LINEAL_ASCENDANT && !marriedAt(profile, date))
                || facts.joinedHouseholdOn().plusYears(3).isAfter(date)
                || Boolean.TRUE.equals(facts.spouseOwnsHome()) || Boolean.FALSE.equals(profile.applicant().isHouseholder())) {
            return false;
        }
        if (profile.applicant().isHouseholder() == null || facts.spouseOwnsHome() == null) {
            return null;
        }
        if (facts.registeredWith() == RegisteredWith.SPOUSE) {
            return marriedAt(profile, date) ? profile.spouse().facts().isHouseholder() : null;
        }
        return facts.sameResidentRegister();
    }

    private static Integer account(ProfileAnswersSnapshot profile, LocalDate date, boolean elderlyParentSupply) {
        var own = profile.subscription();
        if (!validAccount(own, profile.applicant().birthDate(), date)) {
            return null;
        }
        LocalDate joined = own.accountQualifyingJoinedOn();
        int points = joined.plusMonths(6).isAfter(date) ? 1 : 2 + (int) ChronoUnit.YEARS.between(joined, date);
        if (!elderlyParentSupply && marriedAt(profile, date)) {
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
                && (account.accountOpenedOn() == null || !account.accountOpenedOn().isAfter(date))
                && Boolean.FALSE.equals(account.accountWasUsedForWinning())
                && account.accountQualifyingJoinedOn() != null && !account.accountQualifyingJoinedOn().isAfter(date)
                && birth != null && !account.accountQualifyingJoinedOn().isBefore(birth.plusYears(19));
    }
}
