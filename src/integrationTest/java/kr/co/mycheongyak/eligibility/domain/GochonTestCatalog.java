package kr.co.mycheongyak.eligibility.domain;

import java.time.LocalDate;
import java.util.List;

/** #215 민영으로 가정해 재수집한 고촌 15차의 저장 근거를 테스트 인스턴스에만 등록한다. */
public final class GochonTestCatalog {
    private GochonTestCatalog() { }

    public static RuleSetCatalog create(long revision, String fingerprint) {
        var notice = new RuleSetCatalog.OptionalNoticeRules(
                "NOTICE:2026940275:REMAIN-OPTIONAL@v1", "2026940275",
                "https://www.applyhome.co.kr/ai/aia/selectAPTRemndrLttotPblancDetailView.do"
                        + "?houseManageNo=2026940275&pblancNo=2026940275",
                LocalDate.of(2026, 12, 21), revision, fingerprint, "LAW:HSR:MOLIT-1635");
        return new RuleSetCatalog(List.of(notice));
    }
}
