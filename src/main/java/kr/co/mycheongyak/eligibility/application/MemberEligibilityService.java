package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.DisqualifiedWinPolicy.Answers;
import kr.co.mycheongyak.eligibility.application.DisqualifiedWinPolicy.History;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.housing.application.EligibilitySource.RemainingSupplyKind;
import kr.co.mycheongyak.housing.application.EligibilitySource.SupplyQuantity;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** 회원 프로필 또는 비회원 임시 답변 하나에서 신청 명의에 맞는 개인 조건과 법적 세대 조건을 평가한다. */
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

    public EligibilityResult analyzeSupply(AnalysisIdentity identity, long announcementId, long supplyId,
                                           Long housingModelId) {
        return analyzeSupply(identity, announcementId, supplyId, housingModelId, ApplicantRole.SELF);
    }

    public EligibilityResult analyzeSupply(AnalysisIdentity identity, long announcementId, long supplyId,
                                           Long housingModelId, ApplicantRole role) {
        Objects.requireNonNull(identity, "member");
        Objects.requireNonNull(role, "role");
        requireIdentity(identity);
        var source = announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);
        return evaluate(source, readProfile(identity), role, today(), identity instanceof AnalysisIdentity.Member);
    }

    /** 동일한 공고 버전·프로필·한국 날짜로 두 명의의 조건을 각각 계산한다. */
    public Map<ApplicantRole, EligibilityResult> analyzeByApplicant(AnalysisIdentity.Member member, long announcementId,
                                                                   long supplyId, Long housingModelId) {
        Objects.requireNonNull(member, "member");
        var source = announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);
        var profile = profiles.findMemberAnswers(member.memberId()).orElse(null);
        var today = today();
        return Map.of(ApplicantRole.SELF, evaluate(source, profile, ApplicantRole.SELF, today, true),
                ApplicantRole.SPOUSE, evaluate(source, profile, ApplicantRole.SPOUSE, today, true));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
    }

    private ProfileAnswersSnapshot readProfile(AnalysisIdentity identity) {
        return switch (identity) {
            case AnalysisIdentity.Member member -> profiles.findMemberAnswers(member.memberId()).orElse(null);
            case AnalysisIdentity.Guest guest -> profiles.fromGuestAnswers(guest.answers());
            case AnalysisIdentity.Anonymous ignored -> null;
        };
    }

    private static void requireIdentity(AnalysisIdentity identity) {
        if (!(identity instanceof AnalysisIdentity.Member) && !(identity instanceof AnalysisIdentity.Guest)) {
            throw ApiException.authenticationRequired();
        }
    }

    EligibilityResult evaluate(EligibilitySource source, ProfileAnswersSnapshot profile,
                                       ApplicantRole role, LocalDate today, boolean member) {
        var applicant = profile == null ? null : profile.applicant();
        var spouse = profile == null || profile.applyingWith() == ProfileAnswersSnapshot.ApplyingWith.ALONE
                || profile.spouse() == null ? null : profile.spouse().facts();
        // 미응답도 판정 대상이다. ALONE은 배우자의 제58조 답변만 제외하고 세대 정보는 유지한다.
        var self = applicant == null ? new History(null, null)
                : new History(applicant.hasDisqualifiedWinCancellation(), applicant.disqualifiedWonOn());
        var partner = spouse == null ? new History(null, null)
                : new History(spouse.hasDisqualifiedWinCancellation(), spouse.disqualifiedWonOn());
        return evaluate(source, profile, role, today, new Answers(self, partner), member);
    }

    EligibilityResult evaluate(EligibilitySource source, ProfileAnswersSnapshot profile, ApplicantRole role,
                               LocalDate today, Answers cancellations, boolean member) {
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
        var recruitment = source.recruitment();
        var remaining = RuleSetCatalog.supportedRemainingKind(source);
        var postRewinning = RuleSetCatalog.PostRewinning.UNREGISTERED;
        // 06-1 §7 SP-ORG는 기관 선정·이전 대상 확인을 자동화하지 않고 공고 원문으로 안내한다.
        boolean guidanceOnly = "INSTITUTION_RECOMMENDATION".equals(source.supplyType())
                || "RELOCATED_INSTITUTION".equals(source.supplyType());
        if ("CANCELED_CONFIRMED".equals(source.sourceStatus())) {
            reason = "NOTICE_CANCELED";
        } else if (guidanceOnly || (family != null && source.confirmedZeroQuantity())
                || source.housingType() != HousingType.PRIVATE_APT || recruitment == null
                || (remaining == null && recruitment.type() != EligibilitySource.RecruitmentType.MAIN)
                || (family == null && !"GENERAL".equals(source.supplyType())) || !"PRIVATE".equals(source.housingClassification())) {
            reason = "UNSUPPORTED_SUPPLY";
        } else if (!"ACTIVE".equals(source.sourceStatus()) || source.noticeDate() == null
                || officialUrl == null || (family != null && source.supplyQuantity() == SupplyQuantity.UNKNOWN)) {
            reason = "MISSING_NOTICE_EVIDENCE";
        } else if (remaining != null) {
            var remainingRules = rules.remainingRules(source);
            if (remainingRules == null || (remaining == RemainingSupplyKind.OPTIONAL_SUPPLY
                    && !RemainingSupplyPolicy.supportsOptionalNotice(
                            remainingRules.noticeRuleSetKey(), source.regulatedArea()))) {
                reason = "RULE_NOT_VERIFIED";
            } else if (profile == null) {
                reason = remainingRules.postRewinning() == RuleSetCatalog.PostRewinning.UNVERIFIED
                        ? "RULE_NOT_VERIFIED" : "MORE_INPUT_REQUIRED";
            } else {
                selection = new RuleSetCatalog.Selection(remainingRules.key(), remainingRules.noticeRuleSetKey());
                postRewinning = remainingRules.postRewinning();
                applyRemaining(source, profile, role, remainingRules, checks, dated, cancellations);
                reason = "PARTIAL_RULES";
            }
        } else {
            selection = rules.selectMember(source);
            boolean verified = selection.hasVerifiedRules();
            if (profile == null) {
                reason = verified ? "MORE_INPUT_REQUIRED" : "RULE_NOT_VERIFIED";
            } else {
                var personal = role.personal(profile);
                var evaluation = evaluator.evaluate(source, personal, selection, member);
                priority = evaluation.priorityGroup();
                for (var check : evaluation.checks()) {
                    checks.add(check);
                    if ("APPLICATION_RESIDENCE".equals(check.conditionCode())
                            && Boolean.TRUE.equals(check.assumedCurrentState())) {
                        dated.add(new ReferenceDatePolicy.Check(EligibilityResult.AssumedGroup.SUBSCRIPTION,
                                check.status(), true, null));
                    }
                }
                reason = evaluation.reason();
                if (verified) {
                    applyDates(source, profile, checks, dated, rules.officialPriceBaseYear(source, selection),
                            family, role, personal, cancellations,
                            selection);
                    if (SpecialIncomePolicy.appliesTo(family)) {
                        var income = new SpecialIncomePolicy(rules.incomeRules(source, selection));
                        checks.add(income.evaluate(family, profile, source.noticeDate(), source.officialUrl()));
                    }
                    if (family == null && !source.noticeDate().isAfter(today)) {
                        rank = new GeneralRankPolicy(source.noticeDate()).rank(checks, selection);
                    }
                }
                if (!verified && !"MISSING_NOTICE_EVIDENCE".equals(reason)) {
                    reason = "RULE_NOT_VERIFIED";
                }
            }
        }
        boolean future = source.noticeDate() != null && source.noticeDate().isAfter(today);
        var decision = switch (remaining) {
            case OPTIONAL_SUPPLY -> MemberEligibilityDecision.optionalSupply(checks, reason, profile == null, future);
            case ILLEGAL_RESUPPLY -> MemberEligibilityDecision.illegalResupply(checks, reason, profile == null, future);
            case POST_UNRANKED -> MemberEligibilityDecision.remainingPost(checks, reason, profile == null, future,
                    postRewinning);
            case null, default -> MemberEligibilityDecision.decide(family, checks, reason, profile == null, future,
                    selection.commonGeneralRegulation());
        };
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
                || model.householdCount() == null || model.householdCount() <= 0 || source.recruitment() == null) {
            return List.of();
        }
        if (source.recruitment().type() == EligibilitySource.RecruitmentType.REMAINING) {
            return remainingReceiptRoutes(source, decision);
        }
        if (source.recruitment().type() != EligibilitySource.RecruitmentType.MAIN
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
        return validatedReceiptRoute(source, matches.getFirst());
    }

    private static List<String> remainingReceiptRoutes(EligibilitySource source, MemberEligibilityDecision decision) {
        if (!"MET".equals(decision.status()) || RuleSetCatalog.supportedRemainingKind(source) == null) {
            return List.of();
        }
        // 조회 단계에서 공급 ID로 걸러지므로 전체 접수 요약은 포함되지 않는다.
        var receipts = source.schedules().stream().filter(slot -> "RECEIPT".equals(slot.type())).toList();
        if (receipts.size() != 1 || receipts.getFirst().area() != null) {
            return List.of();
        }
        return validatedReceiptRoute(source, receipts.getFirst());
    }

    private static List<String> validatedReceiptRoute(EligibilitySource source, EligibilitySource.Schedule slot) {
        if (slot.id() <= 0 || source.noticeDate() == null || slot.startsOn() == null || slot.endsOn() == null
                || slot.startsOn().isBefore(source.noticeDate()) || slot.endsOn().isBefore(slot.startsOn())) {
            return List.of();
        }
        return List.of(Long.toString(slot.id()));
    }

    private static ReferenceDatePolicy datePolicy(EligibilitySource source, ProfileAnswersSnapshot profile) {
        var dates = profile.confirmationDates();
        return new ReferenceDatePolicy(source.noticeDate(), dates == null
                ? new ProfileAnswersSnapshot.ConfirmationDates(null, null, null, null, null, null, null) : dates);
    }

    private static void applyRemaining(EligibilitySource source, ProfileAnswersSnapshot profile,
                                       ApplicantRole role, RuleSetCatalog.RemainingRules rules,
                                       List<ConditionCheck> checks, List<ReferenceDatePolicy.Check> dated,
                                       Answers cancellations) {
        var personal = role.personal(profile);
        var policy = datePolicy(source, profile);
        var remaining = new RemainingSupplyPolicy(policy);
        var kind = source.recruitment().remainingSupplyKind();
        String url = source.officialUrl();
        checks.add(EligibilityEvaluator.remainingAge(source, personal.birthDate(), rules));
        if (kind == RemainingSupplyKind.OPTIONAL_SUPPLY || kind == RemainingSupplyKind.POST_UNRANKED) {
            var domestic = remaining.domesticResidence(personal.residence());
            dated.add(domestic);
            checks.add(condition("DOMESTIC_RESIDENCE", "국내 거주", "APPLICATION", domestic, url));
        }
        if (kind == RemainingSupplyKind.OPTIONAL_SUPPLY) {
            // 임의공급은 공고별로 확인한 조건만 적용하므로 제58조 제한을 일괄 추가하지 않는다.
            checks.add(remaining.supplyOrderRestriction(url));
            return;
        }
        var homes = new HouseholdHomePolicy(policy, new Article53(source.noticeDate(), Article53.Purpose.GENERAL, null));
        var household = homes.evaluate(profile, role);
        dated.add(household);
        if (!"UNKNOWN".equals(household.status())) {
            dated.add(policy.householdComplete(true));
        }
        if (kind == RemainingSupplyKind.ILLEGAL_RESUPPLY) {
            var illegal = new IllegalResupplyPolicy(policy, source);
            var region = illegal.residence(personal.residence());
            var head = policy.householder(personal.householder());
            dated.addAll(List.of(region, head));
            checks.add(condition("APPLICATION_RESIDENCE", "주택건설지역 거주", "APPLICATION", region, url));
            checks.add(condition("HOUSEHOLDER", "세대주", "APPLICATION", head, url));
            checks.add(condition("HOUSEHOLD_HOMELESS", "세대 무주택", "APPLICATION", household, url));
            var rewinning = new SpecialWinningPolicy(policy, null, role, url).illegalResupplyRestriction(profile);
            checks.add(rewinning);
        } else {
            var region = remaining.postApplicationResidence(source.region(), personal.residence());
            dated.add(region);
            checks.add(condition("HOUSEHOLD_HOMELESS", "세대 무주택", "APPLICATION", household, url));
            checks.add(condition("APPLICATION_RESIDENCE", "신청 대상 지역", "APPLICATION", region, url));
            if (rules.postRewinning() == RuleSetCatalog.PostRewinning.APPLICABLE) {
                var wins = new SpecialWinningPolicy(policy, null, role, url)
                        .remainingPostRestriction(profile, homes.winningMemberKeys(profile));
                checks.add(wins);
                if (Boolean.TRUE.equals(wins.assumedCurrentState())) {
                    dated.add(policy.householdComplete(true));
                }
            } else if (rules.postRewinning() != RuleSetCatalog.PostRewinning.NOT_APPLICABLE) {
                String reason = rules.postRewinning() == RuleSetCatalog.PostRewinning.UNREGISTERED
                        ? "공고에서 재당첨 제한 적용 여부를 확인하세요."
                        : "공고 정정 여부와 재당첨 제한 적용 근거를 다시 확인하세요.";
                checks.add(new ConditionCheck("REWINNING_RESTRICTION", "재당첨 제한", "APPLICATION", "UNKNOWN",
                        reason, url, "RULE_NOT_VERIFIED", null));
            }
        }
        checks.add(remaining.supplyOrderRestriction(url));
        var disqualified = new DisqualifiedWinPolicy(policy.date(), url).evaluate(role, cancellations.self(),
                cancellations.spouse(), policy.effectiveConfirmationDate(policy.dates().housingConfirmedOn()));
        checks.add(disqualified);
        if (Boolean.TRUE.equals(disqualified.assumedCurrentState())) {
            dated.add(new ReferenceDatePolicy.Check(EligibilityResult.AssumedGroup.HOUSING,
                    disqualified.status(), true, null));
        }
    }

    private static void applyDates(EligibilitySource source, ProfileAnswersSnapshot profile,
                                   List<ConditionCheck> checks, List<ReferenceDatePolicy.Check> dated,
                                   Integer priceYear, FamilySupply family, ApplicantRole role,
                                   ApplicantRole.Personal personal,
                                   Answers cancellations, RuleSetCatalog.Selection selection) {
        var policy = datePolicy(source, profile);
        var applicant = profile.applicant();
        String scope = family == null ? "RANK" : "APPLICATION";
        boolean unregulated = selection.commonGeneralRegulation() == RegulationStatus.NOT_REGULATED;
        boolean unregulatedGeneral = family == null && unregulated;
        if (family == null ? !unregulated : family.requiresHead(unregulated)) {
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
        var memberKeys = unregulatedGeneral ? Optional.<java.util.Set<String>>empty() : homes.winningMemberKeys(profile);
        var winningChecks = unregulatedGeneral ? restrictions.unregulatedGeneral(cancellations)
                : restrictions.evaluate(profile, memberKeys, Optional.of(cancellations), unregulated);
        checks.addAll(winningChecks);
        for (var check : winningChecks) {
            if ("DISQUALIFIED_WIN".equals(check.conditionCode()) && Boolean.TRUE.equals(check.assumedCurrentState())) {
                dated.add(new ReferenceDatePolicy.Check(EligibilityResult.AssumedGroup.HOUSING, check.status(), true, null));
            }
        }
        if (family == null && !unregulatedGeneral) {
            var wins = role.sharesHousehold(profile, source.noticeDate()) && memberKeys.isPresent()
                    ? new GeneralRankPolicy(source.noticeDate()).recentWins(profile, policy, memberKeys.get())
                    : policy.householdComplete(null);
            dated.add(wins);
            checks.add(condition("NO_RECENT_WIN", "세대 내 최근 5년 당첨 없음", scope, wins, source.officialUrl()));
        }
        if (family == null) {
            var count = homes.fewerThanTwo(profile, role);
            if (unregulatedGeneral && "NOT_MET".equals(count.status())) {
                count = new ReferenceDatePolicy.Check(count.group(), count.status(), count.assumedCurrentState(), null,
                        "모집공고에서 공공주택지구에 해당하는지, 세대 주택 수에 따라 1순위가 제한되는지 확인하세요.");
            }
            checks.add(condition("HOUSEHOLD_UNDER_TWO_HOMES", "세대 2주택 미만", scope, count, source.officialUrl()));
        }
        if (family == FamilySupply.FIRST_TIME_BUYER) {
            var history = homes.firstPurchaseHistory(profile, role);
            dated.add(history);
            checks.add(condition(family.code(), family.label(), scope, history, source.officialUrl()));
            var first = new FirstPurchasePolicy(policy);
            checks.add(first.tax(personal.paidIncomeTaxForFiveYears(), source.officialUrl()));
            var area = first.singleHouseholdArea(profile, role, source.model());
            dated.add(area);
            checks.add(condition("FIRST_SINGLE_AREA", "단독세대 전용면적 60㎡ 이하", scope, area, source.officialUrl()));
        } else if (family != null) {
            var eligibility = new FamilyEligibilityPolicy(policy).evaluate(family, profile, role,
                    selection.noticeRuleSetKey() == null);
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
        if ("SUBSCRIPTION_ACCOUNT".equals(scope) && check.needsRankCertificate()) {
            message += " 청약홈에서 공고일 기준 청약통장 순위확인서를 확인하세요.";
        }
        return new ConditionCheck(code, label, scope, missing ? "NOT_ANSWERED" : check.status(), message, url,
                missing ? null : check.unknownCause(), check.assumedCurrentState());
    }

    public AnalysisCounts summarize(AnalysisIdentity identity) {
        requireIdentity(identity);
        var profile = readProfile(identity);
        LocalDate today = today();
        boolean member = identity instanceof AnalysisIdentity.Member;
        var summary = new EligibilitySummary();
        long cursor = 0;
        int batchSize = 100;
        while (true) {
            var batch = announcements.findActiveCandidates(cursor, batchSize);
            for (var notice : batch) {
                if (!notice.receiptsClosed(today)) {
                    summary.add(notice, summarizeNotice(notice, profile, today, member));
                }
            }
            if (batch.size() < batchSize) {
                return summary.counts();
            }
            cursor = batch.getLast().announcementId();
        }
    }

    /** 호출자가 조회한 공고 버전을 사용하며 첫 충족 이후에도 모든 조합을 반환한다. */
    public Map<Long, List<SupplyEligibilityResult>> analyzeNotices(AnalysisIdentity identity,
                                                                   List<CandidateNotice> notices) {
        requireIdentity(identity);
        if (notices.isEmpty()) {
            return Map.of();
        }
        var profile = readProfile(identity);
        var roles = applicantRoles(profile);
        var today = today();
        boolean member = identity instanceof AnalysisIdentity.Member;
        var results = new LinkedHashMap<Long, List<SupplyEligibilityResult>>();
        for (var notice : notices) {
            if (results.containsKey(notice.announcementId())) {
                continue;
            }
            var supplies = new ArrayList<SupplyEligibilityResult>();
            for (var source : notice.eligibilitySources()) {
                for (var role : roles) {
                    supplies.add(analyzeCandidate(source, profile, role, today, member));
                }
            }
            results.put(notice.announcementId(), List.copyOf(supplies));
        }
        return results;
    }

    private SupplyEligibilityResult analyzeCandidate(EligibilitySource source, ProfileAnswersSnapshot profile,
                                                      ApplicantRole role, LocalDate today, boolean member) {
        var applicant = SupplyEligibilityResult.Applicant.valueOf(role.name());
        Long modelId = source.model() == null ? null : source.model().id();
        if (!confirmedQuantity(source)) {
            var date = source.noticeDate();
            var basis = date == null ? null : date.isAfter(today)
                    ? EligibilityResult.EvaluationBasis.PROJECTED_FUTURE : EligibilityResult.EvaluationBasis.CONFIRMED;
            return new SupplyEligibilityResult(source.supplyId(), modelId, applicant, "NEEDS_REVIEW",
                    "SUPPLY_QUANTITY_UNCONFIRMED", date, basis,
                    List.of(EligibilityResult.DeferralCause.NOTICE_DATA_MISSING), List.of(), List.of());
        }
        var result = evaluate(source, profile, role, today, member);
        var checks = result.checks().stream().map(check -> new SupplyEligibilityResult.Check(
                check.conditionCode(), check.label(), check.scope(), check.status(), check.reason(),
                check.unknownCause(), check.assumedCurrentState())).toList();
        return new SupplyEligibilityResult(source.supplyId(), modelId, applicant, result.status(), result.reason(),
                result.referenceDate(), result.evaluationBasis(), result.deferralCauses(),
                result.assumedCurrentStateGroups(), checks);
    }

    private static List<ApplicantRole> applicantRoles(ProfileAnswersSnapshot profile) {
        return profile != null && profile.spouse() != null
                && profile.applyingWith() != ProfileAnswersSnapshot.ApplyingWith.ALONE
                ? List.of(ApplicantRole.SELF, ApplicantRole.SPOUSE) : List.of(ApplicantRole.SELF);
    }

    private EligibilitySummary.Outcome summarizeNotice(CandidateNotice notice, ProfileAnswersSnapshot profile,
                                                       LocalDate today, boolean member) {
        var roles = applicantRoles(profile);
        var sources = notice.eligibilitySources();
        if (sources.isEmpty()) {
            return EligibilitySummary.Outcome.NEEDS_REVIEW;
        }
        EligibilitySummary.Outcome outcome = EligibilitySummary.Outcome.NOT_MET;
        for (var source : sources) {
            if (!confirmedQuantity(source)) {
                outcome = EligibilitySummary.Outcome.NEEDS_REVIEW;
                continue;
            }
            for (var role : roles) {
                outcome = outcome.include(evaluate(source, profile, role, today, member));
                if (outcome == EligibilitySummary.Outcome.MET) {
                    return outcome;
                }
            }
        }
        return outcome;
    }

    /** 대시보드(#194)가 쓰는 기본 가점의 공개 계약입니다. 공고를 읽지 않습니다. */
    public ProfileScore profileScore(AnalysisIdentity identity) {
        requireIdentity(identity);
        LocalDate today = today();
        var profile = readProfile(identity);
        return ProfileScoreCalculator.calculate(profile, today, false, RuleSetCatalog.dependentRulesOn(today));
    }

    public ScoreResult score(AnalysisIdentity identity, long announcementId, long supplyId) {
        requireIdentity(identity);
        var source = announcements.requireEligibilitySource(announcementId, supplyId, null);
        var profile = readProfile(identity);
        var today = today();
        boolean member = identity instanceof AnalysisIdentity.Member;
        var eligibility = evaluate(source, profile, ApplicantRole.SELF, today, member);
        if (FamilySupply.from(source.supplyType()) != null && source.supplyQuantity() != SupplyQuantity.POSITIVE) {
            return AnnouncementScore.unavailable(source, eligibility);
        }
        var dependentRules = RuleSetCatalog.dependentRulesOn(source.noticeDate());
        boolean generalOrElder = "GENERAL".equals(source.supplyType())
                || FamilySupply.from(source.supplyType()) == FamilySupply.ELDERLY_PARENT_SUPPORT;
        var selection = rules.selectMember(source);
        boolean common = selection.hasVerifiedRules() && selection.noticeRuleSetKey() == null;
        boolean regulated = rules.isRegulatedArea(source);
        if (profile != null && generalOrElder && selection.hasVerifiedRules()
                && eligibility.evaluationBasis() == EligibilityResult.EvaluationBasis.CONFIRMED) {
            // 주택형을 받지 않는 API이므로 같은 버전의 모든 공급 주택형에서 일치하는 순위만 노출한다.
            var models = announcements.findActiveCandidatesByIds(List.of(announcementId)).stream()
                    .filter(n -> n.revision() == source.revision() && n.announcementId() == announcementId)
                    .flatMap(n -> n.eligibilitySources().stream())
                    .filter(s -> s.supplyId() == supplyId).toList();
            if (models.isEmpty() && confirmedQuantity(source)) {
                models = List.of(source);
            }
            if (!models.isEmpty() && models.stream().allMatch(MemberEligibilityService::confirmedQuantity)) {
                var results = models.stream().map(s -> evaluate(s, profile, ApplicantRole.SELF, today, member)).toList();
                String rank = results.stream().map(EligibilityResult::rankGroup).distinct().count() == 1
                        ? results.getFirst().rankGroup() : "UNKNOWN";
                var requirements = new AnnouncementScore.Requirements(commonDepositMinimum(profile, models, results),
                        accountPeriodMetOn(profile, models, results), residenceMetOn(profile, source, results),
                        regulated, dependentRules, common);
                return AnnouncementScore.calculate(source, profile, eligibility, rank, requirements);
            }
        }
        var requirements = profile == null || common
                ? new AnnouncementScore.Requirements(null, null, null, regulated, dependentRules, common)
                : new AnnouncementScore.Requirements(commonDepositMinimum(profile, List.of(source), List.of(eligibility)),
                accountPeriodMetOn(profile, List.of(source), List.of(eligibility)),
                residenceMetOn(profile, source, List.of(eligibility)), regulated, dependentRules);
        return AnnouncementScore.calculate(source, profile, eligibility, common ? "UNKNOWN" : eligibility.rankGroup(),
                requirements);
    }

    private static boolean confirmedQuantity(EligibilitySource source) {
        return source.model() != null && source.supplyQuantity() == SupplyQuantity.POSITIVE;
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
                ) {
            return null;
        }
        return rules.generalResidenceMetOn(source, residence.currentSidoCode(), residence.continuousSidoSince());
    }

    private LocalDate accountPeriodMetOn(ProfileAnswersSnapshot profile, List<EligibilitySource> models,
                                        List<EligibilityResult> results) {
        if (profile.subscription() == null || (results.getFirst().noticeRuleSetKey() == null
                && !allConfirmedNotMet(results, "SUBSCRIPTION_ACCOUNT_PERIOD"))) {
            return null;
        }
        var joined = profile.subscription().accountQualifyingJoinedOn();
        var dates = models.stream().map(model -> rules.generalAccountPeriodMetOn(model, joined)).distinct().toList();
        return dates.size() == 1 ? dates.getFirst() : null;
    }

    private Long commonDepositMinimum(ProfileAnswersSnapshot profile, List<EligibilitySource> models,
                                      List<EligibilityResult> results) {
        if (profile.residence() == null || (results.getFirst().noticeRuleSetKey() == null
                && !allConfirmedNotMet(results, "SUBSCRIPTION_ACCOUNT_AMOUNT"))) {
            return null;
        }
        var minimums = models.stream().map(model -> rules.memberDepositMinimum(model, profile.residence().currentSidoCode()))
                .distinct().toList();
        return minimums.size() == 1 ? minimums.getFirst() : null;
    }
}
