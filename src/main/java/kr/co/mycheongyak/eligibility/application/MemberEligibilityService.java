package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.eligibility.application.EligibilitySummary.Outcome;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 인증된 회원의 동일 프로필에서 신청 명의에 맞는 개인 조건과 법적 세대 조건을 평가한다. */
@Service
public class MemberEligibilityService {
    private final AnnouncementQueryService announcements;
    private final ProfileAnswerReader profiles;
    private final RuleSetCatalog rules;
    private final EligibilityEvaluator evaluator;
    private final Clock clock;

    public MemberEligibilityService(AnnouncementQueryService announcements, ProfileAnswerReader profiles,
                                    RuleSetCatalog rules, EligibilityEvaluator evaluator, Clock clock) {
        this.announcements = announcements;
        this.profiles = profiles;
        this.rules = rules;
        this.evaluator = evaluator;
        this.clock = clock;
    }

    public EligibilityResult analyzeSupply(AnalysisIdentity.Member member, long announcementId, long supplyId,
                                           Long housingModelId) {
        return analyzeSupply(member, announcementId, supplyId, housingModelId, ApplicantRole.SELF);
    }

    public EligibilityResult analyzeSupply(AnalysisIdentity.Member member, long announcementId, long supplyId,
                                           Long housingModelId, ApplicantRole role) {
        var source = announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);
        var profile = profiles.findMemberAnswers(member.memberId()).orElse(null);
        return evaluate(source, profile, role, today());
    }

    /** 동일한 공고 버전·프로필·한국 날짜로 두 명의의 조건을 각각 계산한다. */
    public Map<ApplicantRole, EligibilityResult> analyzeByApplicant(AnalysisIdentity.Member member, long announcementId,
                                                                   long supplyId, Long housingModelId) {
        var source = announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);
        var profile = profiles.findMemberAnswers(member.memberId()).orElse(null);
        var today = today();
        return Map.of(ApplicantRole.SELF, evaluate(source, profile, ApplicantRole.SELF, today),
                ApplicantRole.SPOUSE, evaluate(source, profile, ApplicantRole.SPOUSE, today));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
    }

    private EligibilityResult evaluate(EligibilitySource source, ProfileAnswersSnapshot profile,
                                       ApplicantRole role, LocalDate today) {
        // TODO(박상민, #192): #183 공개 답변을 명의별로 매핑한다. 연결 후에는 미응답도 Answers에 담는다.
        return evaluate(source, profile, role, today, Optional.empty());
    }

    EligibilityResult evaluate(EligibilitySource source, ProfileAnswersSnapshot profile, ApplicantRole role,
                               LocalDate today, Optional<DisqualifiedWinPolicy.Answers> cancellations) {
        var selection = new RuleSetCatalog.Selection(null, null);
        var checks = new ArrayList<ConditionCheck>();
        var dated = new ArrayList<ReferenceDatePolicy.Check>();
        var family = FamilySupply.from(source.supplyType());
        String priority = "UNKNOWN";
        String officialUrl = source.officialUrl();
        if (officialUrl != null && officialUrl.isBlank()) {
            officialUrl = null;
        }
        String rank = "UNKNOWN";
        String reason;
        // 06-1 §7 SP-ORG는 기관 선정·이전 대상 확인을 자동화하지 않고 공고 원문으로 안내한다.
        boolean guidanceOnly = "INSTITUTION_RECOMMENDATION".equals(source.supplyType())
                || "RELOCATED_INSTITUTION".equals(source.supplyType());
        if ("CANCELED_CONFIRMED".equals(source.sourceStatus())) {
            reason = "NOTICE_CANCELED";
        } else if (guidanceOnly || source.housingType() != HousingType.PRIVATE_APT || source.recruitment() == null
                || source.recruitment().type() != EligibilitySource.RecruitmentType.MAIN
                || (family == null && !"GENERAL".equals(source.supplyType())) || !"PRIVATE".equals(source.housingClassification())) {
            reason = "UNSUPPORTED_SUPPLY";
        } else if (!"ACTIVE".equals(source.sourceStatus()) || source.noticeDate() == null
                || officialUrl == null) {
            reason = "MISSING_NOTICE_EVIDENCE";
        } else {
            selection = rules.selectMember(source);
            if (profile == null) {
                reason = selection.noticeRuleSetKey() == null ? "RULE_NOT_VERIFIED" : "MORE_INPUT_REQUIRED";
            } else {
                var personal = role.personal(profile);
                var evaluation = evaluator.evaluateMember(source, personal, selection);
                priority = evaluation.priorityGroup();
                checks.addAll(evaluation.checks());
                reason = evaluation.reason();
                if (selection.noticeRuleSetKey() != null) {
                    applyDates(source, profile, checks, dated, rules.officialPriceBaseYear(source, selection),
                            family, role, personal, cancellations);
                    if (SpecialIncomePolicy.appliesTo(family)) {
                        var income = new SpecialIncomePolicy(rules.incomeRules(source, selection));
                        checks.add(income.evaluate(family, profile, source.noticeDate(), source.officialUrl()));
                    }
                    if (family == null && !source.noticeDate().isAfter(today)) {
                        rank = new GeneralRankPolicy(source.noticeDate()).rank(checks);
                    }
                }
                if (selection.noticeRuleSetKey() == null && !"MISSING_NOTICE_EVIDENCE".equals(reason)) {
                    reason = "RULE_NOT_VERIFIED";
                }
            }
        }
        var decision = MemberEligibilityDecision.decide(family, checks, reason, profile == null,
                source.noticeDate() != null && source.noticeDate().isAfter(today));
        if (guidanceOnly && officialUrl == null && "UNSUPPORTED_SUPPLY".equals(reason)) {
            decision = decision.withMissingNoticeEvidence();
        }
        var result = new EligibilityResult(Long.toString(source.announcementId()), Long.toString(source.supplyId()),
                source.model() == null ? null : Long.toString(source.model().id()),
                receiptRoutes(source, rank, priority, decision), source.noticeDate(),
                officialUrl, decision.status(),
                decision.reason(), List.copyOf(checks), source.revision(),
                selection.lawRuleSetKey(), selection.noticeRuleSetKey(), rank, priority, null,
                source.noticeDate() == null ? null : EligibilityResult.EvaluationBasis.CONFIRMED, decision.causes(),
                ReferenceDatePolicy.assumedGroups(dated.toArray(ReferenceDatePolicy.Check[]::new)), role);
        return ReferenceDatePolicy.applyFutureLimit(result, today);
    }

    // 공급별로 조회된 일정만 사용한다. 후보는 신청 자격 확정과 별개이며 미래 공고에는 순위를 부여하지 않는다.
    static List<String> receiptRoutes(EligibilitySource source, String rank, String priority,
                                      MemberEligibilityDecision decision) {
        var model = source.model();
        if (!"GENERAL".equals(source.supplyType()) || model == null || !"CONFIRMED".equals(model.quantityStatus())
                || model.householdCount() == null || model.householdCount() <= 0
                || !("MET".equals(decision.status()) || "PARTIAL_RULES".equals(decision.reason()))) {
            return List.of();
        }
        String type = switch (rank) {
            case "FIRST" -> "PRIORITY_1_RECEIPT";
            case "SECOND" -> "PRIORITY_2_RECEIPT";
            default -> null;
        };
        if (type == null) {
            return List.of();
        }
        var ranked = source.schedules().stream().filter(s -> type.equals(s.type())).toList();
        // 별도 경기지역 일정이 있으면 기타 수도권 그룹만으로 두 지역을 구분할 수 없다.
        if ("METROPOLITAN_OTHER".equals(priority) && ranked.stream().anyMatch(s -> "PROVINCE".equals(s.area()))) {
            return List.of();
        }
        var matches = ranked.stream().filter(s -> s.area() == null
                || "LOCAL".equals(priority) && "LOCAL".equals(s.area())
                || "METROPOLITAN_OTHER".equals(priority) && "OTHER_AREA".equals(s.area())).toList();
        if (matches.size() != 1 || matches.getFirst().area() == null && ranked.size() != 1) {
            return List.of();
        }
        var slot = matches.getFirst();
        if (slot.id() <= 0 || source.noticeDate() == null || slot.startsOn() == null || slot.endsOn() == null
                || slot.startsOn().isBefore(source.noticeDate()) || slot.endsOn().isBefore(slot.startsOn())) {
            return List.of();
        }
        return List.of(Long.toString(slot.id()));
    }

    private static void applyDates(EligibilitySource source, ProfileAnswersSnapshot profile,
                                   List<ConditionCheck> checks, List<ReferenceDatePolicy.Check> dated,
                                   Integer priceYear, FamilySupply family, ApplicantRole role,
                                   ApplicantRole.Personal personal,
                                   Optional<DisqualifiedWinPolicy.Answers> cancellations) {
        var dates = profile.confirmationDates();
        var policy = new ReferenceDatePolicy(source.noticeDate(), dates == null
                ? new ProfileAnswersSnapshot.ConfirmationDates(null, null, null, null, null, null, null) : dates);
        var applicant = profile.applicant();
        String scope = family == null ? "RANK" : "APPLICATION";
        if (family == null || family.requiresHead()) {
            var head = policy.householder(personal.householder());
            dated.add(head);
            checks.add(condition("HOUSEHOLDER", "세대주", scope, head, source.officialUrl()));
        }

        var purpose = family == FamilySupply.ELDERLY_PARENT_SUPPORT
                ? Article53.Purpose.ELDER_SUPPORT : Article53.Purpose.GENERAL;
        var article = new Article53(source.noticeDate(), purpose, priceYear);
        var homes = new HouseholdHomePolicy(policy, article);
        var household = homes.evaluate(profile, role);
        dated.add(household);
        if (applicant != null && Boolean.TRUE.equals(applicant.householdMembersComplete())
                && !"UNKNOWN".equals(household.status())) {
            dated.add(policy.householdComplete(true));
        }
        checks.add(condition("HOUSEHOLD_HOMELESS", "세대 무주택", scope, household, source.officialUrl()));
        var available = policy.accountAvailable(personal.subscription());
        dated.add(available);
        checks.add(condition("SUBSCRIPTION_ACCOUNT_AVAILABLE", "공고일 청약통장 가입",
                "SUBSCRIPTION_ACCOUNT", available, source.officialUrl()));
        var restrictions = new SpecialWinningPolicy(policy, family, role, source.officialUrl());
        var memberKeys = homes.winningMemberKeys(profile);
        checks.addAll(restrictions.evaluate(profile, memberKeys, cancellations));
        if (family == null) {
            var wins = role.sharesHousehold(profile, source.noticeDate()) && memberKeys.isPresent()
                    ? new GeneralRankPolicy(source.noticeDate()).recentWins(profile, policy, memberKeys.get())
                    : policy.householdComplete(null);
            dated.add(wins);
            checks.add(condition("NO_RECENT_WIN", "세대 내 최근 5년 당첨 없음", scope, wins, source.officialUrl()));
        }
        if (family == null) {
            var count = homes.fewerThanTwo(profile, household);
            checks.add(condition("HOUSEHOLD_UNDER_TWO_HOMES", "세대 2주택 미만", scope, count, source.officialUrl()));
        }
        if (family == FamilySupply.FIRST_TIME_BUYER) {
            var history = homes.firstPurchaseHistory(profile, role);
            dated.add(history);
            checks.add(condition(family.code(), family.label(), scope, history, source.officialUrl()));
            var first = new FirstPurchasePolicy(policy);
            checks.add(first.tax(personal.paidIncomeTaxFiveYears(), source.officialUrl()));
            var area = first.singleHouseholdArea(profile, role, source.model());
            dated.add(area);
            checks.add(condition("FIRST_SINGLE_AREA", "단독세대 전용면적 60㎡ 이하", scope, area, source.officialUrl()));
        } else if (family != null) {
            var eligibility = new FamilyEligibilityPolicy(policy).evaluate(family, profile, role);
            dated.add(eligibility);
            checks.add(condition(family.code(), family.label(), scope, eligibility, source.officialUrl()));
        }
        if (family == null && Boolean.FALSE.equals(personal.ownsHome()) && profile.homes().stream().noneMatch(h -> h.role() == null || role.owns(h))) {
            var home = policy.homeless(false, personal.previouslyOwned(), personal.disposedOn(), List.of());
            dated.add(home);
            checks.add(condition("APPLICANT_HOMELESS", role == ApplicantRole.SELF ? "본인 무주택" : "배우자 무주택",
                    "SCORE", home, source.officialUrl()));
        }
        for (int i = 0; i < checks.size(); i++) {
            var check = checks.get(i);
            if ("SUBSCRIPTION_ACCOUNT_TYPE".equals(check.conditionCode()) && "NOT_MET".equals(available.status())) {
                checks.set(i, condition(check.conditionCode(), check.label(), check.scope(), available, source.officialUrl()));
            }
            if ("SUBSCRIPTION_ACCOUNT_AMOUNT".equals(check.conditionCode())
                    && ("MET".equals(check.status()) || "NOT_MET".equals(check.status()))) {
                var amount = policy.depositDecision(personal.subscription(), "MET".equals(check.status()));
                dated.add(amount);
                checks.set(i, condition(check.conditionCode(), check.label(), check.scope(), amount, source.officialUrl()));
            }
        }
    }

    private static ConditionCheck condition(String code, String label, String scope, ReferenceDatePolicy.Check check,
                                            String url) {
        boolean missing = "NOT_ANSWERED".equals(check.unknownCause());
        String message = switch (check.status()) {
            case "MET" -> "조건을 충족합니다.";
            case "NOT_MET" -> "조건을 충족하지 않습니다.";
            default -> missing ? "판정에 필요한 답변이 없습니다." : "공고일 당시 상태를 확인할 수 없습니다.";
        };
        if ("RULE_NOT_VERIFIED".equals(check.unknownCause())) {
            message = switch (code) {
                case "SUBSCRIPTION_ACCOUNT_AVAILABLE" -> "청약홈에서 기존 당첨에 사용한 청약통장의 재사용 가능 여부를 확인하세요.";
                case "HOUSEHOLD_HOMELESS", "HOUSEHOLD_UNDER_TWO_HOMES", "APPLICANT_HOMELESS" ->
                        "공고일 세대 구성과 주택공급규칙 제53조 예외 적용 여부를 확인하세요.";
                case "FIRST_SINGLE_AREA" -> "공고일 등본상 단독세대 여부와 주택형을 확인하세요.";
                case "SP-MARRY" -> "공고일 당시 혼인 상태와 혼인신고일을 확인하세요.";
                case "SP-ELDER" -> "신청 명의자와 직계존속의 가족관계, 등본 및 실제 동거 기간을 확인하세요.";
                case "SP-MULTI", "SP-NEW" -> "신청 명의자와 자녀의 가족관계를 확인하세요.";
                default -> "모집공고일 기준으로 해당 조건의 적용 근거를 확인하세요.";
            };
        }
        if (check.guidance() != null) {
            message = check.guidance();
        }
        if (check.needsRankCertificate()) {
            message += " 청약홈에서 공고일 기준 청약통장 순위확인서를 확인하세요.";
        }
        return new ConditionCheck(code, label, scope, missing ? "NOT_ANSWERED" : check.status(), message, url,
                missing ? null : check.unknownCause(), check.assumedCurrentState());
    }

    private ProfileAnswersSnapshot readProfile(AnalysisIdentity identity) {
        if (identity == null) {
            throw ApiException.authenticationRequired();
        }
        return switch (identity) {
            case AnalysisIdentity.Member member -> profiles.findMemberAnswers(member.memberId()).orElse(null);
            case AnalysisIdentity.Guest guest -> profiles.fromGuestAnswers(guest.answers());
            case AnalysisIdentity.Anonymous ignored -> throw ApiException.authenticationRequired();
        };
    }

    public AnalysisCounts summarize(AnalysisIdentity identity) {
        var profile = readProfile(identity);
        LocalDate today = today();
        var summary = new EligibilitySummary();
        long cursor = 0;
        int batchSize = 100;
        while (true) {
            var batch = announcements.findActiveCandidates(cursor, batchSize);
            for (var notice : batch) {
                if (!notice.receiptsClosed(today)) {
                    summary.add(notice, summarizeNotice(notice, profile, today));
                }
            }
            if (batch.size() < batchSize) {
                return summary.counts();
            }
            cursor = batch.getLast().announcementId();
        }
    }

    private Outcome summarizeNotice(CandidateNotice notice, ProfileAnswersSnapshot profile, LocalDate today) {
        var roles = profile != null && profile.spouse() != null
                ? List.of(ApplicantRole.SELF, ApplicantRole.SPOUSE) : List.of(ApplicantRole.SELF);
        var sources = notice.eligibilitySources();
        if (sources.isEmpty()) {
            return Outcome.NEEDS_REVIEW;
        }
        Outcome outcome = Outcome.NOT_MET;
        for (var source : sources) {
            if (!confirmedQuantity(source)) {
                outcome = Outcome.NEEDS_REVIEW;
                continue;
            }
            for (var role : roles) {
                outcome = outcome.include(evaluate(source, profile, role, today));
                if (outcome == Outcome.MET) {
                    return outcome;
                }
            }
        }
        return outcome;
    }

    /** 대시보드(#194)가 쓰는 기본 가점의 공개 계약입니다. 공고를 읽지 않습니다. */
    public ProfileScore profileScore(AnalysisIdentity identity) {
        LocalDate today = today();
        var profile = identity instanceof AnalysisIdentity.Member member
                ? profiles.findMemberAnswers(member.memberId()).orElse(null) : null;
        return ProfileScoreCalculator.calculate(profile, today);
    }

    public ScoreResult score(AnalysisIdentity identity, long announcementId, long supplyId) {
        var source = announcements.requireEligibilitySource(announcementId, supplyId, null);
        var profile = readProfile(identity);
        var today = today();
        var eligibility = evaluate(source, profile, ApplicantRole.SELF, today);
        if (profile != null && "GENERAL".equals(source.supplyType()) && eligibility.noticeRuleSetKey() != null
                && eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.CONFIRMED) {
            // 주택형을 받지 않는 API이므로 같은 버전의 모든 공급 주택형에서 일치하는 순위만 노출한다.
            var models = announcements.findActiveCandidatesByIds(List.of(announcementId)).stream()
                    .filter(n -> n.revision() == source.revision() && n.announcementId() == announcementId)
                    .flatMap(n -> n.eligibilitySources().stream())
                    .filter(s -> s.supplyId() == supplyId).toList();
            if (!models.isEmpty() && models.stream().allMatch(MemberEligibilityService::confirmedQuantity)) {
                var results = models.stream().map(s -> evaluate(s, profile, ApplicantRole.SELF, today)).toList();
                if (results.stream().map(EligibilityResult::rankGroup).distinct().count() == 1) {
                    var requirements = new AnnouncementScore.Requirements(commonDepositMinimum(profile, models, results),
                            accountPeriodMetOn(profile, models, results), residenceMetOn(profile, source, results));
                    return AnnouncementScore.calculate(source, profile, eligibility, results.getFirst().rankGroup(), requirements);
                }
            }
        }
        return AnnouncementScore.calculate(source, profile, eligibility, eligibility.rankGroup(),
                AnnouncementScore.Requirements.NONE);
    }

    private static boolean confirmedQuantity(EligibilitySource source) {
        var model = source.model();
        return model != null && "CONFIRMED".equals(model.quantityStatus())
                && model.householdCount() != null && model.householdCount() > 0;
    }

    private static boolean allConfirmedNotMet(List<EligibilityResult> results, String code) {
        return !results.isEmpty() && results.stream().allMatch(result -> result.checks().stream().anyMatch(
                check -> code.equals(check.conditionCode()) && "NOT_MET".equals(check.status())
                        && !Boolean.TRUE.equals(check.assumedCurrentState())));
    }

    private LocalDate residenceMetOn(ProfileAnswersSnapshot profile, EligibilitySource source,
                                    List<EligibilityResult> results) {
        var residence = profile.residence();
        if (residence == null || residence.currentSidoCode() == null
                || !residence.currentSidoCode().equals(residence.continuousSidoCode())
                || !allConfirmedNotMet(results, "REGIONAL_RESIDENCE_PRIORITY")) {
            return null;
        }
        return rules.generalResidenceMetOn(source, residence.currentSidoCode(), residence.continuousSidoSince());
    }

    private LocalDate accountPeriodMetOn(ProfileAnswersSnapshot profile, List<EligibilitySource> models,
                                        List<EligibilityResult> results) {
        if (profile.subscription() == null || !allConfirmedNotMet(results, "SUBSCRIPTION_ACCOUNT_PERIOD")) {
            return null;
        }
        var joined = profile.subscription().accountQualifyingJoinedOn();
        var dates = models.stream().map(model -> rules.generalAccountPeriodMetOn(model, joined)).distinct().toList();
        return dates.size() == 1 ? dates.getFirst() : null;
    }

    private Long commonDepositMinimum(ProfileAnswersSnapshot profile, List<EligibilitySource> models,
                                      List<EligibilityResult> results) {
        if (profile.residence() == null || !allConfirmedNotMet(results, "SUBSCRIPTION_ACCOUNT_AMOUNT")) {
            return null;
        }
        var minimums = models.stream().map(model -> rules.memberDepositMinimum(model, profile.residence().currentSidoCode()))
                .distinct().toList();
        return minimums.size() == 1 ? minimums.getFirst() : null;
    }
}
