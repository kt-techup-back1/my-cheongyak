package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.ConfirmationDates;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdMember;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpouseFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Subscription;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup.HOUSEHOLD;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup.HOUSING;
import static kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup.SUBSCRIPTION;

/** 06-1 D1. 공급별 요건을 적용하기 전에 공고일에 유효한 사실과 추정 근거를 구분한다. */
record ReferenceDatePolicy(LocalDate date, ConfirmationDates dates) {
    enum Exemption { APPLIES, DOES_NOT_APPLY, UNKNOWN }
    enum Adoption { NOT_ADOPTED, DOCUMENT_REQUIRED, AFTER_NOTICE, MISSING }

    Adoption adoption(Boolean adopted, LocalDate adoptedOn, LocalDate birth) {
        if (adopted == null) {
            return Adoption.MISSING;
        }
        if (!adopted) {
            return adoptedOn == null ? Adoption.NOT_ADOPTED : Adoption.MISSING;
        }
        if (adoptedOn == null) {
            return Adoption.MISSING;
        }
        if (adoptedOn.isAfter(date)) {
            return Adoption.AFTER_NOTICE;
        }
        return birth == null || adoptedOn.isBefore(birth) ? Adoption.MISSING : Adoption.DOCUMENT_REQUIRED;
    }

    /** 제53조 적용 결과는 공급별 예외 판정에서 받는다. */
    record HeldHome(LocalDate acquiredOn, Exemption exemption) { }

    record Check(AssumedGroup group, String status, boolean assumedCurrentState, String unknownCause, String guidance) {
        Check(AssumedGroup group, String status, boolean assumedCurrentState, String unknownCause) {
            this(group, status, assumedCurrentState, unknownCause, null);
        }

        boolean needsRankCertificate() {
            return group == SUBSCRIPTION && assumedCurrentState;
        }
    }

    static List<AssumedGroup> assumedGroups(Check... checks) {
        return Arrays.stream(checks).filter(Check::assumedCurrentState)
                .map(Check::group).distinct().toList();
    }

    // 그룹별 확인 정보가 하나라도 있으면 비어 있는 다른 그룹에 전체 확인일을 재사용하지 않는다.
    LocalDate legacyConfirmationDate() {
        if (dates.householdConfirmedOn() != null || dates.housingConfirmedOn() != null
                || dates.incomeAssetConfirmedOn() != null || dates.subscriptionConfirmedOn() != null
                || dates.incomeReferenceYear() != null || dates.assetReferenceYear() != null) {
            return null;
        }
        return dates.factAsOfDate();
    }

    LocalDate effectiveConfirmationDate(LocalDate confirmedOn) {
        return confirmedOn != null ? confirmedOn : legacyConfirmationDate();
    }

    boolean assumesCurrentState(AssumedGroup group) {
        var confirmedOn = switch (group) {
            case HOUSEHOLD -> dates.householdConfirmedOn();
            case HOUSING -> dates.housingConfirmedOn();
            case SUBSCRIPTION -> dates.subscriptionConfirmedOn();
        };
        return snapshot(group, true, confirmedOn).assumedCurrentState();
    }

    private Check snapshot(AssumedGroup group, Boolean met, LocalDate confirmedOn) {
        LocalDate effective = effectiveConfirmationDate(confirmedOn);
        if (met == null || effective == null) {
            return new Check(group, "UNKNOWN", false, "NOT_ANSWERED");
        }
        return new Check(group, met ? "MET" : "NOT_MET", !date.equals(effective), null);
    }

    Check residence(Boolean met) {
        return snapshot(SUBSCRIPTION, met, dates.subscriptionConfirmedOn());
    }

    Check householder(Boolean isHouseholder) {
        return snapshot(HOUSEHOLD, isHouseholder, dates.householdConfirmedOn());
    }

    Check householdComplete(Boolean complete) {
        return snapshot(HOUSEHOLD, Boolean.TRUE.equals(complete) ? true : null, dates.householdConfirmedOn());
    }

    Check householdHistory(boolean clear) {
        var history = snapshot(HOUSING, clear, dates.housingConfirmedOn());
        if ("MET".equals(history.status())) {
            var members = householdComplete(true);
            if (!"MET".equals(members.status()) || members.assumedCurrentState()) {
                return members;
            }
        }
        return history;
    }

    Check accountAvailable(Subscription account) {
        if (account == null || !Boolean.TRUE.equals(account.accountHasAccount())) {
            return depositDecision(account, null);
        }
        if (account.accountOpenedOn() != null && account.accountOpenedOn().isAfter(date)
                || account.accountQualifyingJoinedOn() != null && account.accountQualifyingJoinedOn().isAfter(date)) {
            return new Check(SUBSCRIPTION, "NOT_MET", false, null);
        }
        if (Boolean.TRUE.equals(account.accountWasUsedForWinning())) {
            return new Check(SUBSCRIPTION, "UNKNOWN", false, "RULE_NOT_VERIFIED");
        }
        if (account.accountOpenedOn() == null && account.accountQualifyingJoinedOn() == null) {
            return new Check(SUBSCRIPTION, "UNKNOWN", false, "NOT_ANSWERED");
        }
        return snapshot(SUBSCRIPTION, account.accountWasUsedForWinning() == null ? null : true,
                dates.subscriptionConfirmedOn());
    }

    Check deposit(Subscription account, long requiredWon) {
        Long amount = account == null ? null : account.accountDepositWon();
        return depositDecision(account, amount == null ? null : amount >= requiredWon);
    }

    Check depositDecision(Subscription account, Boolean sufficient) {
        if (account == null) {
            return new Check(SUBSCRIPTION, "UNKNOWN", false, "NOT_ANSWERED");
        }
        if (!Boolean.TRUE.equals(account.accountHasAccount())) {
            return snapshot(SUBSCRIPTION, account.accountHasAccount(), dates.subscriptionConfirmedOn());
        }
        if (account.accountOpenedOn() != null && account.accountOpenedOn().isAfter(date)) {
            return new Check(SUBSCRIPTION, "NOT_MET", false, null);
        }
        return snapshot(SUBSCRIPTION, sufficient, dates.subscriptionConfirmedOn());
    }

    /** 한 소유자의 처분 반영 후 남은 주택을 검사한다. 무주택 결론으로 총 보유 수를 추론하지 않는다. */
    Check homeless(Boolean ownsHome, Boolean previouslyOwned, LocalDate disposedOn, List<HeldHome> remaining) {
        if (!remaining.isEmpty() && Boolean.FALSE.equals(ownsHome)) {
            return new Check(HOUSING, "UNKNOWN", false, "NOT_ANSWERED");
        }
        boolean unresolved = false;
        boolean assumed = false;
        for (HeldHome home : remaining) {
            if (home.acquiredOn() != null && home.acquiredOn().isAfter(date)) {
                continue;
            }
            if (home.exemption() == Exemption.DOES_NOT_APPLY) {
                if (home.acquiredOn() != null) {
                    return new Check(HOUSING, "NOT_MET", false, null);
                }
                assumed = true;
            } else if (home.exemption() != Exemption.APPLIES) {
                unresolved = true;
            }
        }
        // 처분 주택의 취득일은 남지 않는다. 다른 집의 확정 미충족만 이 보류보다 우선한다.
        if (disposedOn != null && !disposedOn.isBefore(date)) {
            return new Check(HOUSING, "UNKNOWN", false, "CHANGED_AFTER_REFERENCE_DATE");
        }
        if (unresolved) {
            return new Check(HOUSING, "UNKNOWN", false, "RULE_NOT_VERIFIED");
        }
        if (remaining.isEmpty() && !Boolean.FALSE.equals(ownsHome)) {
            return new Check(HOUSING, "UNKNOWN", false, "NOT_ANSWERED");
        }
        if (assumed) {
            return snapshot(HOUSING, false, dates.housingConfirmedOn());
        }
        if (disposedOn != null || Boolean.FALSE.equals(previouslyOwned)) {
            return new Check(HOUSING, "MET", false, null);
        }
        return snapshot(HOUSING, true, dates.housingConfirmedOn());
    }

    /** 등본 등재가 필요한 관계의 부양가족·무주택 검사에 공통으로 사용할 목록이다. */
    List<HouseholdMember> registeredMembers(List<HouseholdMember> members) {
        return members.stream().filter(member -> {
            LocalDate joined = member.facts().joinedHouseholdOn();
            return joined == null || !joined.isAfter(date);
        }).toList();
    }

    Optional<SpouseFacts> spouseAtNotice(SpouseFacts spouse) {
        return Optional.ofNullable(spouse).filter(s -> "MET".equals(marriage(s.marriedOn()).status()));
    }

    /** 제41조 민영 신혼부부. 다른 공급의 배우자 포함 여부에는 7년 제한을 적용하지 않는다. */
    Check newlywed(MaritalStatus status, LocalDate marriedOn) {
        if (status == null) {
            return marriage(null);
        }
        if (status != MaritalStatus.MARRIED) {
            if (marriedOn != null && !marriedOn.isAfter(date)) {
                return new Check(HOUSEHOLD, "UNKNOWN", false, "RULE_NOT_VERIFIED");
            }
            return snapshot(HOUSEHOLD, false, dates.householdConfirmedOn());
        }
        if (marriedOn == null) {
            return marriage(null);
        }
        var atNotice = marriage(marriedOn);
        if (!"MET".equals(atNotice.status())) {
            return atNotice;
        }
        return new Check(HOUSEHOLD, marriedOn.plusYears(7).isBefore(date) ? "NOT_MET" : "MET", false, null);
    }

    Check marriage(LocalDate marriedOn) {
        if (marriedOn == null) {
            return new Check(HOUSEHOLD, "UNKNOWN", false, "NOT_ANSWERED");
        }
        return new Check(HOUSEHOLD, marriedOn.isAfter(date) ? "NOT_MET" : "MET", false, null);
    }

    static EligibilityResult applyFutureLimit(EligibilityResult result, LocalDate today) {
        if (result.referenceDate() == null || !result.referenceDate().isAfter(today)) {
            return result;
        }
        List<DeferralCause> causes = new ArrayList<>();
        if (result.deferralCauses() != null) {
            causes.addAll(result.deferralCauses());
        }
        if (!causes.contains(DeferralCause.FUTURE_REFERENCE_DATE)) {
            causes.add(DeferralCause.FUTURE_REFERENCE_DATE);
        }
        return new EligibilityResult(result.announcementId(), result.supplyId(), result.housingModelId(),
                List.of(), result.referenceDate(), result.officialUrl(), "NEEDS_REVIEW",
                "NEEDS_REVIEW".equals(result.status()) ? result.reason() : "FUTURE_REFERENCE_DATE",
                result.checks(), result.announcementRevision(), result.lawRuleSetKey(), result.noticeRuleSetKey(),
                result.rankGroup(), result.priorityGroup(), result.score(), EvaluationBasis.PROJECTED_FUTURE,
                List.copyOf(causes), result.assumedCurrentStateGroups(), result.applicant());
    }
}
