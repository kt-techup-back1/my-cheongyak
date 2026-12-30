import { afterEach, expect, it } from 'vitest';
import type { ConditionCheck, Profile } from '../../shared/api/types';
import { questionFor } from './profile-question';

const unanswered = (conditionCode: string, status: ConditionCheck['status'] = 'NOT_ANSWERED') =>
  ({ conditionCode, status, label: '조건' }) as ConditionCheck;
const ask = (code: string, profile: Profile, applicant: 'SELF' | 'SPOUSE' = 'SELF') =>
  questionFor(unanswered(code), applicant, profile);

afterEach(() => {
  delete document.documentElement.dataset.unborn;
});

it('조건마다 비어 있는 첫 질문으로 보낸다', () => {
  expect(ask('APPLICATION_RESIDENCE', {})).toEqual({ section: 'basic', question: 'sidoCode' });
  expect(ask('APPLICATION_RESIDENCE', { residence: { current: { sidoCode: '11' } } })).toEqual({
    section: 'basic',
    question: 'overseasStayExceeded',
  });
  expect(
    ask('HOUSEHOLD_HOMELESS', {
      ownsHome: false,
      ownedHomePreviously: false,
      householdOwnedHomeCount: 0,
    }),
  ).toEqual({ section: 'household', question: 'maritalStatus' });
});

it('0과 아니요는 답한 것으로 본다', () => {
  expect(ask('SUBSCRIPTION_ACCOUNT_AMOUNT', { subscriptionAccount: { depositWon: 0 } })).toEqual({
    section: 'basic',
    question: 'confirmation',
  });
});

it('답은 있고 확인일만 없으면 그 묶음의 확인으로 보낸다', () => {
  // 세대주 질문은 기본 정보에 있지만 서버는 가구 묶음의 확인일로 판단합니다.
  expect(ask('HOUSEHOLDER', { isHouseholder: true })).toEqual({
    section: 'household',
    question: 'confirmation',
  });
});

it('모두 답했는데도 판단하지 못했으면 관련 질문을 다시 보게 한다', () => {
  const profile = {
    isHouseholder: true,
    factConfirmationDates: { householdConfirmedOn: '2026-12-23' },
  };
  expect(ask('HOUSEHOLDER', profile)).toEqual({ section: 'basic', question: 'isHouseholder' });
});

it('기혼이면 배우자의 이력도 묻고, 배우자 명의면 배우자 답변을 본다', () => {
  expect(ask('NO_RECENT_WIN', { hasWinningHistory: false, maritalStatus: 'MARRIED' })).toEqual({
    section: 'spouse',
    question: 'spouse.hasWinningHistory',
  });
  expect(ask('MINIMUM_ADULT_AGE', { birthDate: '1990-01-01' }, 'SPOUSE')).toEqual({
    section: 'spouse',
    question: 'spouse.birthDate',
  });
});

it('답변 문제가 아니거나 모르는 조건이면 보내지 않는다', () => {
  expect(questionFor(unanswered('HOUSEHOLDER', 'UNKNOWN'), 'SELF', {})).toBeUndefined();
  expect(ask('SOMETHING_NEW', {})).toBeUndefined();
});

it('태아 수는 받는 환경에서, 다른 답을 모두 채운 뒤에만 묻는다', () => {
  const profile: Profile = {
    maritalStatus: 'MARRIED',
    householdMembersComplete: true,
    factConfirmationDates: { householdConfirmedOn: '2026-12-23' },
  };
  const unborn = { section: 'household', question: 'unbornChildCount' };
  expect(ask('SP-NEW', profile)).not.toEqual(unborn);

  document.documentElement.dataset.unborn = 'on';
  expect(ask('SP-NEW', profile)).toEqual(unborn);
  expect(ask('SP-NEW', { ...profile, factConfirmationDates: {} })?.question).toBe('confirmation');
  expect(ask('SP-NEW', { ...profile, unbornChildCount: 0 })).not.toEqual(unborn);
  expect(ask('SP-ELDER', profile)).not.toEqual(unborn);
});

it('국내 체류 조건과 혼인 예정자의 신혼부부 조건도 맞는 질문으로 보낸다', () => {
  expect(ask('DOMESTIC_RESIDENCE', {})).toEqual({
    section: 'basic',
    question: 'overseasStayExceeded',
  });
  expect(ask('DOMESTIC_RESIDENCE', { residence: { overseasStayExceeded: 'YES' } })).toEqual({
    section: 'basic',
    question: 'currentlyInKorea',
  });
  expect(ask('DOMESTIC_RESIDENCE', { residence: { overseasStayExceeded: 'NO' } })).toEqual({
    section: 'basic',
    question: 'currentlyInKorea',
  });
  expect(
    ask('DOMESTIC_RESIDENCE', { spouse: { residence: { overseasStayExceeded: 'NO' } } }, 'SPOUSE'),
  ).toEqual({
    section: 'spouse',
    question: 'spouse.currentlyInKorea',
  });
  expect(
    ask('DOMESTIC_RESIDENCE', {
      residence: { overseasStayExceeded: 'YES', currentlyInKorea: true },
    }),
  ).toEqual({ section: 'basic', question: 'confirmation' });
  expect(ask('SP-MARRY', { maritalStatus: 'PRE_MARRIED' })).toEqual({
    section: 'household',
    question: 'marriagePlannedOn',
  });
  expect(
    ask('SP-MARRY', { maritalStatus: 'PRE_MARRIED', marriagePlannedOn: '2027-05-01' }),
  ).toEqual({ section: 'household', question: 'confirmation' });
});
