package kr.co.mycheongyak.eligibility.domain;

import kr.co.mycheongyak.housing.application.EligibilitySource;

/** 문래의 예치금·가입기간 조건을 복사한 가상의 비규제 공고비율 사례다. */
public final class GeneralNoticeFixture {
    private GeneralNoticeFixture() { }

    public static RuleSetCatalog nonRegulated(EligibilitySource source) {
        var catalog = new RuleSetCatalog();
        var base = catalog.verifiedNotice(source, catalog.select(source));
        return new RuleSetCatalog(new RuleSetCatalog.NoticeRules(base.noticeDate(), "test:non-regulated",
                base.fingerprints(), base.region(), base.localYears(), base.residence(), base.deposit(),
                base.accountPeriod(),
                base.priceYear(), null, null));
    }
}
