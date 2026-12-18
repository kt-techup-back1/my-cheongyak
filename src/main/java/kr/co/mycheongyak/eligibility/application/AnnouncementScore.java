package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ImprovementHint;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultAssumedCurrentStateGroupItem;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultScoreCompleteness;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResultStatus;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/** 06-1 §4. 민영 84점표의 적용 근거와 점수 항목의 산정 완료도를 구분한다. */
final class AnnouncementScore {
    private AnnouncementScore() {
    }

    static ScoreResult calculate(EligibilitySource source, ProfileAnswersSnapshot profile, EligibilityResult eligibility,
                                 String rank, Long depositMinimum) {
        var url = eligibility.officialUrl() == null ? null : URI.create(eligibility.officialUrl());
        if (!"ACTIVE".equals(source.sourceStatus()) || source.noticeDate() == null) {
            return empty(eligibility, url, null);
        }
        String reason = notApplicableReason(source);
        if (reason != null) {
            return empty(eligibility, url, reason);
        }
        boolean elder = FamilySupply.from(source.supplyType()) == FamilySupply.ELDERLY_PARENT_SUPPORT;
        if (source.housingType() != HousingType.PRIVATE_APT || !"PRIVATE".equals(source.housingClassification())
                || source.recruitment() == null || source.recruitment().type() != EligibilitySource.RecruitmentType.MAIN
                || !("GENERAL".equals(source.supplyType()) || elder)) {
            return empty(eligibility, url, null);
        }

        var points = ProfileScoreCalculator.calculate(profile, source.noticeDate(), elder);
        boolean verified = eligibility.noticeRuleSetKey() != null && url != null
                && eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.CONFIRMED
                && !"NOT_MET".equals(eligibility.status()) && (elder || "FIRST".equals(rank));
        var status = verified ? points.status() : ScoreResultStatus.NEEDS_REVIEW;
        return new ScoreResult(status, null, rank, points.totalPoints(),
                assumptions(points, eligibility), points.scoreCompleteness(), points.partialConfirmedPoints(),
                points.missingItemCodes(), hints(points, eligibility, url, profile, depositMinimum),
                points.items(), eligibility.noticeRuleSetKey(), source.noticeDate(), url);
    }

    private static String notApplicableReason(EligibilitySource source) {
        if ("NATIONAL".equals(source.housingClassification()) || source.housingType() == HousingType.PUBLIC_SALE) {
            return "국민주택에는 민영주택 84점 가점표를 적용하지 않습니다.";
        }
        return switch (source.housingType()) {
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

    private static ScoreResult empty(EligibilityResult eligibility, URI url, String reason) {
        var status = reason == null ? ScoreResultStatus.NEEDS_REVIEW : ScoreResultStatus.NOT_APPLICABLE;
        return new ScoreResult(status, reason, eligibility.rankGroup(), null, List.of(),
                ScoreResultScoreCompleteness.UNKNOWN, null, List.of(), List.of(), List.of(),
                eligibility.noticeRuleSetKey(), eligibility.referenceDate(), url);
    }

    private static List<ScoreResultAssumedCurrentStateGroupItem> assumptions(ProfileScore points,
                                                                             EligibilityResult eligibility) {
        var missing = points.missingItemCodes();
        return eligibility.assumedCurrentStateGroups().stream().filter(group -> switch (group) {
            case HOUSEHOLD -> !missing.contains("POINT-DEP") || !missing.contains("POINT-HOME");
            case HOUSING -> !missing.contains("POINT-HOME");
            case SUBSCRIPTION -> !missing.contains("POINT-ACCOUNT");
        }).map(group -> ScoreResultAssumedCurrentStateGroupItem.valueOf(group.name())).toList();
    }

    private static List<ImprovementHint> hints(ProfileScore points, EligibilityResult eligibility, URI url,
                                                ProfileAnswersSnapshot profile, Long depositMinimum) {
        var hints = new ArrayList<ImprovementHint>();
        for (String code : points.missingItemCodes()) {
            String summary = switch (code) {
                case "POINT-HOME" -> "공고일 기준 세대의 주택 소유 이력과 최근 처분일을 확인하세요.";
                case "POINT-DEP" -> "공고일 기준 세대원 목록과 등본 등재일, 부양 요건을 확인하세요.";
                case "POINT-ACCOUNT" -> "청약통장 순위확인서에서 본인과 해당 배우자의 가입 인정일을 확인하세요.";
                default -> throw new IllegalArgumentException(code);
            };
            hints.add(new ImprovementHint(code, null, null, null, summary, url));
        }
        if (eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.PROJECTED_FUTURE) {
            hints.add(new ImprovementHint("FUTURE_REFERENCE_DATE", null, null, null,
                    "미래 공고일 기준 예상 점수입니다. 공고일에 자격과 가점을 다시 확인하세요.", url));
        }
        if (eligibility.noticeRuleSetKey() == null) {
            hints.add(new ImprovementHint("RULE_NOT_VERIFIED", null, null, null,
                    "공고 원문의 공급별 가점제 적용 여부를 확인하세요.", url));
        }
        if (depositMinimum != null && profile != null && profile.subscription() != null) {
            Long amount = profile.subscription().accountDepositWon();
            if (amount != null && amount < depositMinimum) {
                hints.add(new ImprovementHint("SUBSCRIPTION_ACCOUNT_AMOUNT", amount.toString(), depositMinimum.toString(),
                        null, "공고일 기준 예치금이 " + (depositMinimum - amount) + "원 부족합니다.", url));
            }
        }
        return List.copyOf(hints);
    }
}
