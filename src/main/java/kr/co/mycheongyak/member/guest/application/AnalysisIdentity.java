package kr.co.mycheongyak.member.guest.application;

/** 선택 인증이 있는 분석·조회에서 회원, 검증된 임시 입력, 익명 상태를 구분합니다. */
public sealed interface AnalysisIdentity {
    record Member(long memberId) implements AnalysisIdentity {
    }

    record Guest(GuestAnswers answers) implements AnalysisIdentity {
    }

    record Anonymous() implements AnalysisIdentity {
    }
}
