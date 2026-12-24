import type { GuestAnswers, Profile, SubscriptionAnswer } from '../api/types';
import { isFamilyEnabled, isUnbornEnabled } from '../config/runtime';

/** 태아 수 동의 안내의 보유 기간입니다. 비회원이 답하는 화면은 모두 같은 기간을 알립니다. */
export const guestUnbornRetention =
  '이 브라우저의 임시 답변으로, 처음 저장한 때부터 7일 동안 보관합니다. 계정으로 옮기면 직접 지우거나 탈퇴할 때까지 보관합니다.';

export function needsDepositAgain(account: SubscriptionAnswer | undefined): boolean {
  if (!account || account.hasAccount === false || account.type === 'NONE') return false;
  return account.recognizedAmountWon != null && account.depositWon == null;
}

export const depositAgainReason =
  '청약통장에 인정된 납입 금액과 예치금은 다를 수 있습니다. 예치금 조건을 확인하려면 예치금을 입력해 주세요.';

const familyAnswers = [
  'spouse',
  'household',
  'childCount',
  'householdSize',
  'householdOwnedHomeCount',
  'householdMembersComplete',
] as const;
const isFamilyHome = ({
  ownerRole,
  ownerMemberKey,
  householdMemberIndex,
}: NonNullable<GuestAnswers['ownedHomes']>[number]) =>
  ownerRole !== 'APPLICANT' || ownerMemberKey != null || householdMemberIndex != null;

export const hasFamilyAnswers = (answers: GuestAnswers) =>
  familyAnswers.some((name) => answers[name] != null) ||
  (answers.ownedHomes?.some(isFamilyHome) ?? false);

/**
 * 지금 받지 않는 항목을 뺍니다. 하나라도 있으면 서버가 저장 전체를 거절하기 때문입니다. 가족 명의가 섞인
 * 주택 목록은 일부만 남기면 "주택 없음"으로 읽힐 수 있어 통째로 뺍니다.
 */
export function withoutClosedAnswers(answers: GuestAnswers): GuestAnswers {
  const next = { ...answers };
  if (!isUnbornEnabled()) delete next.unbornChildCount;
  if (!isFamilyEnabled()) {
    for (const name of familyAnswers) delete next[name];
    delete next.applyingWith;
    if (next.ownedHomes?.some(isFamilyHome)) {
      delete next.ownedHomes;
      delete next.ownedHomesComplete;
    }
  }
  return next;
}

/** 첫 화면이 저장한 답변은 통장 종류만 있습니다. 회원 화면과 같은 입력란에 보이도록 보유 여부를 채웁니다. */
function withAccountOwnership(account: SubscriptionAnswer | undefined) {
  return account?.type && account.hasAccount == null
    ? { ...account, hasAccount: account.type !== 'NONE' }
    : account;
}

/** 저장한 답변을 회원 청약 정보와 같은 모양으로 읽습니다. */
export function toProfile(answers: GuestAnswers): Profile {
  const { subscriptionAccount, spouse, ...rest } = withoutClosedAnswers(answers);
  return {
    ...rest,
    ...(subscriptionAccount && { subscriptionAccount: withAccountOwnership(subscriptionAccount) }),
    ...(spouse && {
      spouse: {
        ...spouse,
        ...(spouse.subscriptionAccount && {
          subscriptionAccount: withAccountOwnership(spouse.subscriptionAccount),
        }),
      },
    }),
  };
}

type Spouse = NonNullable<GuestAnswers['spouse']>;
export type ConfirmedOn = Exclude<
  keyof NonNullable<GuestAnswers['factConfirmationDates']>,
  'incomeReferenceYear' | 'assetReferenceYear'
>;
/** 확인일이 "이날 기준으로 맞다"고 말하는 답변입니다. */
const confirmedFacts: Record<ConfirmedOn, [(keyof GuestAnswers)[], (keyof Spouse)[]]> = {
  subscriptionConfirmedOn: [
    ['subscriptionAccount', 'residence'],
    ['subscriptionAccount', 'residence'],
  ],
  householdConfirmedOn: [
    [
      'applyingWith',
      'birthDate',
      'maritalStatus',
      'marriagePlannedOn',
      'isHouseholder',
      'householdSize',
      'childCount',
      'isSingleParentHousehold',
      'householdMembersComplete',
      'household',
    ],
    ['birthDate', 'marriedOn', 'isHouseholder', 'sameResidentRegisterAsApplicant'],
  ],
  housingConfirmedOn: [
    [
      'ownsHome',
      'ownedHomePreviously',
      'disposedHomeOn',
      'hasWinningHistory',
      'winningHistory',
      'hasDisqualifiedWinCancellation',
      'disqualifiedWonOn',
      'householdOwnedHomeCount',
      'ownedHomes',
      'household',
    ],
    [
      'ownsHome',
      'ownedHomePreviously',
      'disposedHomeOn',
      'hasWinningHistory',
      'winningHistory',
      'hasDisqualifiedWinCancellation',
      'disqualifiedWonOn',
    ],
  ],
  incomeAssetConfirmedOn: [
    [
      'monthlyApplicantIncomeWon',
      'monthlyHouseholdIncomeWon',
      'householdAssetsWon',
      'realEstateAssetsWon',
      'carValueWon',
      'dualIncome',
      'paidIncomeTaxForFiveYears',
    ],
    ['monthlyIncomeWon', 'paidIncomeTaxForFiveYears'],
  ],
};

/** 미입력은 null·생략·빈 목록으로 나타날 수 있어 같은 값으로 봅니다. 0과 "아니요"는 답변입니다. */
function comparable(value: unknown): unknown {
  if (Array.isArray(value)) return value.length ? value.map(comparable) : undefined;
  if (typeof value !== 'object' || value === null) return value ?? undefined;
  const entries = Object.entries(value)
    .map(([name, child]) => [name, comparable(child)] as const)
    .filter(([, child]) => child !== undefined)
    .sort(([a], [b]) => (a < b ? -1 : 1));
  return entries.length ? Object.fromEntries(entries) : undefined;
}
const differs = (before: unknown, after: unknown) =>
  JSON.stringify(comparable(before)) !== JSON.stringify(comparable(after));

/**
 * 저장할 비회원 답변입니다. 답을 바꾸고 다시 확인하지 않았으면 전에 남긴 확인일을 비웁니다. 회원 저장은 서버가
 * 비우지만 임시 답변은 보낸 그대로 저장되므로, 그대로 두면 바뀐 답이 전에 확인한 답으로 남습니다.
 */
export function guestRequest(
  before: GuestAnswers,
  after: GuestAnswers,
  confirmed?: ConfirmedOn,
): GuestAnswers {
  const next = withoutClosedAnswers(after);
  const dates = { ...next.factConfirmationDates };
  for (const [name, [own, spouse]] of Object.entries(confirmedFacts) as [
    ConfirmedOn,
    [(keyof GuestAnswers)[], (keyof Spouse)[]],
  ][]) {
    const changed =
      own.some((field) => differs(before[field], next[field])) ||
      spouse.some((field) => differs(before.spouse?.[field], next.spouse?.[field])) ||
      // 동의를 철회해 태아 수만 지우는 것은 가구 답변을 바꾼 것이 아닙니다.
      (name === 'householdConfirmedOn' &&
        next.unbornChildCount != null &&
        next.unbornChildCount !== before.unbornChildCount);
    if (changed && name !== confirmed) delete dates[name];
  }
  if (Object.keys(dates).length) next.factConfirmationDates = dates;
  else delete next.factConfirmationDates;
  return next;
}
