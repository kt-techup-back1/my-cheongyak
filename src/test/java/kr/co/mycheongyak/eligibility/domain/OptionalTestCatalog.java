package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;

import java.util.List;

/** 수집 표본과 구분한 테스트용 버전에만 임의공급 신청자격 근거를 등록한다. */
public final class OptionalTestCatalog {
    private OptionalTestCatalog() {
    }

    public static RuleSetCatalog registered(EligibilitySource source, String number, String key, String lawKey) {
        var notice = new RuleSetCatalog.OptionalNoticeRules(key, number, source.officialUrl(), source.noticeDate(),
                source.revision(), source.noticeFingerprint(), lawKey);
        return new RuleSetCatalog(List.of(notice));
    }
}
