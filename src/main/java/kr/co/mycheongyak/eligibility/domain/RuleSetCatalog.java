package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Properties;

/** 공고 기준일과 검증 범위에 맞는 규칙을 선택합니다. */
@Component
public class RuleSetCatalog {
    private static final NoticeRules MUNRAE = loadMunrae();

    public Selection select(EligibilitySource source) {
        if (supports(source) && hasNoticeEvidence(source) && MUNRAE.law().matches(source)) {
            return new Selection(MUNRAE.law().key(), MUNRAE.matches(source) ? MUNRAE.noticeKey() : null);
        }
        return new Selection(null, null);
    }

    static boolean supports(EligibilitySource source) {
        // TODO(박상민, #215): recruitment()의 잔여세대 유형별로 검증된 공고 근거가 있을 때만 판정 대상으로 넓힙니다.
        return "PRIVATE".equals(source.housingClassification()) && "GENERAL".equals(source.supplyType());
    }

    static boolean hasNoticeEvidence(EligibilitySource source) {
        return "ACTIVE".equals(source.sourceStatus()) && source.noticeDate() != null
                && source.officialUrl() != null && !source.officialUrl().isBlank();
    }

    static LawRules lawRules(EligibilitySource source, Selection selection) {
        LawRules law = MUNRAE.law();
        return law.matches(source) && law.key().equals(selection.lawRuleSetKey()) ? law : null;
    }

    static NoticeRules noticeRules(EligibilitySource source, Selection selection) {
        if (!MUNRAE.matches(source) || !MUNRAE.noticeKey().equals(selection.noticeRuleSetKey())) {
            return null;
        }
        return MUNRAE;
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
        LawRules law = new LawRules(fields.getProperty("lawKey"), LocalDate.parse(fields.getProperty("noticeDate")),
                Integer.parseInt(fields.getProperty("adultAge")));
        return new NoticeRules(law, fields.getProperty("noticeKey"), fields.getProperty("fingerprint"),
                Integer.parseInt(fields.getProperty("localYears")),
                new BigDecimal(fields.getProperty("depositAreaLimit")), Long.parseLong(fields.getProperty("seoulDeposit")),
                fields.getProperty("accountType"), Integer.parseInt(fields.getProperty("accountMonths")));
    }

    record LawRules(String key, LocalDate verifiedDate, int adultAge) {
        boolean matches(EligibilitySource source) {
            // TODO(박상민, #122): 확인한 하루 대신 법령 시행 시작일~종료일 안의 공고일인지로 선택합니다.
            return verifiedDate.equals(source.noticeDate());
        }
    }

    record NoticeRules(LawRules law, String noticeKey, String fingerprint, int localYears,
                       BigDecimal depositAreaLimit, long seoulDeposit, String accountType,
                       int accountMonths) {
        boolean matches(EligibilitySource source) {
            return law.matches(source) && fingerprint.equals(source.noticeFingerprint())
                    && "SEOUL".equals(source.region());
        }
    }

    /** 실제 적용한 집합이 없으면 해당 키는 null입니다. */
    public record Selection(String lawRuleSetKey, String noticeRuleSetKey) { }
}
