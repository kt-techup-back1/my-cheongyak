package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.HeldHome;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 06-1 D1 대표 경계 ①~⑩. 문래 84A 서울 거주자의 예치금 기준을 사용한다. */
class ReferenceDateAcceptanceTest {
    private static final LocalDate NOTICE = LocalDate.of(2026, 11, 13);
    private static final LocalDate NOV_20 = NOTICE.plusDays(7);
    private static final long DEPOSIT = 3_000_000L;
    private final ReferenceDatePolicy policy = at(NOTICE, NOV_20);

    @Test
    void partialGroupDatesDoNotRestoreMissingHousingOrSubscriptionDates() {
        var dates = new ConfirmationDates(NOTICE, NOTICE, null, null, null, null, null);
        var partial = new ReferenceDatePolicy(NOTICE, dates);
        var home = partial.homeless(false, null, null, List.of());
        var deposit = partial.deposit(account(NOTICE.minusYears(3)), DEPOSIT);

        assertDecision(partial.householder(true), "MET", false);
        assertThat(List.of(home, deposit)).allSatisfy(check -> {
            assertThat(check.status()).isEqualTo("UNKNOWN");
            assertThat(check.unknownCause()).isEqualTo("NOT_ANSWERED");
            assertThat(check.assumedCurrentState()).isFalse();
        });
        assertThat(ReferenceDatePolicy.assumedGroups(home, deposit)).isEmpty();
        assertDecision(partial.homeless(false, true, NOTICE.minusDays(1), List.of()), "MET", false);
    }

    @Test
    void legacyDateOnNoticeConfirmsAllSnapshotGroups() {
        var dates = new ConfirmationDates(NOTICE, null, null, null, null, null, null);
        var legacy = new ReferenceDatePolicy(NOTICE, dates);
        var head = legacy.householder(true);
        var home = legacy.homeless(false, null, null, List.of());
        var deposit = legacy.deposit(account(NOTICE.minusYears(3)), DEPOSIT);

        assertDecision(head, "MET", false);
        assertDecision(home, "MET", false);
        assertDecision(deposit, "MET", false);
        assertThat(deposit.needsRankCertificate()).isFalse();
        assertThat(ReferenceDatePolicy.assumedGroups(head, home, deposit)).isEmpty();
    }

    @Test
    void legacyDateAloneStillAllowsAssumptions() {
        var dates = new ConfirmationDates(NOV_20, null, null, null, null, null, null);
        var legacy = new ReferenceDatePolicy(NOTICE, dates);
        assertDecision(legacy.householder(true), "MET", true);
        assertDecision(legacy.homeless(false, null, null, List.of()), "MET", true);
        assertDecision(legacy.deposit(account(NOTICE.minusYears(3)), DEPOSIT), "MET", true);
    }

    @Test
    void usesCurrentFactsWhenNoChangeIsKnown() {
        var earlier = at(NOTICE, NOTICE.withDayOfMonth(1));
        Check home = earlier.homeless(false, null, null, List.of());
        Check head = earlier.householder(true);
        Check amount = earlier.deposit(account(NOTICE.minusYears(3)), DEPOSIT);

        assertThat(List.of(home, head, amount)).allSatisfy(check -> assertDecision(check, "MET", true));
        assertThat(ReferenceDatePolicy.assumedGroups(home, head, amount))
                .containsExactlyInAnyOrder(AssumedGroup.HOUSEHOLD, AssumedGroup.HOUSING, AssumedGroup.SUBSCRIPTION);
    }

    @Test
    void usesConfirmedFactsWhenGroupDateMatches() {
        var sameDay = at(NOTICE, NOTICE);
        Check home = sameDay.homeless(false, null, null, List.of());
        Check head = sameDay.householder(true);
        Check amount = sameDay.deposit(account(NOTICE.minusYears(3)), DEPOSIT);

        assertThat(List.of(home, head, amount)).allSatisfy(check -> assertDecision(check, "MET", false));
        assertThat(ReferenceDatePolicy.assumedGroups(home, head, amount)).isEmpty();

        var mixed = new ReferenceDatePolicy(NOTICE,
                new ConfirmationDates(NOV_20, NOTICE, NOV_20, null, NOTICE, null, null));
        assertDecision(mixed.householder(true), "MET", false);
        assertDecision(mixed.homeless(false, null, null, List.of()), "MET", true);
        assertDecision(mixed.deposit(account(NOTICE.minusYears(3)), DEPOSIT), "MET", false);
    }

    @Test
    void distinguishesHomeHistoryFromHouseholdAssumptions() {
        Check home = policy.homeless(false, false, null, List.of());
        Check head = policy.householder(true);
        Check members = policy.householdComplete(true);

        assertDecision(home, "MET", false);
        assertDecision(head, "MET", true);
        assertDecision(members, "MET", true);
        assertThat(ReferenceDatePolicy.assumedGroups(home, head, members)).containsExactly(AssumedGroup.HOUSEHOLD);
    }

    @Test
    void distinguishesDisposalBeforeAndAfterReferenceDate() {
        LocalDate sale = NOTICE.withDayOfMonth(10);
        assertDecision(policy.homeless(false, true, sale, List.of()), "MET", false);
        assertChanged(at(NOTICE.withDayOfMonth(5), NOV_20).homeless(false, true, sale, List.of()));
        assertChanged(at(sale, NOV_20).homeless(false, true, sale, List.of()));
    }

    @Test
    void keepsFutureCandidatesSeparate() {
        LocalDate future = LocalDate.of(2026, 12, 20);
        var original = new EligibilityResult("1", "2", "3", List.of("4"), future, null,
                "NEEDS_REVIEW", "MORE_INPUT_REQUIRED", List.of(), 1L, null, null, "UNKNOWN", "UNKNOWN", null,
                EvaluationBasis.CONFIRMED, List.of(DeferralCause.USER_INPUT_MISSING), List.of(), ApplicantRole.SPOUSE);

        var result = ReferenceDatePolicy.applyFutureLimit(original, LocalDate.of(2026, 12, 17));

        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.applicant()).isEqualTo(ApplicantRole.SPOUSE);
        assertThat(result.evaluationBasis()).isEqualTo(EvaluationBasis.PROJECTED_FUTURE);
        assertThat(result.reason()).isEqualTo("MORE_INPUT_REQUIRED");
        assertThat(result.deferralCauses()).containsExactlyInAnyOrder(
                DeferralCause.FUTURE_REFERENCE_DATE, DeferralCause.USER_INPUT_MISSING);
        assertThat(result.receiptRouteScheduleIds()).isEmpty();
        assertThat(ReferenceDatePolicy.applyFutureLimit(original, future)).isEqualTo(original);
    }

    @Test
    void preservesOwnershipWhenOneOfTwoHomesIsDisposed() {
        // DISPOSED 처리 후 프로필에는 최근 처분일과 남은 주택 한 채가 전달된다.
        var remaining = new HeldHome(NOTICE.minusYears(1), Exemption.DOES_NOT_APPLY);
        Check home = policy.homeless(true, true, NOTICE.minusDays(3), List.of(remaining));

        assertDecision(home, "NOT_MET", false);
    }

    @Test
    void checksDepositAssumptionAndAccountOpeningSeparately() {
        Check earlier = policy.deposit(account(NOTICE.minusYears(3)), DEPOSIT);
        Check later = policy.deposit(account(NOTICE.plusDays(2)), DEPOSIT);

        assertDecision(earlier, "MET", true);
        assertThat(earlier.needsRankCertificate()).isTrue();
        assertDecision(later, "NOT_MET", false);
        assertThat(later.needsRankCertificate()).isFalse();
        assertDecision(policy.deposit(account(NOTICE.minusYears(3)), DEPOSIT + 1), "NOT_MET", true);
    }

    @Test
    void excludesHouseholdMemberWhoJoinedAfterNotice() {
        HouseholdMember existing = parent("existing", NOTICE.minusYears(4), false);
        HouseholdMember later = parent("later", NOTICE.plusDays(2), true);

        var members = policy.registeredMembers(List.of(existing, later));

        assertThat(members).containsExactly(existing);
        assertThat(members).noneMatch(member -> member.facts().ownsHome());
    }

    @Test
    void doesNotApplyMarriageRetroactively() {
        var spouse = new SpouseFacts(NOV_20, false, true, null, null, null, null, null, null, null, null, null);

        assertDecision(policy.marriage(spouse.marriedOn()), "NOT_MET", false);
        assertThat(policy.spouseAtNotice(spouse)).isEmpty();
        assertThat(at(NOV_20, NOV_20).spouseAtNotice(spouse)).contains(spouse);
    }

    @Test
    void confirmedNonExemptHomeTakesPrecedence() {
        assertDecision(withDisposal(NOTICE.withDayOfMonth(1), Exemption.DOES_NOT_APPLY), "NOT_MET", false);
        assertDecision(withDisposal(NOTICE, Exemption.DOES_NOT_APPLY), "NOT_MET", false);
    }

    @Test
    void defersWhenOnlyTheDisposedHomeMayDisqualify() {
        LocalDate acquired = NOTICE.withDayOfMonth(1);
        assertChanged(withDisposal(acquired, Exemption.APPLIES));
        assertChanged(withDisposal(acquired, Exemption.UNKNOWN));
        assertChanged(withDisposal(NOTICE.plusDays(1), Exemption.DOES_NOT_APPLY));
    }

    private Check withDisposal(LocalDate acquired, Exemption exemption) {
        return policy.homeless(true, true, NOV_20, List.of(new HeldHome(acquired, exemption)));
    }

    private static ReferenceDatePolicy at(LocalDate notice, LocalDate confirmed) {
        return new ReferenceDatePolicy(notice,
                new ConfirmationDates(confirmed, confirmed, confirmed, null, confirmed, null, null));
    }

    private static Subscription account(LocalDate opened) {
        return new Subscription(true, null, opened, null, opened, null, null, DEPOSIT, false);
    }

    private static HouseholdMember parent(String key, LocalDate joined, boolean owner) {
        return new HouseholdMember(key, new HouseholdFacts(Relationship.LINEAL_ASCENDANT, null, owner,
                joined, null, null, true, null, true, null, null, null, null, null));
    }

    private static void assertDecision(Check check, String status, boolean assumed) {
        assertThat(check.status()).isEqualTo(status);
        assertThat(check.assumedCurrentState()).isEqualTo(assumed);
        assertThat(check.unknownCause()).isNull();
    }

    private static void assertChanged(Check check) {
        assertThat(check.status()).isEqualTo("UNKNOWN");
        assertThat(check.unknownCause()).isEqualTo("CHANGED_AFTER_REFERENCE_DATE");
        assertThat(check.assumedCurrentState()).isFalse();
    }
}
