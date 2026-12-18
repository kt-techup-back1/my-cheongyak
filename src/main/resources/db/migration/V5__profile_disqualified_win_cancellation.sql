-- #252: 기존 회원의 미응답은 NULL로 유지합니다.
-- PostgreSQL CHECK는 UNKNOWN도 통과시키므로 날짜가 있으면 이력이 반드시 TRUE인지 검사합니다.
ALTER TABLE member_profile
    ADD COLUMN has_disqualified_win_cancellation boolean,
    ADD COLUMN disqualified_won_on date,
    ADD CONSTRAINT member_profile_disqualified_win_date_check
        CHECK (disqualified_won_on IS NULL OR has_disqualified_win_cancellation IS TRUE);

ALTER TABLE member_profile_spouse
    ADD COLUMN has_disqualified_win_cancellation boolean,
    ADD COLUMN disqualified_won_on date,
    ADD CONSTRAINT member_profile_spouse_disqualified_win_date_check
        CHECK (disqualified_won_on IS NULL OR has_disqualified_win_cancellation IS TRUE);
