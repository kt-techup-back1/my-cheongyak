package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;

/** 공고 기준일과 검증 범위에 맞는 규칙을 선택합니다. */
@Component
public class RuleSetCatalog {
    private static final List<LawRules> COMMON_LAWS = loadCommonLaws();
    private static final NoticeRules MUNRAE = loadMunrae();

    public Selection select(EligibilitySource source) {
        if (!supports(source) || !hasNoticeEvidence(source)) {
            return new Selection(null, null);
        }
        LawRules law = matchLaw(source);
        if (law == null) {
            return new Selection(null, null);
        }
        return new Selection(law.key(), MUNRAE.matches(source) ? MUNRAE.noticeKey() : null);
    }

    static boolean supports(EligibilitySource source) {
        return "PRIVATE".equals(source.housingClassification()) && "GENERAL".equals(source.supplyType());
    }

    static boolean hasNoticeEvidence(EligibilitySource source) {
        return "ACTIVE".equals(source.sourceStatus()) && source.noticeDate() != null
                && source.officialUrl() != null && !source.officialUrl().isBlank();
    }

    static LawRules lawRules(EligibilitySource source, Selection selection) {
        LawRules law = matchLaw(source);
        return law != null && law.key().equals(selection.lawRuleSetKey()) ? law : null;
    }

    static NoticeRules noticeRules(EligibilitySource source, Selection selection) {
        if (!MUNRAE.matches(source) || !MUNRAE.noticeKey().equals(selection.noticeRuleSetKey())) {
            return null;
        }
        return MUNRAE;
    }

    private static LawRules matchLaw(EligibilitySource source) {
        if (source.noticeDate() == null) {
            return null;
        }
        for (LawRules law : COMMON_LAWS) {
            if (law.matches(source)) {
                return law;
            }
        }
        return null;
    }

    private static List<LawRules> loadCommonLaws() {
        Properties fields = loadProperties("/reference/eligibility/private-general-common-v1.properties",
                "민영 일반공급 공통 법령 규칙");
        int adultAge = Integer.parseInt(fields.getProperty("adultAge"));
        String accountType = fields.getProperty("accountType");
        DepositTable deposits = new DepositTable(
                new BigDecimal(fields.getProperty("areaTier1Max")),
                new BigDecimal(fields.getProperty("areaTier2Max")),
                new BigDecimal(fields.getProperty("areaTier3Max")),
                new DepositTiers(
                        Long.parseLong(fields.getProperty("seoulDepositTier1")),
                        Long.parseLong(fields.getProperty("seoulDepositTier2")),
                        Long.parseLong(fields.getProperty("seoulDepositTier3")),
                        Long.parseLong(fields.getProperty("seoulDepositTier4"))),
                new DepositTiers(
                        Long.parseLong(fields.getProperty("gyeonggiDepositTier1")),
                        Long.parseLong(fields.getProperty("gyeonggiDepositTier2")),
                        Long.parseLong(fields.getProperty("gyeonggiDepositTier3")),
                        Long.parseLong(fields.getProperty("gyeonggiDepositTier4"))));
        LocalDate molit1592From = LocalDate.parse(fields.getProperty("molit1592EffectiveFrom"));
        LocalDate priorFrom = LocalDate.parse(fields.getProperty("priorLawEffectiveFrom"));
        return List.of(
                new LawRules(fields.getProperty("molit1592Key"), molit1592From, null, adultAge, accountType, deposits),
                new LawRules(fields.getProperty("priorLawKey"), priorFrom, molit1592From.minusDays(1),
                        adultAge, accountType, deposits));
    }

    private static NoticeRules loadMunrae() {
        Properties fields = loadProperties("/reference/eligibility/munrae-v1.properties", "문래 자격 규칙");
        LocalDate noticeDate = LocalDate.parse(fields.getProperty("noticeDate"));
        return new NoticeRules(fields.getProperty("noticeKey"), fields.getProperty("fingerprint"), noticeDate,
                Integer.parseInt(fields.getProperty("localYears")),
                new BigDecimal(fields.getProperty("depositAreaLimit")), Long.parseLong(fields.getProperty("seoulDeposit")),
                fields.getProperty("accountType"), Integer.parseInt(fields.getProperty("accountMonths")));
    }

    private static Properties loadProperties(String path, String label) {
        Properties fields = new Properties();
        try (InputStream stream = RuleSetCatalog.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new IllegalStateException(label + " 파일이 없습니다.");
            }
            fields.load(stream);
        } catch (IOException exception) {
            throw new IllegalStateException(label + "을 읽을 수 없습니다.", exception);
        }
        return fields;
    }

    record LawRules(String key, LocalDate effectiveFrom, LocalDate effectiveTo, int adultAge,
                    String accountType, DepositTable deposits) {
        boolean matches(EligibilitySource source) {
            LocalDate date = source.noticeDate();
            if (date == null || date.isBefore(effectiveFrom)) {
                return false;
            }
            return effectiveTo == null || !date.isAfter(effectiveTo);
        }

        Long requiredDeposit(String sidoCode, BigDecimal exclusiveAreaM2) {
            return deposits.requiredAmount(sidoCode, exclusiveAreaM2);
        }
    }

    record DepositTable(BigDecimal tier1Max, BigDecimal tier2Max, BigDecimal tier3Max,
                        DepositTiers seoul, DepositTiers gyeonggi) {
        Long requiredAmount(String sidoCode, BigDecimal exclusiveAreaM2) {
            if (exclusiveAreaM2 == null) {
                return null;
            }
            DepositTiers tiers = switch (sidoCode) {
                case "11" -> seoul;
                case "41" -> gyeonggi;
                default -> null;
            };
            if (tiers == null) {
                return null;
            }
            if (exclusiveAreaM2.compareTo(tier1Max) <= 0) {
                return tiers.tier1();
            }
            if (exclusiveAreaM2.compareTo(tier2Max) <= 0) {
                return tiers.tier2();
            }
            if (exclusiveAreaM2.compareTo(tier3Max) <= 0) {
                return tiers.tier3();
            }
            return tiers.tier4();
        }
    }

    record DepositTiers(long tier1, long tier2, long tier3, long tier4) { }

    record NoticeRules(String noticeKey, String fingerprint, LocalDate verifiedDate, int localYears,
                       BigDecimal depositAreaLimit, long seoulDeposit, String accountType,
                       int accountMonths) {
        boolean matches(EligibilitySource source) {
            return verifiedDate.equals(source.noticeDate()) && fingerprint.equals(source.noticeFingerprint())
                    && "SEOUL".equals(source.region());
        }

        Long requiredDeposit(String sidoCode, BigDecimal exclusiveAreaM2) {
            if (!"11".equals(sidoCode) || exclusiveAreaM2 == null
                    || exclusiveAreaM2.compareTo(depositAreaLimit) > 0) {
                return null;
            }
            return seoulDeposit;
        }
    }

    /** 실제 적용한 집합이 없으면 해당 키는 null입니다. */
    public record Selection(String lawRuleSetKey, String noticeRuleSetKey) { }
}
