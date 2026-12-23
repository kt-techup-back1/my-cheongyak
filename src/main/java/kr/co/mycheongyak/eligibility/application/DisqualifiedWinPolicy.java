package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;

import java.time.LocalDate;

/** 제58조제3항 수도권 1년 분기. 제54조의 세대 당첨 이력과 별도로 신청 명의자만 확인한다. */
record DisqualifiedWinPolicy(LocalDate notice, String url) {
    record History(Boolean hasDisqualifiedWinCancellation, LocalDate disqualifiedWonOn) { }

    record Answers(History self, History spouse) {
        private static final History UNANSWERED = new History(null, null);

        static Answers from(ProfileAnswersSnapshot profile) {
            var self = profile.applicant();
            var spouse = profile.spouse() == null ? null : profile.spouse().facts();
            return new Answers(
                    self == null ? UNANSWERED
                            : new History(self.hasDisqualifiedWinCancellation(), self.disqualifiedWonOn()),
                    spouse == null ? UNANSWERED
                            : new History(spouse.hasDisqualifiedWinCancellation(), spouse.disqualifiedWonOn()));
        }
    }

    ConditionCheck unavailable() {
        return result("UNKNOWN", "OUT_OF_INPUT_SCOPE", "청약홈에서 부적격 취소와 수도권 1년 선정 제한 여부를 확인하세요.");
    }

    ConditionCheck evaluate(ApplicantRole role, History self, History spouse, LocalDate housingConfirmedOn) {
        var history = role == ApplicantRole.SELF ? self : spouse;
        if (history != null && history.hasDisqualifiedWinCancellation() == null && history.disqualifiedWonOn() != null) {
            return result("UNKNOWN", "RULE_NOT_VERIFIED", "당첨일에 해당하는 부적격 취소 여부를 확인하세요.");
        }
        if (history == null || history.hasDisqualifiedWinCancellation() == null) {
            return result("NOT_ANSWERED", null, "신청 명의자의 부적격 당첨 취소 이력을 확인하세요.");
        }
        var won = history.disqualifiedWonOn();
        if (!history.hasDisqualifiedWinCancellation() && won == null) {
            boolean assumed = !notice.equals(housingConfirmedOn);
            return result("MET", null, assumed
                    ? "현재 답변을 기준으로 공고일에도 부적격 취소 이력이 없었던 것으로 추정합니다."
                    : "신청 명의자의 부적격 취소 이력이 없습니다.", assumed);
        }
        // #252는 취소 확정일을 받지 않아 다른 날 확인한 이력으로 공고일 당시 취소 여부를 확정할 수 없다.
        if (!notice.equals(housingConfirmedOn)) {
            return result("UNKNOWN", "RULE_NOT_VERIFIED", "모집공고일 당시의 부적격 취소 여부를 확인하세요.");
        }
        if (won == null) {
            return result("UNKNOWN", "RULE_NOT_VERIFIED", "가장 최근 부적격 취소 건의 당첨일을 확인하세요.");
        }
        if (!history.hasDisqualifiedWinCancellation() || won.isAfter(notice)) {
            return result("UNKNOWN", "RULE_NOT_VERIFIED", "공고일 기준 취소 이력과 당첨일을 다시 확인하세요.");
        }
        var anniversary = won.plusYears(1);
        if (notice.equals(anniversary)) {
            return result("UNKNOWN", "RULE_NOT_VERIFIED", "청약홈에서 제한 만료 경계를 확인하세요.");
        }
        return notice.isBefore(anniversary)
                ? result("NOT_MET", null, "신청 명의자의 부적격 당첨일부터 1년이 지나지 않았습니다.")
                : result("MET", null, "신청 명의자의 부적격 당첨일부터 1년이 지났습니다.");
    }

    private ConditionCheck result(String status, String cause, String message) {
        return result(status, cause, message, null);
    }

    private ConditionCheck result(String status, String cause, String message, Boolean assumed) {
        return new ConditionCheck("DISQUALIFIED_WIN", "부적격 당첨자 선정 제한", "APPLICATION",
                status, message, url, cause, assumed);
    }
}
