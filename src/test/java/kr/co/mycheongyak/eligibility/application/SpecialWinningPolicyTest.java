package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Applicant;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpecialSupplyExemption;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SupplyCategory;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Winning;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static kr.co.mycheongyak.eligibility.domain.FamilySupply.FIRST_TIME_BUYER;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.MULTI_CHILD;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.NEWBORN;
import static kr.co.mycheongyak.eligibility.domain.FamilySupply.NEWLYWED;
import static kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpecialSupplyExemption.NONE;
import static kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SupplyCategory.GENERAL_LOTTERY;
import static kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SupplyCategory.SP_MULTI;
import static kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner.APPLICANT;
import static kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner.SPOUSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 06-1 §3 문래 회원 당첨 이력 정답 사례. */
class SpecialWinningPolicyTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 13);
    private static final LocalDate MARRIED = LocalDate.of(2023, 11, 13);
    private static final LocalDate BIRTH = LocalDate.of(2024, 6, 19);
    private static final String LIMIT = "REWINNING_RESTRICTION";
    private static final String ONCE = "SPECIAL_SUPPLY_ONCE";
    private final Applicant applicant = mock(Applicant.class);
    private final List<Winning> wins = new ArrayList<>();
    private final HouseholdFacts child = mock(HouseholdFacts.class);
    private ApplicantRole role = ApplicantRole.SELF;

    SpecialWinningPolicyTest() {
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.unbornChildCount()).thenReturn((short) 0);
        when(applicant.childCount()).thenReturn(1);
        when(child.relationship()).thenReturn(ProfileAnswersSnapshot.Relationship.LINEAL_DESCENDANT);
        when(child.birthDate()).thenReturn(BIRTH.minusDays(1));
        when(child.isAdopted()).thenReturn(false);
    }

    @Test
    void t01ExplicitNoHistory() {
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("MET");
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("MET");
    }

    @Test
    void t02RestrictionEndIsInclusive() {
        add(APPLICANT, MARRIED, GENERAL_LOTTERY, NONE, DATE);
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("NOT_MET");
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("MET");
        wins.clear();
        add(APPLICANT, MARRIED, GENERAL_LOTTERY, NONE, DATE.minusDays(1));
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("MET");
        assertThat(check(NEWBORN, "NO_RECENT_WIN").status()).isEqualTo("NOT_MET");
    }

    @Test
    void unregulatedNoticeExemptsOnlyRewinningEvenWhenRestrictionIsActive() {
        add(APPLICANT, MARRIED, SP_MULTI, NONE, DATE.plusYears(1));
        var answers = new DisqualifiedWinPolicy.Answers(new DisqualifiedWinPolicy.History(true, DATE.minusMonths(2)),
                new DisqualifiedWinPolicy.History(false, null));
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, DATE, DATE, DATE, null, null);

        assertThat(check(MULTI_CHILD, LIMIT, answers).status()).isEqualTo("NOT_MET");
        assertThat(evaluate(MULTI_CHILD, answers, dates, true))
                .extracting(ConditionCheck::conditionCode, ConditionCheck::status)
                .contains(tuple(LIMIT, "MET"), tuple("DISQUALIFIED_WIN", "NOT_MET"), tuple(ONCE, "NOT_MET"));
    }

    @Test
    void unregulatedNoticeStillRequiresSpecialSupplyHistory() {
        add(APPLICANT, null, SP_MULTI, NONE, null);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, DATE, DATE, DATE, null, null);
        for (var family : FamilySupply.values()) {
            assertThat(evaluate(family, null, dates, true))
                    .extracting(ConditionCheck::conditionCode, ConditionCheck::status)
                    .contains(tuple(LIMIT, "MET"), tuple(ONCE, "NOT_ANSWERED"));
        }
    }

    @Test
    void t03SpecialSupplySurvivesExpiredRestriction() {
        add(APPLICANT, MARRIED, SP_MULTI, NONE, DATE.minusDays(1));
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("MET");
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("NOT_MET");
    }

    @Test
    void t04PremaritalPartnerDependsOnSupplyAndApplicant() {
        add(SPOUSE, MARRIED.minusDays(1), SP_MULTI, NONE, DATE);
        for (var supply : List.of(FIRST_TIME_BUYER, NEWLYWED, NEWBORN)) {
            assertThat(check(supply, LIMIT).status()).isEqualTo("MET");
            assertThat(check(supply, ONCE).status()).isEqualTo("MET");
        }
        assertThat(check(NEWBORN, "NO_RECENT_WIN").status()).isEqualTo("MET");
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("NOT_MET");
        assertThat(check(FamilySupply.ELDERLY_PARENT_SUPPORT, LIMIT).status()).isEqualTo("NOT_MET");
        role = ApplicantRole.SPOUSE;
        assertThat(check(FIRST_TIME_BUYER, LIMIT).status()).isEqualTo("NOT_MET");
    }

    @Test
    void t05NewlywedCannotReuseMarriageException() {
        add(APPLICANT, MARRIED.minusDays(1), SP_MULTI, NONE, DATE);
        assertThat(check(NEWLYWED, ONCE).status()).isEqualTo("MET");
        wins.clear();
        add(APPLICANT, MARRIED.minusDays(1), SP_MULTI, null, DATE);
        assertThat(check(NEWLYWED, ONCE).status()).isEqualTo("NOT_ANSWERED");
        wins.clear();
        add(APPLICANT, MARRIED.minusDays(1), SupplyCategory.SP_MARRY,
                SpecialSupplyExemption.PRE_MARRIAGE_NEWLYWED, DATE);
        assertThat(check(NEWLYWED, ONCE).status()).isEqualTo("NOT_MET");
    }

    @Test
    void missingWinningHistoryCannotSuspendChildlessHomeFailure() {
        assertHomeDecision(null, null, "NOT_ANSWERED", false);
    }

    @Test
    void childBornBeforeCutoffCannotSuspendHomeFailure() {
        assertHomeDecision(BIRTH.minusDays(1), null, "NOT_ANSWERED", false);
    }

    @Test
    void qualifyingBirthWithoutPriorSpecialSupplyCannotSuspendHomeFailure() {
        assertHomeDecision(BIRTH, false, "MET", false);
    }

    @Test
    void qualifyingBirthWithPriorSpecialSupplyRequiresDisposalReview() {
        add(APPLICANT, MARRIED, SP_MULTI, NONE, DATE.minusDays(1));
        assertHomeDecision(BIRTH, true, "MET", true);
    }

    @Test
    void qualifyingBirthWithMissingHistoryKeepsPossibleExemptionOpen() {
        assertHomeDecision(BIRTH, null, "NOT_ANSWERED", true);
    }

    private void assertHomeDecision(LocalDate birth, Boolean history, String onceStatus, boolean review) {
        when(applicant.hasWinningHistory()).thenReturn(history);
        when(applicant.childCount()).thenReturn(birth == null ? 0 : 1);
        when(child.birthDate()).thenReturn(birth);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, DATE, DATE, DATE, null, null);
        var spouse = new ProfileAnswersSnapshot.SpouseFacts(MARRIED, false, false, false, null,
                false, null, null, null, null, null, null);
        var home = new ProfileAnswersSnapshot.Home("home", ProfileAnswersSnapshot.HomeOwner.APPLICANT,
                null, mock(ProfileAnswersSnapshot.HomeFacts.class), false);
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, dates, null, null,
                new ProfileAnswersSnapshot.Spouse(spouse, null, null),
                birth == null ? List.of() : List.of(new ProfileAnswersSnapshot.HouseholdMember("child", child)),
                List.of(home), wins);
        var policy = new SpecialWinningPolicy(new ReferenceDatePolicy(DATE, dates), NEWLYWED, role, "https://example.com");
        var checks = new ArrayList<>(policy.evaluate(profile, Optional.of(birth == null ? Set.of() : Set.of("child"))));
        assertThat(checks).extracting(ConditionCheck::conditionCode, ConditionCheck::status)
                .contains(tuple(ONCE, onceStatus));
        assertThat(checks.stream().anyMatch(c -> "CHILDBIRTH_HOME_REVIEW".equals(c.conditionCode())))
                .isEqualTo(review);
        checks.add(new ConditionCheck("HOUSEHOLD_HOMELESS", "무주택", "APPLICATION", "NOT_MET", "", "", null));
        var decision = MemberEligibilityDecision.decide(NEWLYWED, checks, "PARTIAL_RULES", false, false);
        assertThat(decision.status()).isEqualTo(review ? "NEEDS_REVIEW" : "NOT_MET");
    }

    @Test
    void t06BirthDoesNotWaiveRewinningOrApplyToFirstPurchase() {
        when(child.birthDate()).thenReturn(BIRTH);
        add(APPLICANT, MARRIED, SP_MULTI, NONE, DATE);
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("MET");
        assertThat(check(MULTI_CHILD, ONCE).reason()).contains("출산 특례");
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("NOT_MET");
        assertThat(check(FIRST_TIME_BUYER, ONCE).status()).isEqualTo("NOT_MET");
    }

    @Test
    void t07BirthExceptionOnlyOnce() {
        when(child.birthDate()).thenReturn(BIRTH);
        add(APPLICANT, DATE.minusYears(1), SP_MULTI, SpecialSupplyExemption.CHILDBIRTH_EXTRA_ONCE, DATE);
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("NOT_MET");
    }

    @Test
    void t08SameAnnouncementDayRequiresValidWinnerEvidence() {
        add(APPLICANT, MARRIED, SP_MULTI, NONE, DATE);
        add(SPOUSE, MARRIED, GENERAL_LOTTERY, NONE, DATE);
        var duplicate = check(MULTI_CHILD, "SIMULTANEOUS_WIN");
        assertThat(duplicate.status()).isEqualTo("UNKNOWN");
        assertThat(duplicate.reason()).contains("공공임대주택", "접수일시(분 단위)", "생년월일");
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("UNKNOWN");
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void t09NoInferenceFromLegacyTextOrMissingEndDate() {
        add(APPLICANT, MARRIED, null, null, null);
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo("NOT_ANSWERED");
        wins.clear();
        add(APPLICANT, null, GENERAL_LOTTERY, NONE, DATE);
        assertThat(check(MULTI_CHILD, LIMIT).status()).isEqualTo("NOT_ANSWERED");
    }

    @ParameterizedTest
    @CsvSource({
            "2021-11-13, 2026-11-13, NOT_MET, NOT_ANSWERED",
            "2021-11-14, 2026-11-12, NOT_ANSWERED, NOT_MET",
            "2021-11-14, 2026-11-13, NOT_MET, NOT_MET",
            "2021-11-13, 2026-11-12, NOT_ANSWERED, NOT_ANSWERED"
    })
    void undatedWinKeepsIndependentConfirmedRestrictions(LocalDate won, LocalDate until,
                                                        String restriction, String recent) {
        add(APPLICANT, null, GENERAL_LOTTERY, NONE, null);
        add(APPLICANT, won, GENERAL_LOTTERY, NONE, until);
        for (int i = 0; i < 2; i++) {
            assertThat(check(FIRST_TIME_BUYER, LIMIT).status()).isEqualTo(restriction);
            assertThat(check(FIRST_TIME_BUYER, "NO_RECENT_WIN").status()).isEqualTo(recent);
            assertThat(check(FIRST_TIME_BUYER, ONCE).status()).isEqualTo("NOT_ANSWERED");
            assertThat(check(null, LIMIT).status()).isEqualTo(restriction);
            java.util.Collections.reverse(wins);
        }
    }

    @Test
    void undatedWinDoesNotReinstateExcludedPartnerWin() {
        add(APPLICANT, null, GENERAL_LOTTERY, NONE, null);
        add(SPOUSE, MARRIED.minusDays(1), GENERAL_LOTTERY, NONE, DATE);
        assertThat(check(FIRST_TIME_BUYER, LIMIT).status()).isEqualTo("NOT_ANSWERED");
        assertThat(check(FIRST_TIME_BUYER, "NO_RECENT_WIN").status()).isEqualTo("NOT_ANSWERED");
    }

    @ParameterizedTest
    @CsvSource({
            "true, 2026-11-14, NOT_MET,",
            "true, 2026-11-13, UNKNOWN, RULE_NOT_VERIFIED",
            "true,           , NOT_ANSWERED,",
            "true, 2024-06-18, NOT_ANSWERED,",
            "    ,           , NOT_ANSWERED,",
            "false,2026-11-13, NOT_ANSWERED,",
            "false,          , MET,"
    })
    void childbirthRequiresConsistentAdoptionAtNotice(Boolean adopted, LocalDate adoptedOn,
                                                      String status, String cause) {
        add(APPLICANT, MARRIED, SP_MULTI, NONE, DATE.minusDays(1));
        when(child.birthDate()).thenReturn(BIRTH);
        when(child.isAdopted()).thenReturn(adopted);
        when(child.adoptedOn()).thenReturn(adoptedOn);
        var result = check(MULTI_CHILD, ONCE);
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.unknownCause()).isEqualTo(cause);
    }

    @Test
    void t10NoCancellationFieldCannotCertifyArticle58() {
        assertThat(check(MULTI_CHILD, "DISQUALIFIED_WIN").unknownCause()).isEqualTo("OUT_OF_INPUT_SCOPE");
    }

    // 태아 수 답변에 따른 출산 특례 판정을 고정해, 본인 정보 null 처리가 기존 답변의 결과를 바꾸지 않는지 확인한다.
    @ParameterizedTest
    @CsvSource({"0,NOT_MET", "1,UNKNOWN", ",NOT_ANSWERED"})
    void answeredUnbornChildCountDecidesBirthException(Short unborn, String expected) {
        when(applicant.unbornChildCount()).thenReturn(unborn);
        add(APPLICANT, DATE.minusYears(1), SP_MULTI, NONE, DATE.minusDays(1));
        assertThat(check(MULTI_CHILD, ONCE).status()).isEqualTo(expected);
    }

    private void add(WinningOwner owner, LocalDate won, SupplyCategory category,
                     SpecialSupplyExemption exemption, LocalDate until) {
        wins.add(new Winning(owner, null, new WinningFacts(won, "SP_MULTI", category, exemption, until)));
    }

    @Test
    void cancellationOnlyBlocksTheNamedApplicantAcrossSupplies() {
        var answers = new DisqualifiedWinPolicy.Answers(new DisqualifiedWinPolicy.History(false, null),
                new DisqualifiedWinPolicy.History(true, DATE.minusMonths(2)));
        for (FamilySupply supply : new FamilySupply[]{null, MULTI_CHILD}) {
            role = ApplicantRole.SELF;
            assertThat(check(supply, "DISQUALIFIED_WIN", answers).status()).isEqualTo("MET");
            role = ApplicantRole.SPOUSE;
            var blocked = check(supply, "DISQUALIFIED_WIN", answers);
            assertThat(blocked.status()).isEqualTo("NOT_MET");
            var decision = MemberEligibilityDecision.decide(supply, List.of(blocked), "PARTIAL_RULES", false, false);
            assertThat(decision.status()).isEqualTo("NOT_MET");
            assertThat(decision.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
        }
    }

    @Test
    void connectedAnswersDistinguishMissingFlagFromMissingDate() {
        var answers = new DisqualifiedWinPolicy.Answers(new DisqualifiedWinPolicy.History(null, null),
                new DisqualifiedWinPolicy.History(true, null));
        assertThat(check(null, "DISQUALIFIED_WIN", answers).status()).isEqualTo("NOT_ANSWERED");
        role = ApplicantRole.SPOUSE;
        var missingDate = check(null, "DISQUALIFIED_WIN", answers);
        assertThat(missingDate.status()).isEqualTo("UNKNOWN");
        assertThat(missingDate.unknownCause()).isEqualTo("RULE_NOT_VERIFIED");
    }

    // 단순 포기·미계약은 일반 당첨 기록을 유지하고 부적격 취소 여부에 false로 답한다.
    // 취소 이력이 함께 있는 경우는 일반 당첨과 별개의 사건이다.
    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "단순 계약 포기,       2026-11-13, false,           , NOT_MET,      MET,",
            "단순 미계약,          2026-11-12, false,           , MET,          MET,",
            "부적격 취소만 존재,              , true, 2026-03-10, MET,          NOT_MET,",
            "두 제한 모두 유효,    2026-11-14, true, 2026-03-10, NOT_MET,      NOT_MET,",
            "부적격 제한만 만료,   2026-11-14, true, 2025-11-12, NOT_MET,      MET,",
            "취소 여부 미확인,     2026-11-14,     ,           , NOT_MET,      NOT_ANSWERED,",
            "취소 건 당첨일 누락,  2026-11-14, true,           , NOT_MET,      UNKNOWN, RULE_NOT_VERIFIED"
    })
    void independentRestrictions(String scenario, LocalDate until, Boolean canceled, LocalDate canceledWin,
                                 String expected54, String expected58, String cause58) {
        if (until != null) {
            add(APPLICANT, DATE.minusYears(2), GENERAL_LOTTERY, NONE, until);
        }
        var answers = new DisqualifiedWinPolicy.Answers(new DisqualifiedWinPolicy.History(canceled, canceledWin), null);
        assertRestrictions(scenario, answers, expected54, expected58, cause58);
    }

    // #192 합의(7828247872): 일반 당첨 이력은 고정하고 명의별 #252 답변만 바꾼다.
    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "단순 포기·미계약, false,           , MET,",
            "부적격 취소,     true, 2026-03-10, NOT_MET,",
            "취소 당첨일 미상, true,           , UNKNOWN, RULE_NOT_VERIFIED",
            "취소 여부 미상,       ,           , NOT_ANSWERED,"
    })
    void cancellationAnswersStayPersonalWithinSameHousehold(String scenario, Boolean canceled, LocalDate wonOn,
                                                            String status, String cause) {
        add(APPLICANT, DATE.minusYears(2), GENERAL_LOTTERY, NONE, DATE.minusDays(1));
        var selected = new DisqualifiedWinPolicy.History(canceled, wonOn);
        var other = Boolean.FALSE.equals(canceled)
                ? new DisqualifiedWinPolicy.History(true, DATE.minusMonths(1))
                : new DisqualifiedWinPolicy.History(false, null);
        role = ApplicantRole.SELF;
        assertRestrictions(scenario, new DisqualifiedWinPolicy.Answers(selected, other), "MET", status, cause);
        role = ApplicantRole.SPOUSE;
        assertRestrictions(scenario, new DisqualifiedWinPolicy.Answers(other, selected), "MET", status, cause);
    }

    @Test
    void missingRewinningEndDoesNotHideDisqualifiedWin() {
        add(APPLICANT, DATE.minusYears(2), GENERAL_LOTTERY, NONE, null);
        var answers = new DisqualifiedWinPolicy.Answers(new DisqualifiedWinPolicy.History(true, DATE.minusMonths(2)), null);
        assertRestrictions("재당첨 제한 종료일 누락", answers, "NOT_ANSWERED", "NOT_MET", null);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-11-13,           , NOT_MET,",
            "2026-11-12,           , UNKNOWN, RULE_NOT_VERIFIED",
            "2026-11-13, 2026-11-14, UNKNOWN, RULE_NOT_VERIFIED",
            "2026-11-14, 2026-11-13, NOT_MET,"
    })
    void passesEffectiveHousingDateToCancellationPolicy(LocalDate legacy, LocalDate housing,
                                                        String status, String cause) {
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(legacy, null, housing, null, null, null, null);
        var active = new DisqualifiedWinPolicy.History(true, DATE.minusMonths(1));
        var answers = new DisqualifiedWinPolicy.Answers(active, null);

        assertThat(evaluate(null, answers, dates))
                .filteredOn(c -> "DISQUALIFIED_WIN".equals(c.conditionCode()))
                .singleElement().satisfies(check -> {
                    assertThat(check.status()).isEqualTo(status);
                    assertThat(check.unknownCause()).isEqualTo(cause);
                    assertThat(check.assumedCurrentState()).isNotEqualTo(true);
                });
    }

    private void assertRestrictions(String scenario, DisqualifiedWinPolicy.Answers answers,
                                    String expected54, String expected58, String cause58) {
        for (FamilySupply supply : new FamilySupply[]{null, MULTI_CHILD}) {
            var checks = evaluate(supply, answers);
            assertThat(checks).as("%s / %s", scenario, supply)
                    .filteredOn(c -> LIMIT.equals(c.conditionCode()) || "DISQUALIFIED_WIN".equals(c.conditionCode()))
                    .extracting(ConditionCheck::conditionCode, ConditionCheck::status, ConditionCheck::unknownCause)
                    .containsExactlyInAnyOrder(
                            tuple(LIMIT, expected54, null),
                            tuple("DISQUALIFIED_WIN", expected58, cause58));
            if ("NOT_MET".equals(expected54) || "NOT_MET".equals(expected58)) {
                var decision = MemberEligibilityDecision.decide(supply, checks, "PARTIAL_RULES", false, false);
                assertThat(decision.status()).as("%s / %s", scenario, supply).isEqualTo("NOT_MET");
                assertThat(decision.reason()).isEqualTo("REQUIRED_CONDITION_NOT_MET");
            }
        }
    }

    private ConditionCheck check(FamilySupply supply, String code) {
        return check(supply, code, null);
    }

    private ConditionCheck check(FamilySupply supply, String code, DisqualifiedWinPolicy.Answers answers) {
        return evaluate(supply, answers).stream()
                .filter(c -> c.conditionCode().equals(code)).findFirst().orElseThrow();
    }

    private List<ConditionCheck> evaluate(FamilySupply supply, DisqualifiedWinPolicy.Answers answers) {
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(DATE, DATE, DATE, DATE, DATE, null, null);
        return evaluate(supply, answers, dates);
    }

    private List<ConditionCheck> evaluate(FamilySupply supply, DisqualifiedWinPolicy.Answers answers,
                                          ProfileAnswersSnapshot.ConfirmationDates dates) {
        return evaluate(supply, answers, dates, false);
    }

    private List<ConditionCheck> evaluate(FamilySupply supply, DisqualifiedWinPolicy.Answers answers,
                                          ProfileAnswersSnapshot.ConfirmationDates dates, boolean unregulated) {
        when(applicant.hasWinningHistory()).thenReturn(wins.stream().anyMatch(w -> w.role() == APPLICANT));
        var spouse = new ProfileAnswersSnapshot.SpouseFacts(MARRIED, false, false, false, null,
                wins.stream().anyMatch(w -> w.role() == SPOUSE), null, null, null, null, null, null);
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.MARRIED, applicant, dates, null, null,
                new ProfileAnswersSnapshot.Spouse(spouse, null, null),
                List.of(new ProfileAnswersSnapshot.HouseholdMember("child", child)), List.of(), wins);
        var policy = new SpecialWinningPolicy(new ReferenceDatePolicy(DATE, dates), supply, role, "https://example.com");
        var keys = Optional.of(Set.of("child"));
        if (unregulated) {
            return policy.evaluate(profile, keys, Optional.ofNullable(answers), true);
        }
        return answers == null ? policy.evaluate(profile, keys) : policy.evaluate(profile, keys, Optional.of(answers));
    }
}
