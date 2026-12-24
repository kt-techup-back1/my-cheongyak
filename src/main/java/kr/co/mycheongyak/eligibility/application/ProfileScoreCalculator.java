package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.DependentRules;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AccountType;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.OverseasStay;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;

import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 06-1 §4 민영주택 가점표. 확인할 수 없는 항목은 합계에서 제외한다. */
final class ProfileScoreCalculator {
    private static final int MAX_ACCOUNT_POINTS = 17;
    private static final LocalDate MINOR_PERIOD_SPLIT = LocalDate.of(2024, 1, 1);
    private static final LocalDate MINOR_CAP_EFFECTIVE = LocalDate.of(2024, 7, 1);

    private ProfileScoreCalculator() {
    }

    static ProfileScore calculate(ProfileAnswersSnapshot profile, LocalDate date, boolean elderlyParentSupply,
                                  DependentRules rules) {
        var checks = marriageChecks(profile, elderlyParentSupply);
        List<ScoreItem> items = List.of(
                item("POINT-HOME", checks.home() ? home(profile, date) : null, "무주택 기간"),
                item("POINT-DEP", checks.dependents() ? dependents(profile, date, rules) : null, "부양가족 수"),
                item("POINT-ACCOUNT", checks.account() ? account(profile, date, elderlyParentSupply) : null, "청약통장 가입기간"));
        var missing = items.stream().filter(item -> item.points() == null).map(ScoreItem::name).toList();
        int sum = items.stream().filter(item -> item.points() != null).mapToInt(ScoreItem::points).sum();
        boolean complete = missing.isEmpty();
        boolean partial = !complete && missing.size() < items.size();
        return new ProfileScore(complete ? ScoreResultStatus.AVAILABLE : ScoreResultStatus.NEEDS_REVIEW,
                complete ? sum : null, assumptions(profile, date, missing),
                complete ? ScoreResultScoreCompleteness.CONFIRMED
                        : partial ? ScoreResultScoreCompleteness.PARTIAL : ScoreResultScoreCompleteness.UNKNOWN,
                partial ? sum : null, missing, items, null, date);
    }

    private static List<ScoreResultAssumedCurrentStateGroupItem> assumptions(
            ProfileAnswersSnapshot profile, LocalDate date, List<String> missing) {
        if (profile == null || profile.confirmationDates() == null) {
            return List.of();
        }
        var policy = new ReferenceDatePolicy(date, profile.confirmationDates());
        var assumed = Arrays.stream(AssumedGroup.values()).filter(policy::assumesCurrentState).toList();
        return scoreGroups(assumed, missing);
    }

    // 기본 가점과 공고별 가점 모두 실제 산정한 항목에 쓰인 추정 그룹만 표시한다.
    static List<ScoreResultAssumedCurrentStateGroupItem> scoreGroups(List<AssumedGroup> assumed, List<String> missing) {
        return assumed.stream().filter(group -> switch (group) {
            case HOUSEHOLD -> !missing.contains("POINT-DEP") || !missing.contains("POINT-HOME");
            case HOUSING -> !missing.contains("POINT-HOME");
            case SUBSCRIPTION -> !missing.contains("POINT-ACCOUNT");
        }).map(group -> ScoreResultAssumedCurrentStateGroupItem.valueOf(group.name())).toList();
    }

    private record MarriageChecks(boolean home, boolean dependents, boolean account) { }

    private static MarriageChecks marriageChecks(ProfileAnswersSnapshot profile, boolean elderlyParentSupply) {
        var status = profile == null || profile.applicant() == null ? null : profile.maritalStatus();
        boolean known = status != null && (status != MaritalStatus.MARRIED
                || profile.spouse() != null && profile.spouse().facts() != null && profile.spouse().facts().marriedOn() != null);
        // 이혼·사별은 과거 혼인일을 알 수 없어 무주택 기간의 기산일만 보류한다.
        boolean home = known && status != MaritalStatus.DIVORCED && status != MaritalStatus.WIDOWED;
        return new MarriageChecks(home, known, known || status != null && elderlyParentSupply);
    }

    static List<String> missingInputs(ProfileAnswersSnapshot profile, LocalDate date, boolean elderlyParentSupply,
                                      DependentRules rules) {
        var checks = marriageChecks(profile, elderlyParentSupply);
        var missing = new ArrayList<String>();
        if (!checks.home() || missingHomeInputs(profile, date)) {
            missing.add("POINT-HOME");
        }
        if (!checks.dependents() || dependents(profile, date, rules) == null) {
            missing.add("POINT-DEP");
        }
        if (!checks.account() || missingAccountInputs(profile, date, elderlyParentSupply)) {
            missing.add("POINT-ACCOUNT");
        }
        return List.copyOf(missing);
    }

    private static boolean missingHomeInputs(ProfileAnswersSnapshot profile, LocalDate date) {
        var applicant = profile.applicant();
        if (applicant.birthDate() == null || applicant.householdOwnedHomeCount() == null
                || !Boolean.TRUE.equals(applicant.ownedHomesComplete())
                || !Boolean.TRUE.equals(applicant.householdMembersComplete())
                || missingOwnership(applicant.ownsHome(), applicant.ownedHomePreviously(), applicant.disposedHomeOn())) {
            return true;
        }
        if (marriedAt(profile, date)) {
            var spouse = profile.spouse().facts();
            if (missingOwnership(spouse.ownsHome(), spouse.ownedHomePreviously(), spouse.disposedHomeOn())) {
                return true;
            }
        }
        return profile.household().stream().anyMatch(member -> missingMemberHome(member.facts(), date));
    }

    private static boolean missingOwnership(Boolean ownsHome, Boolean ownedPreviously, LocalDate disposedOn) {
        return ownsHome == null || ownedPreviously == null || ownedPreviously && disposedOn == null;
    }

    private static boolean missingMemberHome(HouseholdFacts facts, LocalDate date) {
        if (facts == null) {
            return true;
        }
        return !excludedFromHomeCheck(facts, date) && (facts.ownsHome() == null
                || Boolean.TRUE.equals(facts.ownsHomePreviously()) && facts.disposedHomeOn() == null);
    }

    private static boolean missingAccountInputs(ProfileAnswersSnapshot profile, LocalDate date, boolean elderlyParentSupply) {
        var own = profile.subscription();
        if (missingSubscription(own, profile.applicant().birthDate())) {
            return true;
        }
        if (elderlyParentSupply || !marriedAt(profile, date) || !own.accountHasAccount()) {
            return false;
        }
        if (date != null && Integer.valueOf(MAX_ACCOUNT_POINTS).equals(ownAccountPoints(profile, date))) {
            return false;
        }
        var spouse = profile.spouse();
        var account = spouse.subscription();
        if (account != null && (Boolean.TRUE.equals(account.accountWasUsedForWinning())
                || date != null && accountStartsAfter(account, date))) {
            return false;
        }
        return missingSubscription(account, spouse.facts().birthDate());
    }

    private static boolean missingSubscription(Subscription account, LocalDate birth) {
        return account == null || account.accountHasAccount() == null || account.accountHasAccount()
                && (birth == null || account.accountType() == null || account.accountQualifyingJoinedOn() == null
                || account.accountWasUsedForWinning() == null);
    }

    private static ScoreItem item(String code, Integer points, String label) {
        return new ScoreItem(code, points, label + (points == null ? " 확인 필요" : " 기준 " + points + "점"));
    }

    private static boolean marriedAt(ProfileAnswersSnapshot profile, LocalDate date) {
        if (date == null) {
            return profile.maritalStatus() == MaritalStatus.MARRIED;
        }
        return ApplicantRole.SPOUSE.sharesHousehold(profile, date);
    }

    private static Integer home(ProfileAnswersSnapshot profile, LocalDate date) {
        var applicant = profile.applicant();
        if (missingHomeInputs(profile, date) || applicant.ownsHome() || !profile.homes().isEmpty()
                || applicant.householdOwnedHomeCount() != 0
                || profile.household().stream().anyMatch(m -> !confirmedWithoutHome(m.facts(), date))) {
            return null;
        }
        LocalDate start = applicant.birthDate().plusYears(30);
        if (marriedAt(profile, date)) {
            var spouse = profile.spouse().facts();
            if (spouse.ownsHome()) {
                return null;
            }
            if (spouse.marriedOn().isBefore(start)) {
                start = spouse.marriedOn();
            }
            if (spouse.ownedHomePreviously()) {
                var disposed = spouse.disposedHomeOn();
                if (!disposed.isBefore(date)) {
                    return null;
                }
                if (!disposed.isBefore(spouse.marriedOn()) && disposed.isAfter(start)) {
                    start = disposed;
                }
            }
        }
        if (applicant.ownedHomePreviously()) {
            LocalDate disposed = applicant.disposedHomeOn();
            if (!disposed.isBefore(date)) {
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
        if (excludedFromHomeCheck(member, date)) {
            return true;
        }
        return Boolean.FALSE.equals(member.ownsHome()) && pastOwnershipResolved(member, date);
    }

    private static boolean excludedFromHomeCheck(HouseholdFacts member, LocalDate date) {
        return member.relationship() == Relationship.OTHER || afterReference(member.joinedHouseholdOn(), date);
    }

    // 공고일 미확인 시 사건일의 선후 관계는 추정하지 않는다.
    private static boolean afterReference(LocalDate event, LocalDate date) {
        return date != null && event != null && event.isAfter(date);
    }

    private static boolean pastOwnershipResolved(HouseholdFacts member, LocalDate date) {
        if (member.disposedHomeOn() == null) {
            return !Boolean.TRUE.equals(member.ownsHomePreviously());
        }
        return date == null || member.disposedHomeOn().isBefore(date);
    }

    private static Integer dependents(ProfileAnswersSnapshot profile, LocalDate date, DependentRules rules) {
        if (!Boolean.TRUE.equals(profile.applicant().householdMembersComplete())) {
            return null;
        }
        int count = marriedAt(profile, date) ? 1 : 0;
        for (var member : profile.household()) {
            Boolean eligible = dependent(profile, member.facts(), date, rules);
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
    private static Boolean dependent(ProfileAnswersSnapshot profile, HouseholdFacts facts, LocalDate date,
                                     DependentRules rules) {
        if (facts == null || facts.relationship() == null) {
            return null;
        }
        if (facts.relationship() == Relationship.OTHER
                || Boolean.FALSE.equals(facts.actuallyResidingTogether())
                || afterReference(facts.joinedHouseholdOn(), date)
                || afterReference(facts.birthDate(), date)
                || afterReference(facts.adoptedOn(), date)) {
            return false;
        }
        if (facts.birthDate() == null || facts.joinedHouseholdOn() == null
                || facts.actuallyResidingTogether() == null
                || !pastOwnershipResolved(facts, date)) {
            return null;
        }
        if (facts.ownsHome() == null) {
            return null;
        }
        if (facts.ownsHome()) {
            return false;
        }
        // 공고일이 없으면 입력 누락만 확인하고, 기준일에 적용할 법령이 없으면 부양가족 판정을 보류한다.
        if (date != null && rules == null) {
            return null;
        }
        if (date != null && rules.overseasStayRestriction() && facts.overseasStayExceeded() != OverseasStay.NO) {
            // 30세 미만 직계비속은 공고일 국내 체류 예외를 확인하기 전까지 보류한다(#205).
            if (facts.overseasStayExceeded() == null || facts.relationship() == Relationship.LINEAL_DESCENDANT
                    && facts.birthDate().plusYears(30).isAfter(date)) {
                return null;
            }
            return false;
        }
        if (facts.relationship() == Relationship.LINEAL_DESCENDANT) {
            if (!childRegisterConfirmed(profile, facts, date) || facts.isUnmarried() == null) {
                return null;
            }
            return facts.isUnmarried() && (date == null || facts.birthDate().plusYears(30).isAfter(date)
                    || !facts.joinedHouseholdOn().plusYears(rules.adultChildRegistrationYears()).isAfter(date));
        }
        if ((facts.relationship() == Relationship.SPOUSE_LINEAL_ASCENDANT && !marriedAt(profile, date))
                || afterReference(facts.joinedHouseholdOn().plusYears(3), date)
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

    private static boolean childRegisterConfirmed(ProfileAnswersSnapshot profile, HouseholdFacts child, LocalDate date) {
        if (child.registeredWith() != RegisteredWith.SPOUSE) {
            return Boolean.TRUE.equals(child.sameResidentRegister());
        }
        // sameResidentRegister는 신청자 기준이므로 분리세대 배우자 등본에만 등재된 자녀는 false다.
        return Boolean.FALSE.equals(child.sameResidentRegister()) && marriedAt(profile, date)
                && Boolean.FALSE.equals(profile.spouse().facts().sameResidentRegisterAsApplicant());
    }

    private static Integer account(ProfileAnswersSnapshot profile, LocalDate date, boolean elderlyParentSupply) {
        var points = ownAccountPoints(profile, date);
        // 본인 인정기간만으로 상한에 도달하면 배우자 통장 정보가 없어도 점수가 확정된다.
        if (points == null || points == MAX_ACCOUNT_POINTS || elderlyParentSupply || !marriedAt(profile, date)) {
            return points;
        }
        return accountWithSpouseBonus(profile, date, points);
    }

    private static Integer ownAccountPoints(ProfileAnswersSnapshot profile, LocalDate date) {
        var own = profile.subscription();
        LocalDate marriedOn = marriedAt(profile, date) ? profile.spouse().facts().marriedOn() : null;
        LocalDate joined = recognizedStart(own, profile.applicant().birthDate(), marriedOn, date);
        if (joined == null) {
            return null;
        }
        int points = joined.plusMonths(6).isAfter(date) ? 1 : 2 + (int) ChronoUnit.YEARS.between(joined, date);
        return Math.min(MAX_ACCOUNT_POINTS, points);
    }

    private static Integer accountWithSpouseBonus(ProfileAnswersSnapshot profile, LocalDate date, int ownPoints) {
        var spouse = profile.spouse();
        if (spouse == null || spouse.facts() == null || spouse.subscription() == null) {
            return null;
        }
        var account = spouse.subscription();
        if (Boolean.FALSE.equals(account.accountHasAccount()) || Boolean.TRUE.equals(account.accountWasUsedForWinning())
                || accountStartsAfter(account, date)) {
            return Math.min(MAX_ACCOUNT_POINTS, ownPoints);
        }
        LocalDate joined = recognizedStart(account, spouse.facts().birthDate(), spouse.facts().marriedOn(), date);
        if (joined == null) {
            return null;
        }
        // ALONE도 배우자 가입기간의 절반을 인정한다. 환산 6개월과 1년은 원기간 1년과 2년이다.
        LocalDate firstYear = joined.plusYears(1);
        LocalDate secondYear = joined.plusYears(2);
        // 06-1 §4: 윤일 경계에서도 최소 가산점으로 상한에 도달하면 합산 점수는 확정된다.
        if (joined.getMonth() == Month.FEBRUARY && joined.getDayOfMonth() == 29
                && (date.equals(firstYear) || date.equals(secondYear))) {
            int minimumBonus = date.equals(firstYear) ? 1 : 2;
            return ownPoints + minimumBonus >= MAX_ACCOUNT_POINTS ? MAX_ACCOUNT_POINTS : null;
        }
        int bonus = date.isBefore(firstYear) ? 1 : date.isBefore(secondYear) ? 2 : 3;
        return Math.min(MAX_ACCOUNT_POINTS, ownPoints + bonus);
    }

    private static boolean accountStartsAfter(Subscription account, LocalDate date) {
        var opened = account.accountOpenedOn();
        var joined = account.accountQualifyingJoinedOn();
        return (opened != null && opened.isAfter(date)) || (joined != null && joined.isAfter(date));
    }

    /** 제10조제6항과 제1287호 부칙 제3조. 미성년 기간의 초과분만큼 점수 계산 시작일을 늦춘다. */
    private static LocalDate recognizedStart(Subscription account, LocalDate birth, LocalDate marriedOn, LocalDate date) {
        if (missingSubscription(account, birth) || !account.accountHasAccount()
                || account.accountType() != AccountType.HOUSING_SUBSCRIPTION_SAVINGS
                || account.accountWasUsedForWinning()
                || accountStartsAfter(account, date)) {
            return null;
        }
        LocalDate joined = account.accountQualifyingJoinedOn();
        if (joined.isBefore(birth)) {
            return null;
        }
        LocalDate adultOn = birth.plusYears(19);
        if (marriedOn != null && marriedOn.isBefore(adultOn)) {
            adultOn = marriedOn;
        }
        if (!joined.isBefore(adultOn)) {
            return joined;
        }

        // 미성년 구간은 기준일과 성년 도달일 중 이른 날에 끝나므로 성년 이후 기간은 보존된다.
        LocalDate minorEnd = date.isBefore(adultOn) ? date : adultOn;
        if (date.isBefore(MINOR_CAP_EFFECTIVE) || !minorEnd.isAfter(MINOR_PERIOD_SPLIT)) {
            return later(joined, minorEnd.minusYears(2));
        }
        LocalDate afterOldCap = later(joined, MINOR_PERIOD_SPLIT.minusYears(2));
        return later(afterOldCap, minorEnd.minusYears(5));
    }

    private static LocalDate later(LocalDate first, LocalDate second) {
        return first.isAfter(second) ? first : second;
    }
}
