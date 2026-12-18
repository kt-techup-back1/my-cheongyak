package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;

/** 공고 기준일과 검증 범위에 맞는 규칙을 선택합니다. */
@Component
public class RuleSetCatalog {
    // 등록된 시행 기간 밖에서는 직전 법령을 연장 적용하지 않습니다.
    private static final List<LawRules> LAWS = validatedLaws(
            new LawRules("LAW:HSR:MOLIT-1592:PRIVATE_GENERAL",
                    LocalDate.of(2026, 6, 15), LocalDate.of(2026, 11, 23), 19));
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
        LawRules law = applicableLaw(source);
        if (law != null) {
            return new Selection(law.key(), notice.matches(source) ? notice.noticeKey() : null);
        }
        return new Selection(null, null);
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
        if (!supports(source) || !hasNoticeEvidence(source)) {
            return null;
        }
        return LAWS.stream().filter(law -> law.matches(source.noticeDate())).findFirst().orElse(null);
    }

    static LawRules lawRules(EligibilitySource source, Selection selection) {
        LawRules law = applicableLaw(source);
        return law != null && law.key().equals(selection.lawRuleSetKey()) ? law : null;
    }

    NoticeRules noticeRules(EligibilitySource source, Selection selection) {
        if (!notice.matches(source) || !notice.noticeKey().equals(selection.noticeRuleSetKey())) {
            return null;
        }
        return notice;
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
        return new NoticeRules(LocalDate.parse(fields.getProperty("noticeDate")),
                fields.getProperty("noticeKey"), fields.getProperty("fingerprint"), fields.getProperty("region"),
                Integer.parseInt(fields.getProperty("localYears")),
                new DepositRule(fields.getProperty("depositSido"), new BigDecimal(fields.getProperty("depositAreaLimit")),
                        Long.parseLong(fields.getProperty("depositAmountWon"))),
                new AccountPeriodRule(fields.getProperty("accountType"), Integer.parseInt(fields.getProperty("accountMonths"))));
    }

    record LawRules(String key, LocalDate effectiveFrom, LocalDate effectiveThrough, int adultAge) {
        LawRules {
            if (effectiveFrom.isAfter(effectiveThrough)) {
                throw new IllegalArgumentException("법령 시행일이 종료일보다 늦습니다: " + key);
            }
        }

        boolean matches(LocalDate date) {
            return !date.isBefore(effectiveFrom) && !date.isAfter(effectiveThrough);
        }
    }

    record DepositRule(String sido, BigDecimal maxAreaInclusive, long minimumWon) {
        boolean appliesTo(String residenceSido, BigDecimal area) {
            return sido.equals(residenceSido) && area.compareTo(maxAreaInclusive) <= 0;
        }

        boolean isSatisfiedBy(long recognizedWon) {
            return recognizedWon >= minimumWon;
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

    record NoticeRules(LocalDate noticeDate, String noticeKey, String fingerprint, String region,
                       int localYears, DepositRule deposit, AccountPeriodRule accountPeriod) {
        boolean matches(EligibilitySource source) {
            return noticeDate.equals(source.noticeDate()) && fingerprint.equals(source.noticeFingerprint())
                    && region.equals(source.region());
        }
    }

    /** 실제 적용한 집합이 없으면 해당 키는 null입니다. */
    public record Selection(String lawRuleSetKey, String noticeRuleSetKey) { }
}
