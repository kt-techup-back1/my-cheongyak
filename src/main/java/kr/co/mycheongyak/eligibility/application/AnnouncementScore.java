package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ImprovementHint;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog.DependentRules;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SupplyCategory;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner;

import java.net.URI;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** 06-1 §4. 민영 84점표의 적용 근거와 점수 항목의 산정 완료도를 구분한다. */
final class AnnouncementScore {
    record Requirements(Long depositMinimum, LocalDate accountPeriodMetOn, LocalDate residenceMetOn,
                        boolean regulatedArea, DependentRules dependentRules, boolean commonGeneral) {
        Requirements(Long depositMinimum, LocalDate accountPeriodMetOn, LocalDate residenceMetOn,
                     boolean regulatedArea, DependentRules dependentRules) {
            this(depositMinimum, accountPeriodMetOn, residenceMetOn, regulatedArea, dependentRules, false);
        }
    }

    private AnnouncementScore() {
    }

    static ScoreResult calculate(EligibilitySource source, ProfileAnswersSnapshot profile, EligibilityResult eligibility,
                                 String rank, Requirements requirements) {
        var url = eligibility.officialUrl() == null ? null : URI.create(eligibility.officialUrl());
        if (!"ACTIVE".equals(source.sourceStatus())) {
            return empty(eligibility, url, rank, null);
        }
        // 주택·공급 유형만으로 확정되는 미적용 사유는 공고일이 없어도 안내한다.
        String reason = notApplicableReason(source);
        if (reason != null) {
            return empty(eligibility, url, rank, reason);
        }
        if (source.noticeDate() == null) {
            return missingEvidence(profile, source, rank, url, requirements.dependentRules());
        }
        if ("GENERAL".equals(source.supplyType()) && profile != null
                && (eligibility.noticeRuleSetKey() != null || requirements.commonGeneral())
                && eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.CONFIRMED) {
            String exclusion = generalExclusion(profile, eligibility, requirements.regulatedArea());
            if (exclusion != null) {
                return empty(eligibility, url, rank, exclusion);
            }
        }
        boolean elder = FamilySupply.from(source.supplyType()) == FamilySupply.ELDERLY_PARENT_SUPPORT;
        if (source.housingType() != HousingType.PRIVATE_APT || !("GENERAL".equals(source.supplyType()) || elder)) {
            return empty(eligibility, url, rank, null);
        }
        if ("UNKNOWN".equals(source.housingClassification()) || source.recruitment() == null
                || source.recruitment().type() == EligibilitySource.RecruitmentType.UNKNOWN) {
            return missingEvidence(profile, source, rank, url, requirements.dependentRules());
        }
        if (!"PRIVATE".equals(source.housingClassification())
                || source.recruitment().type() != EligibilitySource.RecruitmentType.MAIN) {
            return empty(eligibility, url, rank, null);
        }

        var points = ProfileScoreCalculator.calculate(profile, source.noticeDate(), elder,
                requirements.dependentRules());
        boolean verified = eligibility.noticeRuleSetKey() != null && url != null
                && eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.CONFIRMED
                && !"NOT_MET".equals(eligibility.status()) && (elder || "FIRST".equals(rank));
        var status = verified ? points.status() : ScoreResultStatus.NEEDS_REVIEW;
        return new ScoreResult(status, null, rank, points.totalPoints(),
                assumptions(points, eligibility), points.scoreCompleteness(), points.partialConfirmedPoints(),
                points.missingItemCodes(), hints(points.missingItemCodes(), eligibility, url, profile, requirements),
                points.items(), eligibility.noticeRuleSetKey(), source.noticeDate(), url);
    }

    private static String notApplicableReason(EligibilitySource source) {
        if (source.recruitment() != null && source.recruitment().type() == EligibilitySource.RecruitmentType.REMAINING) {
            return "잔여세대 모집에는 민영주택 84점 가점표를 적용하지 않습니다.";
        }
        if ("NATIONAL".equals(source.housingClassification()) || source.housingType() == HousingType.PUBLIC_SALE) {
            return "국민주택에는 민영주택 84점 가점표를 적용하지 않습니다.";
        }
        return switch (source.housingType()) {
            case OFFICETEL_URBAN -> "오피스텔·도시형 생활주택에는 민영주택 84점 가점표를 적용하지 않습니다.";
            case HAPPY_RENTAL, NATIONAL_RENTAL, PURCHASE_RENTAL, JEONSE_RENTAL ->
                    "임대주택은 별도의 선정 기준을 적용합니다.";
            case PRIVATE_APT -> switch (source.supplyType()) {
                case null -> null;
                case "MULTI_CHILD" -> "다자녀 특별공급은 별도의 배점표를 사용합니다.";
                case "FIRST_TIME_BUYER", "NEWLYWED", "NEWBORN", "INSTITUTION_RECOMMENDATION", "RELOCATED_INSTITUTION" ->
                        "해당 특별공급에는 민영주택 84점 가점표를 적용하지 않습니다.";
                default -> null;
            };
            default -> null;
        };
    }

    // 06-2 §7 제28조제6항. 비규제 공고비율의 예외는 1주택에만 적용하고 최근 가점제 당첨은 별도로 확인한다.
    private static String generalExclusion(ProfileAnswersSnapshot profile, EligibilityResult eligibility,
                                           boolean regulatedArea) {
        var checks = eligibility.checks();
        boolean ownsHome = checks.stream().anyMatch(c -> "HOUSEHOLD_HOMELESS".equals(c.conditionCode())
                && "NOT_MET".equals(c.status()));
        if (regulatedArea && ownsHome && checks.stream().anyMatch(c -> "HOUSEHOLD_UNDER_TWO_HOMES".equals(c.conditionCode())
                && "MET".equals(c.status()))) {
            return "1주택 보유 세대는 이 공고의 일반공급 가점제 대상에서 제외됩니다.";
        }
        var date = eligibility.referenceDate();
        var dates = profile.confirmationDates();
        var policy = new ReferenceDatePolicy(date, dates == null
                ? new ProfileAnswersSnapshot.ConfirmationDates(null, null, null, null, null, null, null) : dates);
        var keys = new HouseholdHomePolicy(policy, new Article53(date, Article53.Purpose.GENERAL, null))
                .winningMemberKeys(profile);
        boolean pointWin = profile.winnings().stream()
                .filter(w -> w.facts() != null && w.facts().supplyCategory() == SupplyCategory.GENERAL_POINT)
                .filter(w -> w.facts().wonOn() != null && w.facts().wonOn().isAfter(date.minusYears(2))
                        && !w.facts().wonOn().isAfter(date))
                .anyMatch(w -> w.role() == WinningOwner.APPLICANT
                        || w.role() == WinningOwner.SPOUSE && ApplicantRole.SPOUSE.sharesHousehold(profile, date)
                        || w.role() == WinningOwner.HOUSEHOLD_MEMBER && keys.isPresent() && keys.get().contains(w.memberKey()));
        return pointWin ? "공고일 기준 최근 2년 내 가점제 당첨자가 있는 세대는 일반공급 가점제 대상에서 제외됩니다." : null;
    }

    static ScoreResult unavailable(EligibilitySource source, EligibilityResult eligibility) {
        var url = eligibility.officialUrl() == null ? null : URI.create(eligibility.officialUrl());
        var reason = "ACTIVE".equals(source.sourceStatus()) ? notApplicableReason(source) : null;
        return empty(eligibility, url, "UNKNOWN", reason);
    }

    private static ScoreResult empty(EligibilityResult eligibility, URI url, String rank, String reason) {
        var status = reason == null ? ScoreResultStatus.NEEDS_REVIEW : ScoreResultStatus.NOT_APPLICABLE;
        return new ScoreResult(status, reason, rank, null, List.of(),
                ScoreResultScoreCompleteness.UNKNOWN, null, List.of(), List.of(), List.of(),
                eligibility.noticeRuleSetKey(), eligibility.referenceDate(), url);
    }

    private static List<ScoreResultAssumedCurrentStateGroupItem> assumptions(ProfileScore points,
                                                                             EligibilityResult eligibility) {
        return ProfileScoreCalculator.scoreGroups(eligibility.assumedCurrentStateGroups(), points.missingItemCodes());
    }

    // 가점표 적용 여부나 기준일이 불명확하면 점수 계산 없이 확인 가능한 입력 누락만 안내한다.
    private static ScoreResult missingEvidence(ProfileAnswersSnapshot profile, EligibilitySource source,
                                               String rank, URI url, DependentRules dependentRules) {
        boolean elder = FamilySupply.from(source.supplyType()) == FamilySupply.ELDERLY_PARENT_SUPPORT;
        var missing = ProfileScoreCalculator.missingInputs(profile, source.noticeDate(), elder, dependentRules);
        var hints = inputHints(missing, url);
        String summary = source.noticeDate() == null ? "모집공고일과 공식 공고 원문을 확인하세요."
                : "공식 공고 원문에서 주택 분류와 모집 유형을 확인하세요.";
        hints.add(new ImprovementHint("MISSING_NOTICE_EVIDENCE", null, null, null, summary, url));
        if (source.noticeDate() != null && dependentRules == null) {
            hints.add(unregisteredLawHint(url));
        }
        return new ScoreResult(ScoreResultStatus.NEEDS_REVIEW, null, rank, null, List.of(),
                ScoreResultScoreCompleteness.UNKNOWN, null, missing, List.copyOf(hints), List.of(),
                null, source.noticeDate(), url);
    }

    private static ImprovementHint unregisteredLawHint(URI url) {
        return new ImprovementHint("RULE_NOT_VERIFIED", null, null, null,
                "모집공고일에 적용할 가점 규칙이 등록되지 않았습니다. 공고 원문에서 부양가족 인정 기준을 확인하세요.", url);
    }

    private static List<ImprovementHint> inputHints(List<String> missing, URI url) {
        var hints = new ArrayList<ImprovementHint>();
        for (String code : missing) {
            String summary = switch (code) {
                case "POINT-HOME" -> "공고일 기준 세대의 주택 소유 이력과 최근 처분일을 확인하세요.";
                case "POINT-DEP" -> "공고일 기준 세대원 목록과 등본 등재일, 부양 요건을 확인하세요.";
                case "POINT-ACCOUNT" -> "청약통장 순위확인서에서 본인과 해당 배우자의 가입 인정일을 확인하세요.";
                default -> throw new IllegalArgumentException(code);
            };
            hints.add(new ImprovementHint(code, null, null, null, summary, url));
        }
        return hints;
    }

    private static List<ImprovementHint> hints(List<String> missing, EligibilityResult eligibility, URI url,
                                                ProfileAnswersSnapshot profile, Requirements requirements) {
        var hints = inputHints(missing, url);
        if (eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.PROJECTED_FUTURE) {
            hints.add(new ImprovementHint("FUTURE_REFERENCE_DATE", null, null, null,
                    "미래 공고일 기준 예상 점수입니다. 공고일에 자격과 가점을 다시 확인하세요.", url));
        }
        if (url == null) {
            hints.add(new ImprovementHint("MISSING_NOTICE_EVIDENCE", null, null, null,
                    "모집공고일과 공식 공고 원문을 확인하세요.", url));
        }
        if (requirements.dependentRules() == null) {
            hints.add(unregisteredLawHint(url));
        } else if (url != null && eligibility.noticeRuleSetKey() == null) {
            hints.add(new ImprovementHint("RULE_NOT_VERIFIED", null, null, null,
                    "공고 원문의 공급별 가점제 적용 여부를 확인하세요.", url));
        }
        eligibility.checks().stream()
                .filter(check -> "REWINNING_RESTRICTION".equals(check.conditionCode())
                        && "NOT_MET".equals(check.status()) && !Boolean.TRUE.equals(check.assumedCurrentState()))
                .findFirst()
                .ifPresent(check -> hints.add(new ImprovementHint(check.conditionCode(), null, null, null,
                        check.reason(), url)));
        Long depositMinimum = requirements.depositMinimum();
        if (depositMinimum != null && profile != null && profile.subscription() != null) {
            Long amount = profile.subscription().accountDepositWon();
            if (amount != null && amount < depositMinimum) {
                hints.add(new ImprovementHint("SUBSCRIPTION_ACCOUNT_AMOUNT", amount.toString(), depositMinimum.toString(),
                        null, "공고일 기준 예치금이 " + (depositMinimum - amount) + "원 부족합니다.", url));
            }
        }
        LocalDate periodMetOn = requirements.accountPeriodMetOn();
        if (periodMetOn != null && periodMetOn.isAfter(eligibility.referenceDate())) {
            long days = ChronoUnit.DAYS.between(eligibility.referenceDate(), periodMetOn);
            hints.add(new ImprovementHint("SUBSCRIPTION_ACCOUNT_PERIOD", null, null, periodMetOn,
                    "공고일 기준 청약통장 가입기간이 " + days + "일 부족합니다.", url));
        }
        LocalDate residenceMetOn = requirements.residenceMetOn();
        if (residenceMetOn != null && residenceMetOn.isAfter(eligibility.referenceDate())) {
            long days = ChronoUnit.DAYS.between(eligibility.referenceDate(), residenceMetOn);
            hints.add(new ImprovementHint("REGIONAL_RESIDENCE_PRIORITY", null, null, residenceMetOn,
                    "공고일 기준 해당지역 우선공급에 필요한 계속 거주기간이 " + days + "일 부족합니다.", url));
        }
        return List.copyOf(hints);
    }
}
