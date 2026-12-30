import type { GuestAnswers } from '../../shared/api/types';
import { isUnbornEnabled } from '../../shared/config/runtime';
import { guestRequest } from '../../shared/domain/guest-answers';
import { pad2, todayInSeoul } from '../../shared/lib/format';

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
  deposit: string;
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
  deposit: '',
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

/** 생년월일·거주 시작일·통장 가입일처럼 지난 날짜를 묻는 답의 문제입니다. 비었거나 맞으면 빈 문자열입니다. */
export function pastDateProblem(value: DateParts): string {
  if (isEmptyDate(value)) return '';
  const iso = toIsoDate(value);
  if (!iso) return '연·월·일을 올바르게 입력해 주세요.';
  return iso > todayInSeoul() ? '오늘이나 그 이전 날짜를 입력해 주세요.' : '';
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
    if (values.deposit !== '') {
      account.depositWon = Math.round(Number(values.deposit) * WON_PER_MAN);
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
  const amount = subscriptionAccount?.depositWon;
  return {
    birthDate: toDateParts(birthDate),
    sidoCode: choice(sidoCode),
    sidoSince: toDateParts(since),
    overseasStayExceeded: choice(residence?.overseasStayExceeded),
    unbornChildCount: unbornChildCount == null ? '' : String(unbornChildCount),
    accountType:
      subscriptionAccount?.hasAccount === false ? 'NONE' : choice(subscriptionAccount?.type),
    qualifyingJoinedOn: toDateParts(subscriptionAccount?.qualifyingJoinedOn),
    deposit: amount == null ? '' : String(Math.round(amount / WON_PER_MAN)),
  };
}

const withoutEmpty = <T extends object>(answers: T): T =>
  Object.fromEntries(Object.entries(answers).filter(([, value]) => value !== undefined)) as T;

function mergeResidence(stored: ResidenceAnswer, next: ResidenceAnswer): ResidenceAnswer {
  const sidoCode = next.current?.sidoCode;
  const moved = stored.current?.sidoCode !== sidoCode;
  const kept = moved
    ? []
    : (stored.continuousSince ?? []).filter(
        ({ level }) => !hasSido(sidoCode ?? '') || level !== 'SIDO',
      );
  const periods = [...(next.continuousSince ?? []), ...kept];
  return withoutEmpty({
    ...stored,
    current: moved ? next.current : stored.current,
    continuousSince: periods.length ? periods : undefined,
    overseasStayExceeded: next.overseasStayExceeded,
    ...(next.overseasStayExceeded !== 'YES' && {
      overseasStayBusinessExempt: undefined,
      currentlyInKorea: undefined,
    }),
  });
}

function mergeAccount(stored: Account, next: Account, depositKept: boolean): Account {
  if (next.type === 'NONE') return next;
  return withoutEmpty({
    ...stored,
    ...(stored.type !== next.type && { hasAccount: undefined }),
    type: next.type,
    qualifyingJoinedOn: next.qualifyingJoinedOn,
    // 화면은 만 원 단위로 반올림해 보여 주므로, 고치지 않은 금액은 저장된 값을 지킵니다.
    depositWon: depositKept ? stored.depositWon : next.depositWon,
  });
}

/**
 * 이 화면이 묻는 답만 바꾸고, 추가 정보에서 답한 가구·주택·소득 같은 나머지 답변은 지킵니다. confirmed는
 * 통장·거주 답변을 오늘 기준으로 확인했다는 뜻이며, 그 답변이 있을 때만 확인일을 남깁니다.
 */
export function mergeAnswers(
  stored: GuestAnswers,
  values: ProfileValues,
  confirmed = false,
): GuestAnswers {
  const next = toAnswers(values) ?? {};
  const residence = mergeResidence(stored.residence ?? {}, next.residence ?? {});
  const account = mergeAccount(
    stored.subscriptionAccount ?? {},
    next.subscriptionAccount ?? {},
    values.deposit === fromAnswers(stored).deposit,
  );
  const dated = confirmed && (Object.keys(residence).length > 0 || Object.keys(account).length > 0);
  return guestRequest(
    stored,
    withoutEmpty({
      ...stored,
      birthDate: next.birthDate,
      unbornChildCount: next.unbornChildCount,
      residence: Object.keys(residence).length ? residence : undefined,
      subscriptionAccount: Object.keys(account).length ? account : undefined,
      ...(dated && {
        factConfirmationDates: {
          ...stored.factConfirmationDates,
          subscriptionConfirmedOn: todayInSeoul(),
        },
      }),
    }),
    dated ? 'subscriptionConfirmedOn' : undefined,
  );
}

export const demoProfile: ProfileValues = {
  birthDate: toDateParts('2000-04-01'),
  sidoCode: '11',
  sidoSince: toDateParts('2020-01-01'),
  overseasStayExceeded: 'NO',
  unbornChildCount: '',
  accountType: 'HOUSING_SUBSCRIPTION_SAVINGS',
  qualifyingJoinedOn: toDateParts('2019-03-15'),
  deposit: '300',
};
