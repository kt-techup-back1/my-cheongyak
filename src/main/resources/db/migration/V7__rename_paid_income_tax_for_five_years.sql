-- #242: 소득세 5개년 납부 답변의 컬럼 이름을 API(paidIncomeTaxForFiveYears)와 맞춥니다. 저장된 값은 바뀌지 않습니다.
ALTER TABLE member_profile RENAME COLUMN paid_income_tax_five_years TO paid_income_tax_for_five_years;
ALTER TABLE member_profile_spouse RENAME COLUMN paid_income_tax_five_years TO paid_income_tax_for_five_years;
