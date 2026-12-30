import type { ConditionCheck, EligibilityResult, Profile } from '../../shared/api/types';
import { isUnbornEnabled } from '../../shared/config/runtime';

type Section = 'basic' | 'household' | 'housing' | 'income' | 'spouse';
export interface Target {
  section: Section;
  /** 'confirmation'이면 묶음의 확인일 선택입니다. */
  question: string;
}
type Question = [section: Section, question: string, answer: unknown];
type Group = 'subscription' | 'household' | 'housing' | 'income';

/**
 * 서버는 답이 있어도 그 묶음의 확인일이 없으면 "답변 없음"으로 돌려줍니다(ReferenceDatePolicy).
 * 그래서 조건마다 필요한 질문을 순서대로 두고, 다 답했으면 확인일 선택으로 보냅니다.
 */
function requirements(code: string, applicant: EligibilityResult['applicant'], profile: Profile) {
  const { spouse, factConfirmationDates: dates } = profile;
  const byPartner = applicant === 'SPOUSE';
  const person = (byPartner ? spouse : profile) ?? {};
  const hasPartner =
    profile.maritalStatus === 'MARRIED' || profile.maritalStatus === 'PRE_MARRIED' || byPartner;

  /** 신청 명의자의 질문입니다. 배우자 명의면 배우자 정보의 같은 질문으로 갑니다. */
  const own = (section: Section, question: string, answer: unknown): Question =>
    byPartner ? ['spouse', `spouse.${question}`, answer] : [section, question, answer];
  const confirmed = (group: Group): Question => {
    const section = group === 'subscription' ? 'basic' : group;
    const date = {
      subscription: dates?.subscriptionConfirmedOn,
      household: dates?.householdConfirmedOn,
      housing: dates?.housingConfirmedOn,
      income: dates?.incomeAssetConfirmedOn,
    }[group];
    return [section, 'confirmation', date];
  };

  const { residence, subscriptionAccount: account } = person;
  const lived: Question[] = [
    own('basic', 'sidoCode', residence?.current?.sidoCode),
    own('basic', 'overseasStayExceeded', residence?.overseasStayExceeded),
    own('basic', 'sidoSince', residence?.continuousSince?.[0]?.since),
  ];
  const accountType = own('basic', 'accountType', account?.type);
  const family: Question[] = [
    ['household', 'maritalStatus', profile.maritalStatus],
    ['household', 'householdMembersComplete', profile.householdMembersComplete],
  ];
  const homes: Question[] = [
    ['housing', 'ownsHome', profile.ownsHome],
    ['housing', 'ownedHomePreviously', profile.ownedHomePreviously],
    ['housing', 'householdOwnedHomeCount', profile.householdOwnedHomeCount],
    ...family,
    ...(hasPartner
      ? ([
          ['spouse', 'spouse.ownsHome', spouse?.ownsHome],
          ['spouse', 'spouse.ownedHomePreviously', spouse?.ownedHomePreviously],
        ] satisfies Question[])
      : []),
    confirmed('housing'),
    confirmed('household'),
  ];
  const wins: Question[] = [
    ['housing', 'hasWinningHistory', profile.hasWinningHistory],
    ...(hasPartner
      ? ([['spouse', 'spouse.hasWinningHistory', spouse?.hasWinningHistory]] satisfies Question[])
      : []),
    ...family,
    confirmed('housing'),
    confirmed('household'),
  ];
  const members: Question[] = [...family, confirmed('household')];
  // 동의가 필요한 질문이라 다른 답을 모두 채운 뒤에만 안내합니다.
  const children: Question[] = isUnbornEnabled()
    ? [...members, ['household', 'unbornChildCount', profile.unbornChildCount]]
    : members;

  const questions: Record<string, Question[]> = {
    MINIMUM_ADULT_AGE: [own('basic', 'birthDate', person.birthDate)],
    APPLICATION_RESIDENCE: lived,
    DOMESTIC_RESIDENCE: [
      own('basic', 'overseasStayExceeded', residence?.overseasStayExceeded),
      own('basic', 'currentlyInKorea', residence?.currentlyInKorea),
      confirmed('subscription'),
    ],
    REGIONAL_RESIDENCE_PRIORITY: lived,
    HOUSEHOLDER: [own('basic', 'isHouseholder', person.isHouseholder), confirmed('household')],
    SUBSCRIPTION_ACCOUNT_TYPE: [accountType],
    SUBSCRIPTION_ACCOUNT_PERIOD: [own('basic', 'qualifyingJoinedOn', account?.qualifyingJoinedOn)],
    SUBSCRIPTION_ACCOUNT_AMOUNT: [
      own('basic', 'depositWon', account?.depositWon),
      confirmed('subscription'),
    ],
    SUBSCRIPTION_ACCOUNT_AVAILABLE: [
      accountType,
      own('basic', 'openedOn', account?.openedOn ?? account?.qualifyingJoinedOn),
      own('basic', 'wasUsedForWinning', account?.wasUsedForWinning),
      confirmed('subscription'),
    ],
    HOUSEHOLD_HOMELESS: homes,
    HOUSEHOLD_UNDER_TWO_HOMES: homes,
    APPLICANT_HOMELESS: homes,
    'SP-FIRST': homes,
    NO_RECENT_WIN: wins,
    REWINNING_RESTRICTION: wins,
    SPECIAL_SUPPLY_ONCE: wins,
    DISQUALIFIED_WIN: [
      own('housing', 'hasDisqualifiedWinCancellation', person.hasDisqualifiedWinCancellation),
      confirmed('housing'),
    ],
    FIRST_SINGLE_AREA: members,
    'SP-MULTI': children,
    'SP-NEW': children,
    'SP-ELDER': members,
    'SP-MARRY': [
      ['household', 'maritalStatus', profile.maritalStatus],
      ...(profile.maritalStatus === 'MARRIED'
        ? ([['spouse', 'spouse.marriedOn', spouse?.marriedOn]] satisfies Question[])
        : []),
      ...(profile.maritalStatus === 'PRE_MARRIED'
        ? ([['household', 'marriagePlannedOn', profile.marriagePlannedOn]] satisfies Question[])
        : []),
      confirmed('household'),
    ],
    FIRST_INCOME_TAX: [
      own('income', 'paidIncomeTaxForFiveYears', person.paidIncomeTaxForFiveYears),
      confirmed('income'),
    ],
    INCOME_OR_REAL_ESTATE: [
      ['household', 'householdSize', profile.householdSize],
      ['income', 'monthlyHouseholdIncomeWon', profile.monthlyHouseholdIncomeWon],
      ['income', 'realEstateAssetsWon', profile.realEstateAssetsWon],
      confirmed('income'),
    ],
  };
  return questions[code];
}

/**
 * 답변이 없어 판단하지 못한 조건을 풀 수 있는 질문입니다. 관련 질문에 모두 답했으면 첫 질문을 다시 보게 하고,
 * 모르는 조건이면 undefined입니다.
 */
export function questionFor(
  { conditionCode, status }: ConditionCheck,
  applicant: EligibilityResult['applicant'],
  profile: Profile,
): Target | undefined {
  if (status !== 'NOT_ANSWERED') return undefined;
  const questions = requirements(conditionCode, applicant, profile);
  const found = questions?.find(([, , answer]) => answer == null) ?? questions?.[0];
  return found && { section: found[0], question: found[1] };
}
