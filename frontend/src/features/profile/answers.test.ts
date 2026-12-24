import { afterEach, expect, it } from 'vitest';
import {
  demoProfile,
  emptyProfile,
  fromAnswers,
  toAnswers,
  toDateParts,
  toIsoDate,
} from './answers';
import { visibleQuestions } from './questions';

afterEach(() => {
  delete document.documentElement.dataset.unborn;
});

it('인정 금액을 만원으로 받아 원으로 보내고, 0원도 답변으로 남긴다', () => {
  const amount = (recognizedAmount: string) =>
    toAnswers({ ...emptyProfile, recognizedAmount })?.subscriptionAccount;
  expect(amount('300')).toEqual({ recognizedAmountWon: 3_000_000 });
  expect(amount('0')).toEqual({ recognizedAmountWon: 0 });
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
