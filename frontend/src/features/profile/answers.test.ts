import { afterEach, expect, it } from 'vitest';
import {
  demoProfile,
  emptyProfile,
  fromAnswers,
  mergeAnswers,
  toAnswers,
  toDateParts,
  toIsoDate,
} from './answers';
import type { GuestAnswers } from '../../shared/api/types';
import { visibleQuestions } from './questions';

afterEach(() => {
  delete document.documentElement.dataset.unborn;
  delete document.documentElement.dataset.family;
});

it('인정 금액을 만원으로 받아 원으로 보내고, 0원도 답변으로 남긴다', () => {
  const amount = (deposit: string) => toAnswers({ ...emptyProfile, deposit })?.subscriptionAccount;
  expect(amount('300')).toEqual({ depositWon: 3_000_000 });
  expect(amount('0')).toEqual({ depositWon: 0 });
});

it('나중에 입력은 생략하고, 정확히 모름은 null로 보낸다', () => {
  expect(toAnswers(emptyProfile)).toBeNull();
  expect(
    toAnswers({
      ...emptyProfile,
      sidoCode: 'null',
      overseasStayExceeded: 'null',
      accountType: 'null',
    }),
  ).toEqual({
    residence: { current: { sidoCode: null }, overseasStayExceeded: null },
    subscriptionAccount: { type: null },
  });
});

it('통장이 없으면 가입일과 금액을 보내지 않는다', () => {
  expect(toAnswers({ ...demoProfile, accountType: 'NONE' })?.subscriptionAccount).toEqual({
    type: 'NONE',
  });
});

it('저장한 답변을 다시 불러와도 같은 답변이 된다', () => {
  const answers = toAnswers(demoProfile);
  expect(answers && toAnswers(fromAnswers(answers))).toEqual(answers);
});

it('달력에 없는 날짜는 답변으로 보내지 않는다', () => {
  expect(toIsoDate({ year: '2026', month: '2', day: '29' })).toBeNull();
  expect(toIsoDate({ year: '2024', month: '2', day: '29' })).toBe('2024-02-29');
  expect(toIsoDate({ year: '26', month: '2', day: '1' })).toBeNull();
  expect(toDateParts(null)).toEqual({ year: '', month: '', day: '' });
});

it('앞선 답변에 필요한 질문만 묻는다', () => {
  const names = (sidoCode: string, accountType: string) =>
    visibleQuestions({ sidoCode, accountType }).map(({ name }) => name);
  expect(names('', '')).toHaveLength(6);
  expect(names('11', '')).toContain('sidoSince');
  expect(names('null', 'NONE')).toEqual([
    'birthDate',
    'sidoCode',
    'overseasStayExceeded',
    'accountType',
  ]);
});

it('태아 수는 받는 환경에서만 묻고 보내며, 답하지 않으면 0명으로 바꾸지 않는다', () => {
  const asked = () =>
    visibleQuestions({ sidoCode: '', accountType: '' }).some(
      ({ name }) => name === 'unbornChildCount',
    );
  const answered = { ...emptyProfile, unbornChildCount: '0' };
  expect(asked()).toBe(false);
  expect(toAnswers(answered)).toBeNull();

  document.documentElement.dataset.unborn = 'on';
  expect(asked()).toBe(true);
  expect(toAnswers(answered)).toEqual({ unbornChildCount: 0 });
  expect(toAnswers(emptyProfile)).toBeNull();
  expect(fromAnswers({ unbornChildCount: 0 }).unbornChildCount).toBe('0');
  expect(fromAnswers({ unbornChildCount: null }).unbornChildCount).toBe('');
});

const extended: GuestAnswers = {
  birthDate: '1990-01-01',
  isHouseholder: true,
  maritalStatus: 'MARRIED',
  childCount: 1,
  residence: {
    current: { sidoCode: '41', sigunguCode: '41110' },
    overseasStayExceeded: 'YES',
    currentlyInKorea: true,
    continuousSince: [
      { level: 'SIDO', regionCode: '41', since: '2015-01-01' },
      { level: 'HOUSING_AREA', regionCode: '41110', since: '2020-01-01' },
    ],
  },
  subscriptionAccount: {
    hasAccount: true,
    type: 'HOUSING_SUBSCRIPTION_SAVINGS',
    openedOn: '2019-01-01',
    qualifyingJoinedOn: '2019-01-01',
    depositWon: 2_999_999,
    recognizedAmountWon: 1_000_000,
  },
  factConfirmationDates: {
    subscriptionConfirmedOn: '2026-01-02',
    householdConfirmedOn: '2026-01-02',
    housingConfirmedOn: '2026-01-02',
  },
};

it('이 화면이 묻지 않는 답변은 저장해도 그대로 둔다', () => {
  document.documentElement.dataset.family = 'on';
  const values = fromAnswers(extended);
  expect(mergeAnswers(extended, values)).toEqual(extended);

  const moved = mergeAnswers(extended, { ...values, sidoCode: '11', sidoSince: toDateParts(null) });
  // 다른 시·도로 바꾸면 앞 지역의 시·군·구와 거주 기간, 전에 남긴 통장·거주 확인일은 맞지 않습니다.
  expect(moved.residence).toEqual({
    current: { sidoCode: '11' },
    overseasStayExceeded: 'YES',
    currentlyInKorea: true,
  });
  expect(moved.factConfirmationDates).toEqual({
    householdConfirmedOn: '2026-01-02',
    housingConfirmedOn: '2026-01-02',
  });
  expect(moved).toMatchObject({ maritalStatus: 'MARRIED', childCount: 1, isHouseholder: true });
});

it('통장 종류를 바꾸면 보유 여부를 다시 정하고, 없다고 하면 통장 답변을 모두 지운다', () => {
  const values = fromAnswers(extended);
  const changed = mergeAnswers(extended, { ...values, accountType: 'SUBSCRIPTION_DEPOSIT' });
  expect(changed.subscriptionAccount).not.toHaveProperty('hasAccount');
  expect(changed.subscriptionAccount).toMatchObject({ type: 'SUBSCRIPTION_DEPOSIT' });
  expect(mergeAnswers(extended, { ...values, accountType: 'NONE' }).subscriptionAccount).toEqual({
    type: 'NONE',
  });
});

it('가족 정보를 받지 않는 환경에서는 전에 저장한 가족 답변을 빼고 보낸다', () => {
  const saved = mergeAnswers(extended, fromAnswers(extended));
  expect(saved).not.toHaveProperty('childCount');
  expect(saved).toMatchObject({ birthDate: '1990-01-01', isHouseholder: true });
});

it('기본 질문에서 인천광역시를 고를 수 있고 연속 거주 시작일은 묻지 않는다', () => {
  const sidoQuestion = visibleQuestions({ sidoCode: '', accountType: '' }).find(
    ({ name }) => name === 'sidoCode',
  );
  expect(sidoQuestion?.kind === 'choice' && sidoQuestion.options).toContainEqual([
    '28',
    '인천광역시',
  ]);
  expect(
    visibleQuestions({ sidoCode: '28', accountType: '' }).some(({ name }) => name === 'sidoSince'),
  ).toBe(false);
  expect(toAnswers({ ...emptyProfile, sidoCode: '28' })).toEqual({
    residence: { current: { sidoCode: '28' } },
  });

  const incheon: GuestAnswers = {
    residence: {
      current: { sidoCode: '28', sigunguCode: '28185' },
      overseasStayExceeded: 'NO',
    },
  };
  const restored = fromAnswers(incheon);
  expect(restored.sidoCode).toBe('28');
  expect(mergeAnswers(incheon, restored)).toEqual(incheon);
  expect(mergeAnswers(incheon, { ...restored, sidoCode: '11' }).residence).toEqual({
    current: { sidoCode: '11' },
    overseasStayExceeded: 'NO',
  });
});

it('해외 장기 체류가 NO여도 기본 질문 저장 시 현재 국내 거주 여부는 유지하고 생업 예외만 지운다', () => {
  const stored: GuestAnswers = {
    residence: {
      current: { sidoCode: '28', sigunguCode: '28185' },
      overseasStayExceeded: 'NO',
      currentlyInKorea: true,
      overseasStayBusinessExempt: true,
    },
  };
  expect(mergeAnswers(stored, fromAnswers(stored)).residence).toEqual({
    current: { sidoCode: '28', sigunguCode: '28185' },
    overseasStayExceeded: 'NO',
    currentlyInKorea: true,
  });
});
