package kr.co.mycheongyak.eligibility.domain;

import java.time.LocalDate;
import java.util.List;

/** 천왕역 12차의 가상 저장 이력은 테스트에서만 등록한다. */
public final class PostTestCatalog {
    private PostTestCatalog() { }

    public static RuleSetCatalog cheonwang(RuleSetCatalog.PostRewinning policy, long revision) {
        return cheonwang(policy, revision, "fixture:2026910314");
    }

    public static RuleSetCatalog cheonwang(RuleSetCatalog.PostRewinning policy, long revision, String fingerprint) {
        var notice = new RuleSetCatalog.PostNoticeRules("NOTICE:2026910314:REMAIN-POST@v1", "2026910314",
                "https://www.applyhome.co.kr/ai/aia/selectAPTRemndrLttotPblancDetailView.do"
                        + "?houseManageNo=2026910314&pblancNo=2026910314",
                LocalDate.of(2026, 12, 10), revision, fingerprint, "LAW:HSR:MOLIT-1635", policy);
        return new RuleSetCatalog(List.of(), List.of(notice));
    }
}
