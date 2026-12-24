import type { GuestAnswers } from '../../shared/api/types';
import { isUnbornEnabled } from '../../shared/config/runtime';
import { pad2 } from '../../shared/lib/format';

export interface DateParts {
  year: string;
  month: string;
  day: string;
}

/** 빈 문자열은 "나중에 입력", 'null'은 "정확히 모름"입니다. 서버에는 각각 생략과 null로 보냅니다. */
export interface ProfileValues {
  birthDate: DateParts;
  sidoCode: string;
  sidoSince: DateParts;
  overseasStayExceeded: string;
  /** 따로 동의하고 고른 태아 수입니다. 빈 문자열은 0명이 아니라 답하지 않은 것입니다. */
  unbornChildCount: string;
  accountType: string;
  qualifyingJoinedOn: DateParts;
  /** 만 원 단위 입력값 */
  recognizedAmount: string;
}

export const emptyDate: DateParts = { year: '', month: '', day: '' };
export const emptyProfile: ProfileValues = {
  birthDate: emptyDate,
  sidoCode: '',
  sidoSince: emptyDate,
  overseasStayExceeded: '',
  unbornChildCount: '',
  accountType: '',
  qualifyingJoinedOn: emptyDate,
  recognizedAmount: '',
};

const WON_PER_MAN = 10_000;

export const isEmptyDate = ({ year, month, day }: DateParts) => !year && !month && !day;

/** 달력에 있는 날짜만 돌려줍니다. */
export function toIsoDate({ year, month, day }: DateParts): string | null {
  if (year.length !== 4 || Number(year) < 1900 || !month || !day) return null;
  const iso = `${year}-${pad2(Number(month))}-${pad2(Number(day))}`;
  const parsed = new Date(iso);
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === iso ? iso : null;
}

export function toDateParts(iso: string | null | undefined): DateParts {
  const [year = '', month = '', day = ''] = iso?.split('-') ?? [];
  return { year, month, day };
}

export const hasSido = (sidoCode: string) => ['11', '41'].includes(sidoCode);
export const asksSubscriptionDetails = (accountType: string) => accountType !== 'NONE';

const known = <T extends string>(value: string) => (value === 'null' ? null : (value as T));

type Account = NonNullable<GuestAnswers['subscriptionAccount']>;
type ResidenceAnswer = NonNullable<GuestAnswers['residence']>;

/** 입력한 항목만 담습니다. 모두 비어 있으면 null입니다. */
export function toAnswers(values: ProfileValues): GuestAnswers | null {
  const answers: GuestAnswers = {};
  const birthDate = toIsoDate(values.birthDate);
  if (birthDate) answers.birthDate = birthDate;

  const residence: ResidenceAnswer = {};
  const since = toIsoDate(values.sidoSince);
  if (values.sidoCode) residence.current = { sidoCode: known(values.sidoCode) };
  if (values.overseasStayExceeded) {
    residence.overseasStayExceeded = known<'YES' | 'NO'>(values.overseasStayExceeded);
  }
  if (since && hasSido(values.sidoCode)) {
    residence.continuousSince = [{ level: 'SIDO', regionCode: values.sidoCode, since }];
  }
  if (Object.keys(residence).length) answers.residence = residence;

  if (isUnbornEnabled() && values.unbornChildCount !== '') {
    answers.unbornChildCount = Number(values.unbornChildCount);
  }

  const account: Account = {};
  if (values.accountType) {
    account.type = known<NonNullable<Account['type']>>(values.accountType);
  }
  if (asksSubscriptionDetails(values.accountType)) {
    const joinedOn = toIsoDate(values.qualifyingJoinedOn);
    if (joinedOn) account.qualifyingJoinedOn = joinedOn;
    if (values.recognizedAmount !== '') {
      account.recognizedAmountWon = Math.round(Number(values.recognizedAmount) * WON_PER_MAN);
    }
  }
  if (Object.keys(account).length) answers.subscriptionAccount = account;
  return Object.keys(answers).length ? answers : null;
}

const choice = (value: string | null | undefined) => (value === null ? 'null' : (value ?? ''));

export function fromAnswers({
  birthDate,
  residence,
  unbornChildCount,
  subscriptionAccount,
}: GuestAnswers): ProfileValues {
  const sidoCode = residence?.current?.sidoCode;
  const since = residence?.continuousSince?.find(
    ({ level, regionCode }) => level === 'SIDO' && regionCode === sidoCode,
  )?.since;
  const amount = subscriptionAccount?.recognizedAmountWon;
  return {
    birthDate: toDateParts(birthDate),
    sidoCode: choice(sidoCode),
    sidoSince: toDateParts(since),
    overseasStayExceeded: choice(residence?.overseasStayExceeded),
    unbornChildCount: unbornChildCount == null ? '' : String(unbornChildCount),
    accountType: choice(subscriptionAccount?.type),
    qualifyingJoinedOn: toDateParts(subscriptionAccount?.qualifyingJoinedOn),
    recognizedAmount: amount == null ? '' : String(Math.round(amount / WON_PER_MAN)),
  };
}

export const demoProfile: ProfileValues = {
  birthDate: toDateParts('2000-04-01'),
  sidoCode: '11',
  sidoSince: toDateParts('2020-01-01'),
  overseasStayExceeded: 'NO',
  unbornChildCount: '',
  accountType: 'HOUSING_SUBSCRIPTION_SAVINGS',
  qualifyingJoinedOn: toDateParts('2019-03-15'),
  recognizedAmount: '300',
};
