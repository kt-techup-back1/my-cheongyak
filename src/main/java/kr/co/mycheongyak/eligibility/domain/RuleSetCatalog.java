package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** 공고 기준일과 검증 범위에 맞는 규칙을 선택합니다. */
@Component
public class RuleSetCatalog {
    static final AccountPeriodRule GENERAL_ACCOUNT = new AccountPeriodRule("HOUSING_SUBSCRIPTION_SAVINGS", 24);
    private static final DependentRules ORIGINAL_DEPENDENT_RULES = new DependentRules(1, false);

    // 등록된 시행 기간 밖에서는 직전 법령을 연장 적용하지 않습니다.
    private static final LawRules MOLIT_1592 = new LawRules("LAW:HSR:MOLIT-1592",
            LocalDate.of(2026, 6, 15), LocalDate.of(2026, 11, 23), 19, ORIGINAL_DEPENDENT_RULES);
    private static final LawRules MOLIT_1635_BASIC = new LawRules("LAW:HSR:MOLIT-1635",
            LocalDate.of(2026, 11, 24), LocalDate.of(2027, 11, 24), 19, ORIGINAL_DEPENDENT_RULES);
    private static final LawRules MOLIT_1635_DEFERRED = new LawRules("LAW:HSR:MOLIT-1635-DEFERRED",
            LocalDate.of(2027, 11, 25), LocalDate.MAX, 19, new DependentRules(3, true));
    private static final List<LawRules> LAWS = validatedLaws(MOLIT_1592, MOLIT_1635_BASIC, MOLIT_1635_DEFERRED);
    private final NoticeRules notice;

    public RuleSetCatalog() {
        this(loadMunrae());
    }

    RuleSetCatalog(NoticeRules notice) {
        this.notice = notice;
    }

    static List<LawRules> validatedLaws(LawRules... rules) {
        var sorted = List.of(rules).stream().sorted(Comparator.comparing(LawRules::effectiveFrom)).toList();
        var keys = new HashSet<String>();
        LawRules previous = null;
        for (LawRules rule : sorted) {
            if (!keys.add(rule.key())) {
                throw new IllegalArgumentException("중복 법령 키: " + rule.key());
            }
            if (previous != null && !rule.effectiveFrom().isAfter(previous.effectiveThrough())) {
                throw new IllegalArgumentException("법령 시행 기간 중복: " + previous.key() + ", " + rule.key());
            }
            previous = rule;
        }
        return sorted;
    }

    public Selection select(EligibilitySource source) {
        if (!supports(source)) {
            return new Selection(null, null);
        }
        LawRules law = applicableLaw(source);
        if (law == null) {
            return new Selection(null, null);
        }
        if (notice.matches(source)) {
            return new Selection(law.keyFor(null), notice.noticeKey());
        }
        return new Selection(law.keyFor(null), null, commonGeneralRegulation(source));
    }

    private static RegulationStatus commonGeneralRegulation(EligibilitySource source) {
        if (source.housingType() != HousingType.PRIVATE_APT || source.recruitment() == null
                || source.recruitment().type() != EligibilitySource.RecruitmentType.MAIN
                || !("SEOUL".equals(source.region()) || "GYEONGGI".equals(source.region()))) {
            return RegulationStatus.UNKNOWN;
        }
        var area = source.regulatedArea();
        if (area.speculativeOverheated() == RegulationStatus.REGULATED
                || area.adjustmentArea() == RegulationStatus.REGULATED) {
            return RegulationStatus.REGULATED;
        }
        return area.speculativeOverheated() == RegulationStatus.NOT_REGULATED
                && area.adjustmentArea() == RegulationStatus.NOT_REGULATED
                ? RegulationStatus.NOT_REGULATED : RegulationStatus.UNKNOWN;
    }

    /** 일반공급의 통장·순위 규칙을 특별공급에 재사용하지 않는다. */
    public Selection selectMember(EligibilitySource source) {
        var family = FamilySupply.from(source.supplyType());
        if (family == null) {
            return select(source);
        }
        if (!"PRIVATE".equals(source.housingClassification())
                || !notice.matches(source) || notice.familyNoticePrefix() == null) {
            return new Selection(null, null);
        }
        LawRules law = applicableLaw(source);
        if (law == null) {
            return new Selection(null, null);
        }
        return new Selection(law.keyFor(family),
                notice.familyNoticePrefix() + family.name() + "@v1");
    }

    static boolean supports(EligibilitySource source) {
        // TODO(박상민, #215): 지금은 민영 일반공급만 판정합니다. 잔여세대(무순위·임의공급·불법행위 재공급)도 판정하도록 넓힙니다.
        //   - recruitment()의 잔여세대 유형별로 규칙을 고르고, 검증한 공고 근거가 없으면 계속 보류합니다.
        //   - 잔여 특별공급은 UNSUPPORTED_SUPPLY입니다.
        //   - 기준: 06-1 '잔여세대 판단표'. #192를 끝낸 뒤 착수합니다.
        return "PRIVATE".equals(source.housingClassification()) && "GENERAL".equals(source.supplyType());
    }

    static boolean hasNoticeEvidence(EligibilitySource source) {
        return "ACTIVE".equals(source.sourceStatus()) && source.noticeDate() != null
                && source.officialUrl() != null && !source.officialUrl().isBlank();
    }

    private static LawRules applicableLaw(EligibilitySource source) {
        if (!hasNoticeEvidence(source)) {
            return null;
        }
        return lawOn(source.noticeDate());
    }

    private static LawRules lawOn(LocalDate date) {
        return date == null ? null : LAWS.stream().filter(law -> law.matches(date)).findFirst().orElse(null);
    }

    /** 공고 검증 여부와 별개로 가점표의 기준일에 해당하는 부양가족 규칙만 조회한다. */
    public static DependentRules dependentRulesOn(LocalDate date) {
        var law = lawOn(date);
        return law == null ? null : law.dependentRules();
    }

    LawRules lawRules(EligibilitySource source, Selection selection) {
        var family = FamilySupply.from(source.supplyType());
        if (family == null ? !supports(source) : verifiedNotice(source, selection) == null) {
            return null;
        }
        LawRules law = applicableLaw(source);
        return law != null && law.keyFor(family).equals(selection.lawRuleSetKey()) ? law : null;
    }

    NoticeRules verifiedNotice(EligibilitySource source, Selection selection) {
        return selection.noticeRuleSetKey() != null && selection.equals(selectMember(source)) ? notice : null;
    }

    public IncomeRules incomeRules(EligibilitySource source, Selection selection) {
        var verified = verifiedNotice(source, selection);
        return verified == null ? null : verified.income();
    }

    public LocalDate generalResidenceMetOn(EligibilitySource source, String sido, LocalDate since) {
        var verified = verifiedNotice(source, selectMember(source));
        if (verified == null || !"GENERAL".equals(source.supplyType()) || !verified.isLocalSido(sido)
                || since == null || since.isAfter(source.noticeDate())) {
            return null;
        }
        var estimated = since.plusYears(verified.localYears());
        return estimated.minusYears(verified.localYears()).isBefore(since) ? estimated.plusDays(1) : estimated;
    }

    public LocalDate generalAccountPeriodMetOn(EligibilitySource source, LocalDate joinedOn) {
        var selection = selectMember(source);
        var verified = verifiedNotice(source, selection);
        // 비규제지역은 원문에서 순위 연장 여부를 확인하기 전까지 충족일을 확정할 수 없다.
        if ((verified == null && selection.commonGeneralRegulation() != RegulationStatus.REGULATED)
                || joinedOn == null || joinedOn.isAfter(source.noticeDate())) {
            return null;
        }
        var period = verified == null ? GENERAL_ACCOUNT : verified.accountPeriod();
        var estimated = joinedOn.plusMonths(period.minimumMonths());
        // 월말 보정으로 가입일보다 이른 날이 역산되면 다음 날부터 기간 요건을 충족한다.
        return period.latestJoinDate(estimated).isBefore(joinedOn) ? estimated.plusDays(1) : estimated;
    }

    public Long memberDepositMinimum(EligibilitySource source, String sido) {
        var selection = selectMember(source);
        if (!selection.hasVerifiedRules() || source.model() == null || source.model().exclusiveAreaM2() == null) {
            return null;
        }
        var area = source.model().exclusiveAreaM2();
        var verified = verifiedNotice(source, selection);
        return verified == null ? commonDepositMinimum(sido, area)
                : verified.deposit().minimumFor(sido, area);
    }

    // 주택공급규칙 별표 2. 신청자의 공고일 거주지 기준, 금액 단위는 만 원이다.
    private static final Map<String, List<Integer>> DEPOSITS = Map.of(
            "11", List.of(300, 600, 1000, 1500),
            "28", List.of(250, 400, 700, 1000),
            "41", List.of(200, 300, 400, 500));

    static Long commonDepositMinimum(String sido, BigDecimal area) {
        var amounts = sido == null ? null : DEPOSITS.get(sido);
        if (amounts == null || area.signum() <= 0) {
            return null;
        }
        int band = area.compareTo(BigDecimal.valueOf(85)) <= 0 ? 0
                : area.compareTo(BigDecimal.valueOf(102)) <= 0 ? 1
                : area.compareTo(BigDecimal.valueOf(135)) <= 0 ? 2 : 3;
        return amounts.get(band) * 10_000L;
    }

    public boolean isRegulatedArea(EligibilitySource source) {
        var selection = selectMember(source);
        var verified = verifiedNotice(source, selection);
        return verified == null ? selection.commonGeneralRegulation() == RegulationStatus.REGULATED
                : verified.familyNoticePrefix() != null;
    }

    public Integer officialPriceBaseYear(EligibilitySource source, Selection selection) {
        return verifiedNotice(source, selection) != null ? notice.priceYear() : null;
    }

    private static NoticeRules loadMunrae() {
        Properties fields = new Properties();
        try (InputStream stream = RuleSetCatalog.class.getResourceAsStream("/reference/eligibility/munrae-v1.properties")) {
            if (stream == null) {
                throw new IllegalStateException("문래 자격 규칙 파일이 없습니다.");
            }
            fields.load(stream);
        } catch (IOException exception) {
            throw new IllegalStateException("문래 자격 규칙을 읽을 수 없습니다.", exception);
        }
        String local = fields.getProperty("localSido");
        String gyeonggi = fields.getProperty("gyeonggiSido");
        String incheon = fields.getProperty("incheonSido");
        var regions = new ResidenceRules(local, Set.of(local, gyeonggi, incheon));
        var deposit = new DepositRule(new BigDecimal(fields.getProperty("depositAreaLimit")),
                Map.of(local, Long.parseLong(fields.getProperty("depositAmountWon")),
                        gyeonggi, Long.parseLong(fields.getProperty("gyeonggiDepositAmountWon")),
                        incheon, Long.parseLong(fields.getProperty("incheonDepositAmountWon"))));
        return new NoticeRules(LocalDate.parse(fields.getProperty("noticeDate")),
                fields.getProperty("noticeKey"), loadFingerprints(fields), fields.getProperty("region"),
                Integer.parseInt(fields.getProperty("localYears")), regions, deposit,
                new AccountPeriodRule(fields.getProperty("accountType"), Integer.parseInt(fields.getProperty("accountMonths"))),
                Integer.valueOf(fields.getProperty("officialPriceBaseYear")), fields.getProperty("familyNoticePrefix"),
                new IncomeRules(Integer.parseInt(fields.getProperty("incomeYear")),
                        Long.parseLong(fields.getProperty("incomeUpToThree")), Long.parseLong(fields.getProperty("incomeFour")),
                        Long.parseLong(fields.getProperty("incomeFive")), Long.parseLong(fields.getProperty("incomeAdditionalPerson")),
                        Integer.parseInt(fields.getProperty("assetYear")), Long.parseLong(fields.getProperty("realEstateLimitWon"))));
    }

    static Set<String> loadFingerprints(Properties fields) {
        var values = new HashSet<String>();
        for (String key : fields.stringPropertyNames()) {
            if (!"fingerprint".equals(key) && !key.startsWith("fingerprint.")) {
                continue;
            }
            String value = fields.getProperty(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("공고 지문이 비어 있습니다: " + key);
            }
            values.add(value.trim());
        }
        if (values.isEmpty()) {
            throw new IllegalArgumentException("등록된 공고 지문이 없습니다.");
        }
        return Set.copyOf(values);
    }

    public record DependentRules(int adultChildRegistrationYears, boolean overseasStayRestriction) {
        public DependentRules {
            if (adultChildRegistrationYears < 1) {
                throw new IllegalArgumentException("직계비속 계속 등재 기간은 1년 이상이어야 합니다.");
            }
        }
    }

    record LawRules(String key, LocalDate effectiveFrom, LocalDate effectiveThrough, int adultAge,
                    DependentRules dependentRules) {
        LawRules {
            if (dependentRules == null) {
                throw new IllegalArgumentException("부양가족 규칙이 필요합니다: " + key);
            }
            if (effectiveFrom.isAfter(effectiveThrough)) {
                throw new IllegalArgumentException("법령 시행일이 종료일보다 늦습니다: " + key);
            }
        }

        String keyFor(FamilySupply family) {
            return key + ":" + (family == null ? "PRIVATE_GENERAL" : family.name());
        }

        boolean matches(LocalDate date) {
            return !date.isBefore(effectiveFrom) && !date.isAfter(effectiveThrough);
        }
    }

    record ResidenceRules(String localSido, Set<String> supportedSidos) {
        boolean supports(String sido) {
            return supportedSidos.contains(sido);
        }
    }

    record DepositRule(BigDecimal maxAreaInclusive, Map<String, Long> minimumBySido) {
        Long minimumFor(String residenceSido, BigDecimal area) {
            if (residenceSido == null || area == null || area.compareTo(maxAreaInclusive) > 0) {
                return null;
            }
            return minimumBySido.get(residenceSido);
        }
    }

    record AccountPeriodRule(String accountType, int minimumMonths) {
        boolean appliesTo(String type) {
            return accountType.equals(type);
        }

        LocalDate latestJoinDate(LocalDate noticeDate) {
            return noticeDate.minusMonths(minimumMonths);
        }
    }

    public record IncomeRules(int incomeYear, long upToThree, long four, long five, long additionalPerson,
                              int assetYear, long realEstateLimitWon) {
        public long limit(int persons, int percent) {
            if (persons < 1) {
                throw new IllegalArgumentException("가구원 수가 필요합니다.");
            }
            long base = persons <= 3 ? upToThree : persons == 4 ? four : five + (persons - 5L) * additionalPerson;
            // 공고표와 동일하게 100% 기준액에 비율을 적용한 뒤 원 단위로 반올림한다.
            return (base * percent + 50) / 100;
        }
    }

    record NoticeRules(LocalDate noticeDate, String noticeKey, Set<String> fingerprints, String region,
                       int localYears, ResidenceRules residence, DepositRule deposit,
                       AccountPeriodRule accountPeriod, Integer priceYear,
                       String familyNoticePrefix, IncomeRules income) {
        NoticeRules {
            if (fingerprints == null || fingerprints.isEmpty()
                    || fingerprints.stream().anyMatch(v -> v == null || v.isBlank())) {
                throw new IllegalArgumentException("공고 지문이 필요합니다: " + noticeKey);
            }
            fingerprints = Set.copyOf(fingerprints);
        }

        NoticeRules(LocalDate noticeDate, String noticeKey, String fingerprint, String region,
                    int localYears, ResidenceRules residence, DepositRule deposit,
                    AccountPeriodRule accountPeriod, Integer priceYear,
                    String familyNoticePrefix, IncomeRules income) {
            this(noticeDate, noticeKey,
                    fingerprint == null || fingerprint.isBlank() ? Set.of() : Set.of(fingerprint),
                    region, localYears, residence, deposit, accountPeriod, priceYear, familyNoticePrefix, income);
        }

        boolean isLocalSido(String sido) {
            return residence.localSido().equals(sido);
        }

        boolean matches(EligibilitySource source) {
            return noticeDate.equals(source.noticeDate())
                    && source.noticeFingerprint() != null
                    && fingerprints.contains(source.noticeFingerprint())
                    && region.equals(source.region());
        }
    }

    /** 실제 적용한 집합이 없으면 해당 키는 null입니다. */
    public record Selection(String lawRuleSetKey, String noticeRuleSetKey, RegulationStatus commonGeneralRegulation) {
        public boolean hasVerifiedRules() {
            return noticeRuleSetKey != null || commonGeneralRegulation == RegulationStatus.REGULATED
                    || commonGeneralRegulation == RegulationStatus.NOT_REGULATED;
        }

        public Selection(String lawRuleSetKey, String noticeRuleSetKey) {
            this(lawRuleSetKey, noticeRuleSetKey, RegulationStatus.UNKNOWN);
        }
    }
}
